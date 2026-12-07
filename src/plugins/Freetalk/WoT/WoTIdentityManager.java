/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.IdentityManager;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.DuplicateIdentityException;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotInTrustTreeException;
import plugins.Freetalk.exceptions.NotTrustedException;
import plugins.Freetalk.exceptions.WoTBusyException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.tasks.PersistentTaskManager;
import plugins.Freetalk.tasks.WoT.IntroduceIdentityTask;

import plugins.Freetalk.db4o.ObjectSet;
import plugins.Freetalk.db4o.query.Query;

import freenet.clients.fcp.FCPPluginConnection;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.keys.FreenetURI;
import freenet.node.FSParseException;
import freenet.node.PrioRunnable;
import freenet.pluginmanager.FredPluginFCPMessageHandler.ClientSideFCPMessageHandler;
import freenet.pluginmanager.FredPluginFCPMessageHandler.ServerSideFCPMessageHandler;
import freenet.pluginmanager.PluginNotFoundException;
import freenet.pluginmanager.PluginRespirator;
import freenet.support.Base64;
import plugins.Freetalk.util.CurrentTimeUTC;
import plugins.Freetalk.util.ExpiringLRUCache;
import plugins.Freetalk.util.LastKnownValueCache;
import freenet.support.Executor;
import freenet.support.IllegalBase64Exception;
import freenet.support.Logger;
import freenet.support.SimpleFieldSet;
import freenet.support.TrivialTicker;
import freenet.support.io.NativeThread;

/**
 * An identity manager which uses the identities from the WoT plugin.
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class WoTIdentityManager extends IdentityManager
		implements PrioRunnable, ClientSideFCPMessageHandler {
	
	/**
	 * The average amount of time between two runs of the garbage collection of identities by the main loop {@link #run()}. Each
	 * period is chosen at random between half and one and a half times this.
	 */
	private static final int THREAD_PERIOD = Freetalk.FAST_DEBUG_MODE ? (3 * 60 * 1000) : (5 * 60 * 1000);
	
	/**
	 * The amount of time between two polls of WoT by the main loop {@link #run()}: {@code GetOwnIdentities}, then the
	 * {@link WoTScoreSnapshot}, like Sone does, from which the identities are imported. These are the only messages which Freetalk
	 * sends to WoT periodically. {@link #setTrust(OwnIdentity, Identity, byte, String)} starts the next poll at once.
	 */
	private static final int POLL_PERIOD = Freetalk.FAST_DEBUG_MODE ? (30 * 1000) : (60 * 1000);
	
	/** The amount of time between each attempt to connect to the WoT plugin */
	private static final int WOT_RECONNECT_DELAY = 5 * 1000; 
	
	/**
	 * How long a caller of {@link #sendFCPMessageBlocking(SimpleFieldSet, String)} waits for the reply of WoT, in milliseconds. WoT
	 * usually replies within seconds, also to the largest message (GetIdentitiesByScore). If it does not reply, the caller gets a
	 * {@link WoTBusyException} and tries again later. The request is not cancelled: its reply is matched when it arrives, see
	 * {@link #mPendingRequests}.
	 */
	private static final long WOT_FCP_TIMEOUT = TimeUnit.MINUTES.toMillis(1);

	/**
	 * How long to wait for the reply of WoT to a Ping, in milliseconds.
	 * WoT replies to Ping without accessing its database or taking its locks, so this only has to
	 * cover the delay until the node runs the thread which handles the message. If it expires, we only
	 * open a new connection, which is cheap. */
	private static final long WOT_PING_TIMEOUT = TimeUnit.SECONDS.toMillis(10);

	/**
	 * How long the web interface waits for the reply of WoT to a FCP message, in milliseconds, see
	 * {@link #useWebInterfaceTimeoutInThisThread()}: A busy WoT must not block the pages of Freetalk. WoT usually replies within
	 * milliseconds to the messages which the pages send. If it does not reply in time, it is busy: The other requests are not sent
	 * until it replies, see {@link #WOT_BUSY_DELAY}, so the next pages do not wait at all.
	 */
	private static final long WOT_WEB_INTERFACE_TIMEOUT = TimeUnit.SECONDS.toMillis(3);

	/** True in the threads which wait at most {@link #WOT_WEB_INTERFACE_TIMEOUT} for WoT, see {@link #useWebInterfaceTimeoutInThisThread()}. */
	private static final ThreadLocal<Boolean> sWebInterfaceTimeout = new ThreadLocal<Boolean>();

	/**
	 * After how long without reply a request makes WoT busy, in milliseconds, see {@link PendingWoTRequests#isBusy(long)}: No other
	 * request is sent then, except the probe of the main loop, until WoT replied. WoT has been seen computing scores under its global
	 * lock for more than 50 minutes, each request sent meanwhile would wait for it in a thread of fred. As long as the web interface
	 * waits for WoT, see {@link #WOT_WEB_INTERFACE_TIMEOUT}.
	 */
	private static final long WOT_BUSY_DELAY = WOT_WEB_INTERFACE_TIMEOUT;

	/**
	 * How long a request is waited for after WoT replied to one sent after it, in milliseconds, see {@link PendingWoTRequests}: Then
	 * its reply was lost, and it is failed. The probe which the main loop sends while WoT is busy makes sure that a lost reply is
	 * noticed, see {@link #sendProbe()}.
	 */
	private static final long WOT_LOST_REPLY_DELAY = TimeUnit.MINUTES.toMillis(5);
	
	/** The minimal amount of time between fetching own identities */
	private static final int MINIMAL_OWN_IDENTITY_FETCH_DELAY = 1000;
	
	private volatile boolean mConnectedToWoT = false;
	
	private boolean mIdentityFetchInProgress = false;
	private boolean mOwnIdentityFetchInProgress = false;
	private long mLastOwnIdentityFetchTime = 0;
	
	/**
	 * The IDs of the identities received by the last complete poll of WoT, see {@link #importIdentities(WoTScoreSnapshot)}, and of the
	 * own identities received by the last complete fetch, see {@link #parseOwnIdentities(SimpleFieldSet)}.
	 * {@link #garbageCollectIdentities(boolean)} deletes the other ones.
	 * Null if the last import or fetch failed or there was none since Freetalk started: no garbage collection then. A poll which
	 * fails keeps the identities of the previous one.
	 * 
	 * They are kept in memory only: Storing them in each identity would write and commit every identity at each fetch, and the
	 * value would be useless after a restart anyway since garbage collection waits for a new complete fetch.
	 */
	private HashSet<String> mLastIdentityFetchIDs = null;
	private HashSet<String> mLastOwnIdentityFetchIDs = null;
	
	/**
	 * The IDs of the identities, not own identities, whose message lists are fetched: the "should fetch" state of
	 * {@link IdentityManager.ShouldFetchStateChangedCallback} is true for them. These are the identities from which an own identity
	 * wants messages, i.e. which have a score of 0 or more, as of the last {@link #updateFetchedIdentities(boolean)}.
	 * Own identities are always fetched and not in this set. Empty after a restart: the fetcher starts with own identities only.
	 */
	private final HashSet<String> mFetchedIdentityIDs = new HashSet<String>();
	
	/**
	 * Makes sure that only one poll of WoT is outstanding at a time, from {@link #startPoll()} until
	 * {@link #finishPoll(Poll, WoTScoreSnapshot, Throwable)}.
	 */
	private final PollGuard mPollGuard = new PollGuard();

	/**
	 * When the next poll garbage collects identities, see {@link #THREAD_PERIOD}. Only accessed by
	 * {@link #finishPoll(Poll, WoTScoreSnapshot, Throwable)}, which {@link #mPollGuard} keeps from running twice at a time.
	 */
	private long mNextGarbageCollectionTime = 0;
	
	/** If true, this identity manager is being use in a unit test - it will return 0 for any score / trust value then */
	private final boolean mIsUnitTest;

	/**
	 * For unit tests, which have no WoT: The IDs of the identities whose score {@link #getScore(WoTOwnIdentity, WoTIdentity)} does
	 * not know yet, see {@link #setScoreNotFetchedForUnitTest(String, boolean)}. The others have the score 0.
	 */
	private final Set<String> mScoresNotFetchedInUnitTest = Collections.synchronizedSet(new HashSet<String>());


	private final TrivialTicker mTicker;
	private final Random mRandom;

	/** Runs the steps of a poll when the replies of WoT arrived, see {@link #startPoll()}, on the executor of the node. */
	private final java.util.concurrent.Executor mPollExecutor;

	/** Protects {@link #mConnection} and {@link #mConnectedWoT}. */
	private final Object mConnectionLock = new Object();
	
	/**
	 * The connection to WoT, null if there is none. Use {@link #getConnection()} to obtain it.
	 * fred considers the connection as closed once it is garbage collected, so we must keep it here
	 * instead of opening one for each message. */
	private FCPPluginConnection mConnection = null;

	/**
	 * The requests sent to WoT whose reply has not arrived yet, see {@link #sendRequest(SimpleFieldSet, String, boolean)}. While WoT
	 * is busy with one of them, no other request is sent. Failed when {@link #mConnection} is dropped or replaced: The replies would
	 * never arrive then.
	 */
	private final PendingWoTRequests mPendingRequests = new PendingWoTRequests(WOT_BUSY_DELAY, WOT_LOST_REPLY_DELAY,
		new PendingWoTRequests.Listener() {
			@Override public void onWoTAvailable() {
				WoTIdentityManager.this.onWoTAvailable();
			}
		});

	/** The last Ping sent by {@link #connectToWoT()}, null if none. Only accessed by the main loop. */
	private volatile PendingWoTRequests.Request mPing = null;

	/** The last probe sent by {@link #sendProbe()}, null if none. Only accessed by the main loop. */
	private volatile PendingWoTRequests.Request mProbe = null;

	/** True if the main loop did not poll because WoT was busy: {@link #onWoTAvailable()} then polls at once. */
	private volatile boolean mPollSkippedWhileBusy = false;
	
	/**
	 * The instance of WoT to which {@link #mConnection} was opened.
	 * The connection only references WoT weakly and keeps sending our messages to it until it is
	 * garbage collected, even after it was unloaded. An unloaded WoT still replies to Ping, but fails
	 * on everything which needs its database. So we compare this with the loaded WoT to notice when
	 * WoT was reloaded. Weak so we do not keep an unloaded WoT in memory. */
	private WeakReference<ServerSideFCPMessageHandler> mConnectedWoT = null;

	/**
	 * Caches the shortest unique nickname for each identity. Key = Identity it, Value = Shortest nickname.
	 */
	private volatile HashMap<String, String> mShortestUniqueNicknameCache = new HashMap<String, String>();
	
	private boolean mShortestUniqueNicknameCacheNeedsUpdate = true;
	
	/**
	 * Caches what WoT replied to {@code GetIdentity}, for the reads which {@link #mSnapshot} cannot answer: before the first poll,
	 * own identities as trustees, own identities created after the poll, and scores pending after a
	 * {@link #setTrust(OwnIdentity, Identity, byte, String)}.
	 */
	private WebOfTrustCache mWoTCache = new WebOfTrustCache();
	
	/**
	 * The scores and trusts of the identities with the Freetalk context in the view of each own identity, as of the last
	 * {@link #updateFetchedIdentities(boolean)}, with the trusts which {@link #setTrust(OwnIdentity, Identity, byte, String)} set since.
	 * Null before the first poll succeeded. Read without lock by {@link #getScore(WoTOwnIdentity, WoTIdentity)} and
	 * {@link #getTrust(WoTOwnIdentity, WoTIdentity)}, which ask WoT only for what it cannot answer, see
	 * {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)}. A published snapshot is never modified: it is replaced, under
	 * {@link #mSnapshotLock}.
	 */
	private volatile WoTScoreSnapshot mSnapshot = null;
	
	/**
	 * Taken to replace {@link #mSnapshot} and to increment {@link #mTrustChangeCount}, so a poll and a
	 * {@link #setTrust(OwnIdentity, Identity, byte, String)} cannot overwrite each other's snapshot. Also taken to cache the values
	 * which depend on that count, see {@link #fetchValuesFromWoT(String, String)}. No other lock is taken, except the one of the cache,
	 * and no FCP message is sent while holding it, so it can be taken while holding any other lock.
	 */
	private final Object mSnapshotLock = new Object();
	
	/**
	 * Incremented by {@link #setTrust(OwnIdentity, Identity, byte, String)}, under {@link #mSnapshotLock}. A snapshot polled while
	 * it changed may hold the score from before the new trust: {@link #updateFetchedIdentities(boolean)} then does not publish it, and the
	 * main loop polls again at once. Likewise, {@link #fetchValuesFromWoT(String, String)} does not cache a reply received while it
	 * changed.
	 */
	private final AtomicInteger mTrustChangeCount = new AtomicInteger();
	
	/** The maximal amount of pairs in {@link #mValuesToFetch}. Each needs one FCP call. */
	private static final int MAX_QUEUED_VALUE_FETCHES = 1024;

	/**
	 * The pairs of identities whose score and trust {@link #getScore(WoTOwnIdentity, WoTIdentity)} or
	 * {@link #getTrust(WoTOwnIdentity, WoTIdentity)} could not answer without asking WoT, which they must not do since their callers may
	 * hold locks of Freetalk. {@link #mValueFetcher} fetches them in the background.
	 */
	private final FetchQueue<ValueRequest> mValuesToFetch = new FetchQueue<ValueRequest>(MAX_QUEUED_VALUE_FETCHES);

	/** How long the trust counts of an identity are used before they are fetched again, see {@link #getTrustCounts(Collection, long)}. */
	private static final long TRUST_COUNTS_FRESH_TIME = 5 * 60 * 1000;

	/** Enough for the authors of the threads which a user reads. An entry needs about 150 bytes. */
	private static final int TRUST_COUNTS_CACHE_SIZE = 4096;

	/** The maximal amount of identities in {@link #mTrustCountsToFetch}. Each needs four FCP calls. */
	private static final int MAX_QUEUED_TRUST_COUNTS_FETCHES = 256;

	/**
	 * The last trust counts which WoT sent for each identity, see {@link #getTrustCounts(Collection, long)}. Also the monitor on which the
	 * readers wait for {@link #mTrustCountsFetcher}, which notifies them.
	 */
	private final LastKnownValueCache<String, TrustCounts> mTrustCounts =
		new LastKnownValueCache<String, TrustCounts>(TRUST_COUNTS_CACHE_SIZE, TRUST_COUNTS_FRESH_TIME);

	/** The IDs of the identities whose trust counts {@link #mTrustCountsFetcher} must fetch. */
	private final FetchQueue<String> mTrustCountsToFetch = new FetchQueue<String>(MAX_QUEUED_TRUST_COUNTS_FETCHES);

	/** Incremented, under the lock of {@link #mTrustCounts}, when {@link #mTrustCountsFetcher} fails: The readers stop waiting then. */
	private int mTrustCountFetchFailureCount = 0;

	/** Fetches the trust counts queued in {@link #mTrustCountsToFetch}, see {@link #fetchQueuedTrustCounts()}. */
	private final PrioRunnable mTrustCountsFetcher = new PrioRunnable() {
		@Override public void run() {
			fetchQueuedTrustCounts();
		}

		@Override public int getPriority() {
			return NativeThread.LOW_PRIORITY;
		}
	};

	/** Fetches the values queued in {@link #mValuesToFetch}, see {@link #fetchQueuedValues(int)}. */
	private final PrioRunnable mValueFetcher = new PrioRunnable() {
		@Override public void run() {
			fetchQueuedValues(0);
		}

		@Override public int getPriority() {
			return NativeThread.LOW_PRIORITY;
		}
	};

	
	/* These booleans are used for preventing the construction of log-strings if logging is disabled (for saving some cpu cycles) */
	
	private static transient volatile boolean logDEBUG = false;
	private static transient volatile boolean logMINOR = false;
	
	static {
		Logger.registerClass(WoTIdentityManager.class);
	}
	

	public WoTIdentityManager(Freetalk myFreetalk, final Executor myExecutor) {
		super(myFreetalk);
		mIsUnitTest = false;
		
		mTicker = new TrivialTicker(myExecutor);
		mRandom = mFreetalk.getPluginRespirator().getNode().fastWeakRandom;
		mPollExecutor = new java.util.concurrent.Executor() {
			@Override public void execute(final Runnable command) {
				myExecutor.execute(new PrioRunnable() {
					@Override public void run() {
						command.run();
					}

					@Override public int getPriority() {
						return NativeThread.MIN_PRIORITY;
					}
				}, "Freetalk " + WoTIdentityManager.class.getSimpleName() + " poll");
			}
		};
	}
	
	/**
	 * For being used in JUnit tests to run without a node.
	 */
	public WoTIdentityManager(Freetalk myFreetalk) {
		super(myFreetalk);
		mIsUnitTest = true;
		mTicker = null;
		mRandom = null;
		mPollExecutor = null;
	}
	
	
	/**
	 * Makes the calls to WoT of the current thread wait at most {@link #WOT_WEB_INTERFACE_TIMEOUT} for a reply, until
	 * {@link #useNormalTimeoutInThisThread()}. For the threads of the web interface: A busy WoT must not block its pages.
	 */
	public static void useWebInterfaceTimeoutInThisThread() {
		sWebInterfaceTimeout.set(Boolean.TRUE);
	}

	/** Ends {@link #useWebInterfaceTimeoutInThisThread()}: Must be called in a finally block, the threads are pooled. */
	public static void useNormalTimeoutInThisThread() {
		sWebInterfaceTimeout.remove();
	}

	/**
	 * Sends a request to WoT with the asynchronous {@link FCPPluginConnection#send(FCPPluginMessage)}. The reply arrives in
	 * {@link #handlePluginFCPMessage(FCPPluginConnection, FCPPluginMessage)}, which passes it to the result of the returned request,
	 * see {@link PendingWoTRequests.Request#getResult()}. Does not wait for WoT and takes no lock of Freetalk.
	 *
	 * @param params The params of the FCP message.
	 * @param expectedReply The excepted content of the "Message" field of the reply: The result fails if WoT replies otherwise.
	 * @param evenIfBusy If false, does not send the message if WoT is busy, see {@link PendingWoTRequests#isBusy(long)}: the message
	 *     would only wait for WoT too.
	 * @throws WoTBusyException If WoT is busy and evenIfBusy is false.
	 * @throws WoTDisconnectedException If WoT is not loaded.
	 */
	private PendingWoTRequests.Request sendRequest(final SimpleFieldSet params, final String expectedReply, final boolean evenIfBusy)
			throws WoTDisconnectedException {
		if(!evenIfBusy && mPendingRequests.isBusy(CurrentTimeUTC.getInMillis())) {
			if(logMINOR) Logger.minor(this, "Not sending " + params.get("Message") + ": WoT has not replied to a previous request yet.");
			throw new WoTBusyException();
		}

		final FCPPluginConnection connection = getConnection();
		final FCPPluginMessage message = FCPPluginMessage.construct(params, null);
		final PendingWoTRequests.Request request = mPendingRequests.add(message, expectedReply, CurrentTimeUTC.getInMillis());
		try {
			connection.send(message);
		} catch(IOException e) {
			Logger.warning(this, "Sending " + request + " to WoT failed", e);
			final WoTDisconnectedException failure = new WoTDisconnectedException();
			mPendingRequests.onSendFailed(request, failure);
			// WoT was unloaded or reloaded: The connection is dead.
			disconnect(connection);
			throw failure;
		}
		return request;
	}

	/**
	 * Sends a request to WoT, see {@link #sendRequest(SimpleFieldSet, String, boolean)}, and waits for the reply, at most
	 * {@link #WOT_FCP_TIMEOUT}, or {@link #WOT_WEB_INTERFACE_TIMEOUT} in the web interface. Checks whether the reply is the expected
	 * one, see {@link PendingWoTRequests#parseReply(PendingWoTRequests.Request, FCPPluginMessage)}. Therefore, the caller can assume
	 * that no errors occurred if no exception is thrown.
	 *
	 * Does not send the message if WoT is busy, see {@link PendingWoTRequests#isBusy(long)}: WoT does not cancel a request which
	 * timed out, the new one would only wait behind it.
	 *
	 * @param params The params of the FCP message.
	 * @param expectedReply The excepted content of the "Message" field of the reply.
	 * @return The params of the reply of WoT.
	 * @throws WoTBusyException If WoT did not reply in time, or is busy with a previous request.
	 * @throws WoTDisconnectedException If the connection to WoT was lost.
	 * @throws NoSuchIdentityException If WoT does not know an identity of the request.
	 * @throws Exception If the WoT plugin replied with an error or not with the expected message.
	 */
	private SimpleFieldSet sendFCPMessageBlocking(SimpleFieldSet params, String expectedReply) throws Exception {
		final PendingWoTRequests.Request request = sendRequest(params, expectedReply, false);
		return await(request.getResult(), request.toString());
	}

	/**
	 * Waits for the result of requests to WoT, at most {@link #WOT_FCP_TIMEOUT}, or {@link #WOT_WEB_INTERFACE_TIMEOUT} in the web
	 * interface.
	 *
	 * @param what The requests, for the logs.
	 * @throws WoTBusyException If WoT did not reply in time.
	 * @throws Exception The failure of the result.
	 */
	private <T> T await(final CompletableFuture<T> result, final String what) throws Exception {
		final long timeout = Boolean.TRUE.equals(sWebInterfaceTimeout.get()) ? WOT_WEB_INTERFACE_TIMEOUT : WOT_FCP_TIMEOUT;
		try {
			return result.get(timeout, TimeUnit.MILLISECONDS);
		} catch(TimeoutException e) {
			// WoT is still loaded, it is busy. The reply will arrive in handlePluginFCPMessage(). connectToWoT() checks with a Ping
			// that the connection is alive.
			Logger.warning(this, "WoT did not reply in time to " + what + ", sending no other request until it replies");
			throw new WoTBusyException();
		} catch(ExecutionException e) {
			final Throwable cause = e.getCause();
			if(cause instanceof Exception)
				throw (Exception)cause;
			throw new RuntimeException(cause);
		}
	}

	/**
	 * Sends a request to WoT like {@link #sendRequest(SimpleFieldSet, String, boolean)}, without sending it if WoT is busy, but fails
	 * the returned result instead of throwing: For the chains of requests.
	 *
	 * @return The params of the reply, see {@link PendingWoTRequests.Request#getResult()}.
	 */
	private CompletableFuture<SimpleFieldSet> request(final SimpleFieldSet params, final String expectedReply) {
		try {
			return sendRequest(params, expectedReply, false).getResult();
		} catch(RuntimeException e) {
			final CompletableFuture<SimpleFieldSet> failed = new CompletableFuture<SimpleFieldSet>();
			failed.completeExceptionally(e);
			return failed;
		}
	}

	/** @return The exception which failed a {@link CompletableFuture}, without the {@link CompletionException} which wraps it. */
	static Throwable unwrap(Throwable failure) {
		while((failure instanceof CompletionException || failure instanceof ExecutionException) && failure.getCause() != null)
			failure = failure.getCause();
		return failure;
	}

	/**
	 * Creates the identity in WoT, with the Freetalk context, then stores it.
	 * 
	 * Not synchronized: The FCP call must not be done while holding the lock of this identity manager, see
	 * {@link #storeCreatedOwnIdentity(SimpleFieldSet, String, boolean, boolean)}.
	 */
	@Override public WoTOwnIdentity createOwnIdentity(String newNickname,
			boolean publishesTrustList, boolean publishesIntroductionPuzzles,
			boolean autoSubscribeToNewBoards, boolean displayImages) throws Exception  {
		
		Logger.normal(this, "Creating new own identity via FCP, nickname: " + newNickname);
		
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "CreateIdentity");
		params.putOverwrite("Nickname", newNickname);
		params.putOverwrite("PublishTrustList", publishesTrustList ? "true" : "false");
		params.putOverwrite("PublishIntroductionPuzzles", publishesIntroductionPuzzles ? "true" : "false");
		params.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		SimpleFieldSet result = sendFCPMessageBlocking(params, "IdentityCreated");
		
		return storeCreatedOwnIdentity(result, newNickname, autoSubscribeToNewBoards, displayImages);
	}

	/**
	 * Creates the identity in WoT, with the Freetalk context, then stores it.
	 * 
	 * Not synchronized: The FCP call must not be done while holding the lock of this identity manager, see
	 * {@link #storeCreatedOwnIdentity(SimpleFieldSet, String, boolean, boolean)}.
	 */
	@Override public WoTOwnIdentity createOwnIdentity(String newNickname,
			boolean publishesTrustList, boolean publishesIntroductionPuzzles,
			boolean autoSubscribeToNewBoards, boolean displayImages, FreenetURI newRequestURI,
			FreenetURI newInsertURI) throws Exception {
		
		Logger.normal(this, "Creating new own identity via FCP, nickname: " + newNickname);
		
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "CreateIdentity");
		params.putOverwrite("Nickname", newNickname);
		params.putOverwrite("PublishTrustList", publishesTrustList ? "true" : "false");
		params.putOverwrite("PublishIntroductionPuzzles", publishesTrustList && publishesIntroductionPuzzles ? "true" : "false");
		params.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		params.putOverwrite("RequestURI", newRequestURI.toString());
		params.putOverwrite("InsertURI", newInsertURI.toString());
		SimpleFieldSet result = sendFCPMessageBlocking(params, "IdentityCreated");
		
		return storeCreatedOwnIdentity(result, newNickname, autoSubscribeToNewBoards, displayImages);
	}
	
	/**
	 * Stores the own identity which WoT created, at once, so {@link #ownIdentityIterator()} returns it without waiting for the main
	 * loop. WoT added the Freetalk context already: it is a parameter of {@code CreateIdentity}.
	 * 
	 * The main loop may have imported the identity meanwhile, since the lock of this identity manager is not held during the FCP call:
	 * Then only the settings of the user are stored.
	 * 
	 * @param result The reply of WoT to {@code CreateIdentity}.
	 */
	private WoTOwnIdentity storeCreatedOwnIdentity(SimpleFieldSet result, String newNickname, boolean autoSubscribeToNewBoards,
			boolean displayImages) throws Exception {
		
		/* We take the URIs which were returned by the WoT plugin instead of the requested ones because this allows the identity to work
		 * even if the WoT plugin ignores our requested URIs: If we just stored the URIs we requested, we would store an identity with
		 * wrong URIs which would result in the identity not being useable. */
		WoTOwnIdentity identity = new WoTOwnIdentity(result.get("ID"),
				new FreenetURI(result.get("RequestURI")),
				new FreenetURI(result.get("InsertURI")),
				newNickname, autoSubscribeToNewBoards, displayImages);
		
		identity.initializeTransient(mFreetalk);
		
		synchronized(this) {
			// FIXME: If mOwnIdentityFetchInProgress is true, then mLastOwnIdentityFetchIDs will be
			// replaced at the end of the fetch, possibly *after* we have finished here, by a set which
			// might not contain this identity. The garbage collector would then delete it at its next
			// iteration, until the next fetch from WoT. This was already the case when the fetch ID
			// was stored in each identity.
			if(mLastOwnIdentityFetchIDs != null)
				mLastOwnIdentityFetchIDs.add(identity.getID());

			try {
				final WoTOwnIdentity imported = getOwnIdentity(identity.getID());
				Logger.normal(this, "Created WoTOwnIdentity was imported meanwhile, storing its settings: " + imported);
				synchronized(imported) {
					imported.setAutoSubscribeToNewboards(autoSubscribeToNewBoards);
					imported.setWantsImageDisplay(displayImages);
					imported.storeAndCommit();
				}
				return imported;
			} catch(NoSuchIdentityException e) {
				// Normal case
			}

			Logger.normal(this, "Created WoTOwnidentity via FCP, now storing... " + identity);

			synchronized(mFreetalk.getTaskManager()) { // Required by onNewOwnidentityAdded
			synchronized(Persistent.transactionLock(db)) {
				try {
					identity.storeWithoutCommit();
					onNewOwnIdentityAdded(identity);
					identity.checkedCommit(this);
					Logger.normal(this, "Stored new WoTOwnIdentity " + identity);
				}
				catch(RuntimeException e) {
					Persistent.checkedRollbackAndThrow(db, this, e);
				}
			}
			}
		}

		// Poll its scores soon: Until then, getScore() and getTrust() cannot answer for it without WoT.
		pollSoon();
		return identity;
	}

	@Override public ObjectSet<WoTIdentity> getAllIdentities() {
		Query q = db.query();
		q.constrain(WoTIdentity.class);
		return new Persistent.InitializingObjectSet<WoTIdentity>(mFreetalk, q);
	}

	/**
	 * @return Whether the last attempt of the main loop to connect to WoT succeeded. It runs every few minutes, so WoT might have
	 *     been disconnected meanwhile.
	 */
	public boolean isConnectedToWoT() {
		return mConnectedToWoT;
	}
	
	/**
	 * Returns the own identities which are in the database. Does not ask WoT: The main loop {@link #run()} fetches them every
	 * {@link #POLL_PERIOD}, and {@link #createOwnIdentity(String, boolean, boolean, boolean, boolean)} stores the ones created through
	 * Freetalk at once. Before, this fetched them from WoT and garbage collected the identities, while holding the lock of this identity
	 * manager, at each call: The login page, the board pages and the message list fetchers then waited for WoT.
	 * 
	 * Not synchronized, like {@link #getAllIdentities()}: Lock this identity manager while using the result if the identities must not
	 * be deleted meanwhile.
	 */
	@Override public ObjectSet<WoTOwnIdentity> ownIdentityIterator() {
		final Query q = db.query();
		q.constrain(WoTOwnIdentity.class);
		return new Persistent.InitializingObjectSet<WoTOwnIdentity>(mFreetalk, q);
	}

	/**
	 * Makes the main loop {@link #run()} fetch the own identities from WoT soon, for example because the login page found none: The
	 * user may just have created one in WoT. Takes no lock of Freetalk, so it can be called while holding any lock.
	 */
	public void fetchOwnIdentitiesSoon() {
		pollSoon();
	}

	@SuppressWarnings("unchecked")
	@Override public synchronized WoTIdentity getIdentity(String id)
			throws NoSuchIdentityException {
		
		Query q = db.query();
		q.constrain(WoTIdentity.class);
		q.descend("mID").constrain(id);
		ObjectSet<WoTIdentity> result = q.execute();
		
		switch(result.size()) {
			case 1:
				WoTIdentity identity = result.next();
				identity.initializeTransient(mFreetalk);
				return identity;
			case 0:
				throw new NoSuchIdentityException(id);
			default:
				throw new DuplicateIdentityException(id);
		}
	}
	
	public Identity getIdentityByURI(FreenetURI uri) throws NoSuchIdentityException {
		return getIdentity(WoTIdentity.getIDFromURI(uri));
	}

	@SuppressWarnings("unchecked")
	@Override public synchronized WoTOwnIdentity getOwnIdentity(String id)
			throws NoSuchIdentityException {
		
		Query q = db.query();
		q.constrain(WoTOwnIdentity.class);
		q.descend("mID").constrain(id);
		ObjectSet<WoTOwnIdentity> result = q.execute();
		
		switch(result.size()) {
			case 1:
				WoTOwnIdentity identity = result.next();
				identity.initializeTransient(mFreetalk);
				return identity;
			case 0:
				throw new NoSuchIdentityException(id);
			default:
				throw new DuplicateIdentityException(id);
		}
	}

	/**
	 * Not synchronized, the involved identities might be deleted during the query - which is not really a problem.
	 */
	private String getProperty(OwnIdentity truster, Identity target, String property) throws Exception {
		SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "GetIdentity");
		sfs.putOverwrite("Truster", truster.getID());
		sfs.putOverwrite("Identity", target.getID());

		return sendFCPMessageBlocking(sfs, "Identity").get(property);
	}

	/**
	 * Gets the score from the {@link #mSnapshot}, without FCP call: a trustee which WoT did not list for the truster is not in its
	 * trust tree. If the snapshot cannot answer, see {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)}, or if the score is
	 * pending after {@link #setTrust(OwnIdentity, Identity, byte, String)}, gets it from the cache. A value from the snapshot is as old
	 * as the last poll, one from the cache can be up to {@link WebOfTrustCache#EXPIRATION_DELAY} old.
	 *
	 * Never waits for WoT, since the callers may hold locks of Freetalk, for example the ones of a board and of the database while
	 * adding a message: If neither the snapshot nor the cache can answer, fetches the score and trust in the background and throws.
	 * Callers which hold no lock and need the value now can call {@link #fetchValuesIfUnknown(WoTOwnIdentity, WoTIdentity)} before.
	 * 
	 * Not synchronized, the involved identities might be deleted during the query - which is not really a problem.
	 *
	 * @throws NotFetchedFromWoTYetException If the score is neither in the snapshot nor in the cache.
	 */
	public int getScore(final WoTOwnIdentity truster, final WoTIdentity trustee)
			throws NotInTrustTreeException, NotFetchedFromWoTYetException {

		if(mIsUnitTest) {
			if(mScoresNotFetchedInUnitTest.contains(trustee.getID()))
				throw new NotFetchedFromWoTYetException("score of " + trustee + " in the view of " + truster);
			return 0;
		}
		
		if(truster.getID().equals(trustee.getID()))
			return Integer.MAX_VALUE; // WoT gives each own identity the infinite score in its own view

		final WoTScoreSnapshot.Values values = getSnapshotValues(truster, trustee);
		if(values != null && !values.isScorePending()) {
			if(!values.hasScore())
				throw new NotInTrustTreeException(truster, trustee);
			return values.score;
		}
		
		final Object cached = mWoTCache.getScore(truster.getID(), trustee.getID());
		if(ExpiringLRUCache.isMiss(cached)) {
			fetchValuesLater(truster, trustee);
			throw new NotFetchedFromWoTYetException("score of " + trustee + " in the view of " + truster);
		}
		if(ExpiringLRUCache.isAbsent(cached))
			throw new NotInTrustTreeException(truster, trustee);
		return (Integer)cached;
	}
	
	/**
	 * Gets the score from WoT, with a blocking FCP call, and caches it.
	 * 
	 * Not synchronized, the involved identities might be deleted during the query - which is not really a problem.
	 * Must be called without holding any lock of Freetalk: It waits for WoT.
	 */
	public int getScoreFromWoT(final WoTOwnIdentity truster, final WoTIdentity trustee) throws NotInTrustTreeException, Exception {
		if(mIsUnitTest)
			return 0;
		
		final String score = getProperty(truster, trustee, "Score");
		
		if(score.equals("null")) {
			mWoTCache.putScoreAbsent(truster, trustee);
			throw new NotInTrustTreeException(truster, trustee);
		}
		
		final int value = Integer.parseInt(score);
		mWoTCache.putScore(truster, trustee, value);
		return value;
	}

	/**
	 * For unit tests: Makes {@link #getScore(WoTOwnIdentity, WoTIdentity)} throw {@link NotFetchedFromWoTYetException} for the
	 * identity, in the view of every own identity, as if its score was not fetched from WoT yet.
	 */
	void setScoreNotFetchedForUnitTest(final String identityID, final boolean notFetched) {
		if(!mIsUnitTest)
			throw new IllegalStateException("Only for unit tests");
		if(notFetched)
			mScoresNotFetchedInUnitTest.add(identityID);
		else
			mScoresNotFetchedInUnitTest.remove(identityID);
	}

	/**
	 * Gets the trust from the {@link #mSnapshot}, without FCP call: a trustee which WoT did not list for the truster, or listed without
	 * trust value, is not trusted by it. If the snapshot cannot answer, see {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)},
	 * gets it from the cache, see {@link #getTrustWithoutFCP(WoTOwnIdentity, WoTIdentity)}. A value from the snapshot is as old as the
	 * last poll or {@link #setTrust(OwnIdentity, Identity, byte, String)}, one from the cache can be up to
	 * {@link WebOfTrustCache#EXPIRATION_DELAY} old, but it is updated by {@link #setTrust(OwnIdentity, Identity, byte, String)} too.
	 *
	 * Never waits for WoT, like {@link #getScore(WoTOwnIdentity, WoTIdentity)}: If neither the snapshot nor the cache knows the trust,
	 * fetches it in the background and throws. Callers which hold no lock and need the value now can call
	 * {@link #fetchValuesIfUnknown(WoTOwnIdentity, WoTIdentity)} or {@link #getTrustFromWoT(WoTOwnIdentity, WoTIdentity)} before.
	 * 
	 * Not synchronized, the involved identities might be deleted during the query - which is not really a problem.
	 *
	 * @throws NotFetchedFromWoTYetException If the trust is neither in the snapshot nor in the cache.
	 */
	public byte getTrust(final WoTOwnIdentity truster, final WoTIdentity trustee)
			throws NotTrustedException, NotFetchedFromWoTYetException {

		final Byte trust = getTrustWithoutFCP(truster, trustee);
		if(trust == null) {
			fetchValuesLater(truster, trustee);
			throw new NotFetchedFromWoTYetException("trust of " + truster + " in " + trustee);
		}
		return trust;
	}

	/**
	 * Gets the trust like {@link #getTrust(WoTOwnIdentity, WoTIdentity)}, but only from the {@link #mSnapshot} and the cache: Never
	 * sends a FCP message to WoT and does not fetch the trust in the background, so it can be called while holding any lock.
	 *
	 * @return The trust value, or null if neither the snapshot nor the cache knows it: Then the caller must release its locks and use
	 *     {@link #getTrustFromWoT(WoTOwnIdentity, WoTIdentity)}, which caches the reply.
	 * @throws NotTrustedException If the truster does not trust the trustee.
	 */
	public Byte getTrustWithoutFCP(final WoTOwnIdentity truster, final WoTIdentity trustee) throws NotTrustedException {
		if(mIsUnitTest)
			return 0;
		
		if(truster.getID().equals(trustee.getID()))
			throw new NotTrustedException(truster, trustee); // WoT does not allow an identity to trust itself

		final WoTScoreSnapshot.Values values = getSnapshotValues(truster, trustee);
		if(values != null) {
			if(values.trust == null)
				throw new NotTrustedException(truster, trustee);
			return values.trust;
		}
		
		final Object cached = mWoTCache.getTrust(truster.getID(), trustee.getID());
		if(ExpiringLRUCache.isMiss(cached))
			return null;
		if(ExpiringLRUCache.isAbsent(cached))
			throw new NotTrustedException(truster, trustee);
		return (Byte)cached;
	}
	
	/**
	 * Gets the values of the trustee in the view of the truster from the {@link #mSnapshot}, see
	 * {@link WoTScoreSnapshot#lookup(String, String)}: {@link WoTScoreSnapshot.Values#NOT_LISTED} if WoT did not list it, also when
	 * it lost the Freetalk context. Null if the snapshot cannot answer, the caller must ask WoT then: before the first poll, if the
	 * truster was not polled, and if the trustee is an own identity, since WoT never lists own identities in the replies to
	 * {@code GetIdentitiesByScore}.
	 */
	private WoTScoreSnapshot.Values getSnapshotValues(final WoTOwnIdentity truster, final WoTIdentity trustee) {
		return getSnapshotValues(truster.getID(), trustee.getID(), trustee instanceof WoTOwnIdentity);
	}

	/** @see #getSnapshotValues(WoTOwnIdentity, WoTIdentity) */
	private WoTScoreSnapshot.Values getSnapshotValues(final String trusterID, final String trusteeID, final boolean trusteeIsOwnIdentity) {
		final WoTScoreSnapshot snapshot = mSnapshot;
		if(snapshot == null || trusteeIsOwnIdentity)
			return null;
		return snapshot.lookup(trusterID, trusteeID);
	}

	/**
	 * @return True if {@link #getScore(WoTOwnIdentity, WoTIdentity)} and {@link #getTrust(WoTOwnIdentity, WoTIdentity)} can answer
	 *     for the given pair without WoT, from the {@link #mSnapshot} or the cache.
	 */
	private boolean areValuesKnown(final String trusterID, final String trusteeID, final boolean trusteeIsOwnIdentity) {
		if(trusterID.equals(trusteeID))
			return true;
		final WoTScoreSnapshot.Values values = getSnapshotValues(trusterID, trusteeID, trusteeIsOwnIdentity);
		final boolean scoreKnown = (values != null && !values.isScorePending())
			|| !ExpiringLRUCache.isMiss(mWoTCache.getScore(trusterID, trusteeID));
		final boolean trustKnown = values != null || !ExpiringLRUCache.isMiss(mWoTCache.getTrust(trusterID, trusteeID));
		return scoreKnown && trustKnown;
	}

	/**
	 * Fetches from WoT the score and trust of the trustee in the view of the truster, with one blocking FCP call, if
	 * {@link #getScore(WoTOwnIdentity, WoTIdentity)} and {@link #getTrust(WoTOwnIdentity, WoTIdentity)} cannot answer them without
	 * WoT. Usually they can: The snapshot only lacks the scores of other own identities, the ones of own identities created since
	 * the last poll, and the ones pending after {@link #setTrust(OwnIdentity, Identity, byte, String)}.
	 *
	 * Must be called without holding any lock of Freetalk: It waits for WoT.
	 */
	public void fetchValuesIfUnknown(final WoTOwnIdentity truster, final WoTIdentity trustee) throws Exception {
		if(mIsUnitTest)
			return;
		if(!areValuesKnown(truster.getID(), trustee.getID(), trustee instanceof WoTOwnIdentity))
			await(fetchValuesFromWoT(truster.getID(), trustee.getID()), "GetIdentity");
	}

	/**
	 * Fetches the score and trust in the background if {@link #getScore(WoTOwnIdentity, WoTIdentity)} cannot answer them without WoT,
	 * see {@link #fetchValuesLater(WoTOwnIdentity, WoTIdentity)}: {@link WoTOwnIdentity#wantsMessagesFrom(Identity)} uses the score.
	 * Does not wait for WoT.
	 */
	@Override public void prefetchWantedState(final OwnIdentity ownIdentity, final Identity identity) {
		if(mIsUnitTest)
			return;
		final WoTOwnIdentity truster = (WoTOwnIdentity)ownIdentity;
		final WoTIdentity trustee = (WoTIdentity)identity;
		if(!areValuesKnown(truster.getID(), trustee.getID(), trustee instanceof WoTOwnIdentity))
			fetchValuesLater(truster, trustee);
	}

	/**
	 * Gets the score and trust of the trustee in the view of the truster from WoT, with one FCP message ({@code GetIdentity}), and
	 * caches them. Does not cache them if a trust was set meanwhile: they might be from before it. Does not wait for WoT and takes no
	 * lock of Freetalk.
	 *
	 * @return Completes with the trust in the reply, null if the truster does not trust the trustee. Fails if WoT failed, or with
	 *     {@link WoTBusyException} if WoT is busy.
	 */
	private CompletableFuture<Byte> fetchValuesFromWoT(final String trusterID, final String trusteeID) {
		final int trustChangeCount = mTrustChangeCount.get();

		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "GetIdentity");
		sfs.putOverwrite("Truster", trusterID);
		sfs.putOverwrite("Identity", trusteeID);
		return request(sfs, "Identity").thenApply(reply -> cacheValues(trusterID, trusteeID, reply, trustChangeCount));
	}

	/**
	 * Caches the score and trust of the reply of WoT to {@code GetIdentity}, see {@link #fetchValuesFromWoT(String, String)}.
	 *
	 * @param trustChangeCount The value of {@link #mTrustChangeCount} when the request was sent.
	 * @return The trust in the reply, null if the truster does not trust the trustee.
	 */
	private Byte cacheValues(final String trusterID, final String trusteeID, final SimpleFieldSet reply, final int trustChangeCount) {
		final String score = reply.get("Score");
		final String trust = reply.get("Trust");
		final Byte trustValue = (trust == null || trust.equals("null")) ? null : Byte.valueOf(trust);

		synchronized(mSnapshotLock) { // setTrust() increments the count, then caches the new trust, under this lock
			if(mTrustChangeCount.get() != trustChangeCount)
				return trustValue;
			if(score == null || score.equals("null"))
				mWoTCache.putScoreAbsent(trusterID, trusteeID);
			else
				mWoTCache.putScore(trusterID, trusteeID, Integer.parseInt(score));
			if(trustValue == null)
				mWoTCache.putTrustAbsent(trusterID, trusteeID);
			else
				mWoTCache.putTrust(trusterID, trusteeID, trustValue);
		}
		return trustValue;
	}

	/**
	 * Queues the pair for {@link #mValueFetcher}, which fetches its score and trust from WoT in the background. Takes no lock of
	 * Freetalk, so it can be called while holding any lock.
	 */
	private void fetchValuesLater(final WoTOwnIdentity truster, final WoTIdentity trustee) {
		if(mTicker == null)
			return;
		if(mValuesToFetch.add(new ValueRequest(truster.getID(), trustee.getID(), trustee instanceof WoTOwnIdentity)))
			mTicker.queueTimedJob(mValueFetcher, "Freetalk " + getClass().getSimpleName() + " value fetcher", 0, false, false);
	}

	/**
	 * Fetches the values queued by {@link #fetchValuesLater(WoTOwnIdentity, WoTIdentity)}, one after the other: each when WoT replied to
	 * the previous one, without waiting for WoT. Skips the ones which are known meanwhile, for example because the main loop polled WoT.
	 * Holds no lock of Freetalk. If WoT fails, drops the queue: the next reads queue their values again.
	 *
	 * @param fetched How many values were fetched by the previous calls of this job, for the log.
	 */
	private void fetchQueuedValues(final int fetched) {
		ValueRequest request;
		do {
			request = mValuesToFetch.take();
			if(request == null) {
				// The job ends, see FetchQueue
				if(fetched > 0 && logMINOR) Logger.minor(this, "Fetched " + fetched + " scores and trusts from WoT in the background");
				return;
			}
		} while(areValuesKnown(request.mTrusterID, request.mTrusteeID, request.mTrusteeIsOwnIdentity));

		fetchValuesFromWoT(request.mTrusterID, request.mTrusteeID).whenComplete((trust, failure) -> {
			final Throwable cause = failure != null ? unwrap(failure) : null;
			if(cause == null || cause instanceof NoSuchIdentityException) {
				// NoSuchIdentityException: One of them was deleted in WoT, the garbage collection deletes it soon
				fetchQueuedValues(cause == null ? fetched + 1 : fetched);
			} else {
				Logger.normal(this, "Fetching a score and trust from WoT failed, dropping the " + mValuesToFetch.size()
					+ " queued ones, the next reads queue them again", cause);
				mValuesToFetch.clear();
			}
		});
	}

	/** A pair queued in {@link WoTIdentityManager#mValuesToFetch}. Equal if the IDs are. */
	private static final class ValueRequest {
		final String mTrusterID;
		final String mTrusteeID;
		final boolean mTrusteeIsOwnIdentity;

		ValueRequest(final String trusterID, final String trusteeID, final boolean trusteeIsOwnIdentity) {
			mTrusterID = trusterID;
			mTrusteeID = trusteeID;
			mTrusteeIsOwnIdentity = trusteeIsOwnIdentity;
		}

		@Override public boolean equals(final Object o) {
			if(!(o instanceof ValueRequest))
				return false;
			final ValueRequest other = (ValueRequest)o;
			return mTrusterID.equals(other.mTrusterID) && mTrusteeID.equals(other.mTrusteeID);
		}

		@Override public int hashCode() {
			return mTrusterID.hashCode() * 31 + mTrusteeID.hashCode();
		}
	}
	
	/**
	 * Gets the trust from WoT, with a blocking FCP call, and caches it with the score, see {@link #fetchValuesFromWoT(String, String)}:
	 * They are not cached if a {@link #setTrust(OwnIdentity, Identity, byte, String)} finished during the call, since the reply may hold
	 * the trust from before it.
	 *
	 * Not synchronized, the involved identities might be deleted during the query - which is not really a problem.
	 * Must be called without holding any lock of Freetalk: It waits for WoT.
	 */
	public byte getTrustFromWoT(final WoTOwnIdentity truster, final WoTIdentity trustee) throws NotTrustedException, Exception {
		if(mIsUnitTest)
			return 0;

		final Byte value = await(fetchValuesFromWoT(truster.getID(), trustee.getID()), "GetIdentity");
		if(value == null)
			throw new NotTrustedException(truster, trustee);
		return value;
	}

	/**
	 * Sends the trust value to WoT, without waiting for WoT: Does not send it if WoT is busy, see
	 * {@link #request(SimpleFieldSet, String)}. When WoT has set it, updates the snapshot and the cache, see
	 * {@link #onTrustSet(WoTOwnIdentity, WoTIdentity, byte)}.
	 *
	 * Not synchronized, the involved identities might be deleted during the query or some other WoT client might modify the trust value
	 * during the query - which is not really a problem, you should not be modifying trust values of your own identity with multiple clients simultaneously.
	 *
	 * @return Completes when WoT has set the trust value. Fails with {@link WoTBusyException} if WoT is busy, with
	 *     {@link WoTDisconnectedException} if it is not loaded, with {@link NoSuchIdentityException} if it does not know one of the
	 *     identities, or with another exception if WoT failed.
	 */
	public CompletableFuture<Void> setTrust(OwnIdentity truster, Identity trustee, byte trust, String comment) {
		final WoTOwnIdentity wotTruster = (WoTOwnIdentity)truster;
		final WoTIdentity wotTrustee = (WoTIdentity)trustee;
		
		SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", "SetTrust");
		request.putOverwrite("Truster", wotTruster.getID());
		request.putOverwrite("Trustee", wotTrustee.getID());
		request.putOverwrite("Value", Integer.toString(trust));
		request.putOverwrite("Comment", comment);

		return request(request, "TrustSet").thenAccept(reply -> onTrustSet(wotTruster, wotTrustee, trust));
	}

	/**
	 * Called when WoT has set a trust value, see {@link #setTrust(OwnIdentity, Identity, byte, String)}: Updates the snapshot and the
	 * cache, and polls soon. Takes no lock of Freetalk.
	 */
	private void onTrustSet(final WoTOwnIdentity wotTruster, final WoTIdentity wotTrustee, final byte trust) {
		synchronized(mSnapshotLock) {
			mTrustChangeCount.incrementAndGet();
			// After incrementing the count, under the lock: fetchValuesFromWoT(), so getTrustFromWoT() too, then does not overwrite
			// them with older values.
			mWoTCache.putTrust(wotTruster, wotTrustee, trust);
			mWoTCache.removeScore(wotTruster, wotTrustee); // WoT computes the new score
			// A copy: Readers may hold the current snapshot. The score of the pair is pending, getScore() gets it from the cache or
			// fetches it in the background until the next poll.
			final WoTScoreSnapshot snapshot = mSnapshot;
			if(snapshot != null)
				mSnapshot = snapshot.withTrust(wotTruster.getID(), wotTrustee.getID(), trust);
		}
		// Start or stop fetching the trustee if its score crossed 0.
		pollSoon();
	}
	
	/**
	 * Makes the main loop {@link #run()} poll WoT at once, or poll again as soon as its current run is finished.
	 * 
	 * Takes no lock of Freetalk, only the one of the ticker for a moment: The caller might hold locks which must be taken after this
	 * identity manager.
	 */
	private void pollSoon() {
		if(mTicker != null)
			mTicker.rescheduleTimedJob(this, "Freetalk " + this.getClass().getSimpleName(), 0);
	}

	/**
	 * Not synchronized, the involved identity might be deleted during the query - which is not really a problem.
	 */
	public List<WoTTrust> getReceivedTrusts(Identity trustee) throws Exception {
		List<WoTTrust> result = new ArrayList<WoTTrust>();

		SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", "GetTrusters");
		request.putOverwrite("Context", "");
		request.putOverwrite("Identity", trustee.getID());
		try {
			SimpleFieldSet answer = sendFCPMessageBlocking(request, "Identities");
			for(int idx = 0; ; idx++) {
				String id = answer.get("Identity"+idx);
				if(id == null || id.equals("")) /* TODO: Figure out whether the second condition is necessary */
					break;
				try {
					final WoTTrust trust = new WoTTrust(getIdentity(id), trustee, (byte)Integer.parseInt(answer.get("Value"+idx)), 
							answer.get("Comment"+idx));
					mWoTCache.putTrust(trust);
					result.add(trust);
				} catch (NoSuchIdentityException e) {
				} catch (InvalidParameterException e) {
				}
			}
		}
		catch(PluginNotFoundException e) {
			throw new WoTDisconnectedException();
		}
		return result;
	}
	
	/**
	 * Not synchronized, the involved identity might be deleted during the query - which is not really a problem.
	 */
	public int getReceivedTrustsCount(Identity trustee) throws Exception {
		SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", "GetTrustersCount");
		request.putOverwrite("Identity", trustee.getID());
		request.putOverwrite("Context", Freetalk.WOT_CONTEXT);		
		
		try {
			SimpleFieldSet answer = sendFCPMessageBlocking(request, "TrustersCount");
			return Integer.parseInt(answer.get("Value"));
		}
		catch(PluginNotFoundException e) {
			throw new WoTDisconnectedException();
		}

	}
	
	/**
	 * Get the number of trust values for a given identity with the ability to select which values should be counted.
	 * 
	 * Not synchronized, the involved identity might be deleted during the query - which is not really a problem.
	 * 
	 * @param selection Use 1 for counting trust values greater than or equal to zero, 0 for counting trust values exactly equal to 0 and -1 for counting trust
	 * 		values less than zero.
	 */
	public int getReceivedTrustsCount(Identity trustee, int selection) throws Exception {
		return getTrustCountFromWoT("GetTrustersCount", "TrustersCount", trustee.getID(), selection);
	}

	public int getGivenTrustsCount(Identity trustee, int selection) throws Exception {
		return getTrustCountFromWoT("GetTrusteesCount", "TrusteesCount", trustee.getID(), selection);
	}

	/**
	 * Sends {@code GetTrustersCount} or {@code GetTrusteesCount} to WoT and waits for the reply.
	 *
	 * @param selection See {@link #getReceivedTrustsCount(Identity, int)}.
	 */
	private int getTrustCountFromWoT(String message, String expectedReply, String identityID, int selection) throws Exception {
		return await(requestTrustCount(message, expectedReply, identityID, selection), message);
	}

	/**
	 * Sends {@code GetTrustersCount} or {@code GetTrusteesCount} to WoT, without waiting for the reply.
	 *
	 * @param selection See {@link #getReceivedTrustsCount(Identity, int)}.
	 * @return Completes with the count. Fails if WoT failed, or with {@link WoTBusyException} if WoT is busy.
	 */
	private CompletableFuture<Integer> requestTrustCount(String message, String expectedReply, String identityID, int selection) {
		SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", message);
		request.putOverwrite("Identity", identityID);
		request.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		
		if(selection > 0)
			request.putOverwrite("Selection", "+");
		else if(selection == 0)
			request.putOverwrite("Selection", "0");
		else
			request.putOverwrite("Selection", "-");
		
		return request(request, expectedReply).thenApply(answer -> Integer.parseInt(answer.get("Value")));
	}
	
	/**
	 * Sends the four requests of the trust counts of the identity to WoT, one after the other, without waiting for WoT.
	 *
	 * @return Completes with the counts. Fails if WoT failed, or with {@link WoTBusyException} if WoT is busy.
	 */
	private CompletableFuture<TrustCounts> requestTrustCounts(final String identityID) {
		return requestTrustCount("GetTrustersCount", "TrustersCount", identityID, 1)
			.thenCompose(trustedBy -> requestTrustCount("GetTrustersCount", "TrustersCount", identityID, -1)
			.thenCompose(distrustedBy -> requestTrustCount("GetTrusteesCount", "TrusteesCount", identityID, 1)
			.thenCompose(trusts -> requestTrustCount("GetTrusteesCount", "TrusteesCount", identityID, -1)
			.thenApply(distrusts -> new TrustCounts(trustedBy, distrustedBy, trusts, distrusts)))));
	}

	/** The amounts of trust values which an identity received and gave, see {@link WoTIdentityManager#getTrustCounts(Collection, long)}. */
	public static final class TrustCounts {
		/** The amount of identities which give it a trust of 0 or more. */
		public final int trustedBy;
		/** The amount of identities which give it a negative trust. */
		public final int distrustedBy;
		/** The amount of identities to which it gives a trust of 0 or more. */
		public final int trusts;
		/** The amount of identities to which it gives a negative trust. */
		public final int distrusts;
		
		public TrustCounts(int trustedBy, int distrustedBy, int trusts, int distrusts) {
			this.trustedBy = trustedBy;
			this.distrustedBy = distrustedBy;
			this.trusts = trusts;
			this.distrusts = distrusts;
		}
	}

	/**
	 * Gets the trust counts of the given identities, for the web interface: from the cache if they were fetched less than
	 * {@link #TRUST_COUNTS_FRESH_TIME} ago. Else queues them for {@link #mTrustCountsFetcher}, which fetches them in the background, one
	 * identity after the other, and waits for them at most the given time in total. If WoT does not answer in time, returns the last
	 * known counts, however old, or none.
	 *
	 * So each identity is fetched once at a time however many pages ask for it, at most once per {@link #TRUST_COUNTS_FRESH_TIME}
	 * if WoT answers, and the page does not wait up to {@link #WOT_FCP_TIMEOUT} per count if WoT is busy.
	 *
	 * Takes no lock of Freetalk, but waits: Must be called without holding any lock.
	 *
	 * @param maxWaitMillis How long to wait at most for the counts which are not fresh in the cache, in milliseconds.
	 * @return The counts by ID of the identity. The identities whose counts are not known are missing.
	 */
	public Map<String, TrustCounts> getTrustCounts(Collection<? extends Identity> identities, long maxWaitMillis) {
		final HashMap<String, TrustCounts> result = new HashMap<String, TrustCounts>();
		final HashSet<String> missing = new HashSet<String>();
		final long start = CurrentTimeUTC.getInMillis();
		if(mPendingRequests.isBusy(start))
			maxWaitMillis = 0; // WoT is busy: the fetcher fails at once, show the last known counts
		final int failureCount;

		synchronized(mTrustCounts) {
			failureCount = mTrustCountFetchFailureCount;
			for(Identity identity : identities) {
				final TrustCounts counts = mTrustCounts.getFresh(identity.getID(), start);
				if(counts != null)
					result.put(identity.getID(), counts);
		else
					missing.add(identity.getID());
			}
		}

		if(!missing.isEmpty() && mTicker != null) {
			for(String identityID : missing) {
				if(mTrustCountsToFetch.add(identityID))
					mTicker.queueTimedJob(mTrustCountsFetcher, "Freetalk " + getClass().getSimpleName() + " trust counts fetcher", 0, false, false);
			}
		}

		synchronized(mTrustCounts) {
			final long deadline = start + maxWaitMillis;
			while(!missing.isEmpty() && mTicker != null) {
				final long now = CurrentTimeUTC.getInMillis();
				for(Iterator<String> i = missing.iterator(); i.hasNext(); ) {
					final String identityID = i.next();
					final TrustCounts counts = mTrustCounts.getFresh(identityID, now);
					if(counts != null) {
						result.put(identityID, counts);
						i.remove();
					}
				}

				// Stop waiting if the fetcher failed: it dropped the queue
				if(missing.isEmpty() || now >= deadline || mTrustCountFetchFailureCount != failureCount)
					break;
		
		try {
					mTrustCounts.wait(deadline - now);
				} catch(InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}

			for(String identityID : missing) {
				final TrustCounts counts = mTrustCounts.getLastKnown(identityID);
				if(counts != null)
					result.put(identityID, counts);
			}
		}

		return result;
	}

	/**
	 * Fetches the trust counts queued by {@link #getTrustCounts(Collection, long)}, one identity after the other: each when WoT replied
	 * to the previous one, without waiting for WoT. Skips the ones which were fetched meanwhile, and wakes up the waiting readers. Holds
	 * no lock of Freetalk. If WoT fails, drops the queue and tells the readers to stop waiting.
	 */
	private void fetchQueuedTrustCounts() {
		String identityID;
		do {
			identityID = mTrustCountsToFetch.take();
			if(identityID == null)
				return; // The job ends, see FetchQueue
			synchronized(mTrustCounts) {
				if(mTrustCounts.getFresh(identityID, CurrentTimeUTC.getInMillis()) == null)
					break;
			}
		} while(true);

		final String fetchedID = identityID;
		requestTrustCounts(fetchedID).whenComplete((counts, failure) -> {
			final Throwable cause = failure != null ? unwrap(failure) : null;
			if(cause == null) {
				synchronized(mTrustCounts) {
					mTrustCounts.put(fetchedID, counts, CurrentTimeUTC.getInMillis());
					mTrustCounts.notifyAll();
				}
				fetchQueuedTrustCounts();
			} else if(cause instanceof NoSuchIdentityException) {
				// Deleted in WoT, the garbage collection deletes it soon
				fetchQueuedTrustCounts();
			} else {
				Logger.normal(this, "Fetching trust counts from WoT failed, dropping the " + mTrustCountsToFetch.size()
					+ " queued ones, the next pages queue them again", cause);
				mTrustCountsToFetch.clear();
				synchronized(mTrustCounts) {
					++mTrustCountFetchFailureCount;
					mTrustCounts.notifyAll();
				}
			}
		});
	}
	
	public static final class IntroductionPuzzle {
		public final String ID;
		public final String MimeType;
		public final byte[] Data;
		
		protected IntroductionPuzzle(String myID, String myMimeType, byte[] myData) {
			if(myID == null) throw new NullPointerException();
			if(myMimeType == null) throw new NullPointerException();
			if(myData == null) throw new NullPointerException();
			
			ID = myID;
			MimeType = myMimeType;
			Data = myData;
		}
	}
	
	/**
	 * Get a set of introduction puzzle IDs which the given own identity might solve.
	 * 
	 * The puzzle's data is not returned because when generating HTML for displaying the puzzles we must reference them with a IMG-tag and we cannot
	 * embed the data of the puzzles in the IMG-tag because embedding image-data has only recently been added to browsers and many do not support it yet.
	 * 
	 * @param ownIdentity The identity which wants to solve the puzzles.
	 * @param amount The amount of puzzles to request.
	 * @return A list of the IDs of the puzzles. The amount might be less than the requested amount and even zero if WoT has not downloaded puzzles yet.
	 * @throws Exception 
	 */
	public List<String> getIntroductionPuzzles(WoTOwnIdentity ownIdentity, int amount) throws Exception {
		ArrayList<String> puzzleIDs = new ArrayList<String>(amount + 1);
		
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "GetIntroductionPuzzles");
		params.putOverwrite("Identity", ownIdentity.getID());
		params.putOverwrite("Type", "Captcha"); // TODO: Don't hardcode the String
		params.put("Amount", amount);
		
		try {
			SimpleFieldSet result = sendFCPMessageBlocking(params, "IntroductionPuzzles");
			
			for(int idx = 0; ; idx++) {
				String id = result.get("Puzzle" + idx);
				
				if(id == null || id.equals("")) /* TODO: Figure out whether the second condition is necessary */
					break;
				
				puzzleIDs.add(id);
			}
		}
		catch(PluginNotFoundException e) {
			Logger.error(this, "Getting puzzles failed", e);
		}
		
		return puzzleIDs;
	}
	
	public IntroductionPuzzle getIntroductionPuzzle(String id) throws Exception {
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "GetIntroductionPuzzle");
		params.putOverwrite("Puzzle", id);
		
		try {
			SimpleFieldSet result = sendFCPMessageBlocking(params, "IntroductionPuzzle");
			
			try {
				return new IntroductionPuzzle(id, result.get("MimeType"), Base64.decodeStandard(result.get("Data")));
			}
			catch(RuntimeException e) {
				Logger.error(this, "Parsing puzzle failed", e);
			}
			catch(IllegalBase64Exception e) {
				Logger.error(this, "Parsing puzzle failed", e);
			}
			
			return null;
		}
		catch(PluginNotFoundException e) {
			Logger.error(this, "Getting puzzles failed", e);
			
			return null;
		}
	}
	
	public void solveIntroductionPuzzle(WoTOwnIdentity ownIdentity, String puzzleID, String solution) throws Exception {
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "SolveIntroductionPuzzle");
		params.putOverwrite("Identity", ownIdentity.getID());
		params.putOverwrite("Puzzle", puzzleID);
		params.putOverwrite("Solution", solution);
		
		sendFCPMessageBlocking(params, "PuzzleSolved");
	}
	

	/**
	 * Adds the Freetalk context in WoT to the own identities of the reply to {@code GetOwnIdentities} which will be imported, see
	 * {@link #parseOwnIdentities(SimpleFieldSet, Set)}: the ones which are not stored yet and do not have it. Sends one
	 * {@code AddContext} after the other, when WoT replied to the previous one. Does not wait for WoT.
	 *
	 * @return The IDs of the own identities to which adding the context failed: They are not imported, the next poll tries again.
	 */
	private CompletableFuture<Set<String>> addFreetalkContexts(final SimpleFieldSet ownIdentities) {
		final Set<String> failed = Collections.synchronizedSet(new HashSet<String>());
		CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
		for(int idx = 0; ; idx++) {
			final String identityID = ownIdentities.get("Identity" + idx);
			if(identityID == null || identityID.equals(""))
				break;
			final String nickname = ownIdentities.get("Nickname" + idx);
			if(nickname == null || nickname.length() == 0 || hasFreetalkContext(ownIdentities, idx) || isStoredAsOwnIdentity(identityID))
				continue; // Not imported, see parseOwnIdentities(), or imported already

			final SimpleFieldSet params = new SimpleFieldSet(true);
			params.putOverwrite("Message", "AddContext");
			params.putOverwrite("Identity", identityID);
			params.putOverwrite("Context", Freetalk.WOT_CONTEXT);
			chain = chain.thenCompose(v -> request(params, "ContextAdded")).handle((reply, failure) -> {
				if(failure != null) {
					Logger.error(this, "Adding the Freetalk context to the own identity " + identityID + " failed, not importing it",
						unwrap(failure));
					failed.add(identityID);
				}
				return null;
			});
		}
		return chain.thenApply(v -> failed);
	}
	
	/**
	 * Imports the identities of the snapshot from which an own identity wants messages, see
	 * {@link WoTScoreSnapshot#getImportableIdentityIDs()}: the same set as the reply to the {@code GetIdentitiesByScore} without
	 * {@code Truster} which Freetalk sent every hour before. Then replaces {@link #mLastIdentityFetchIDs} with it, for the garbage
	 * collection.
	 * 
	 * Only looks up in the database the identities which are not in the previous {@link #mLastIdentityFetchIDs}, all of them after a
	 * restart or a failed poll: the other ones were imported or found by a previous poll, and only the garbage collection, which keeps
	 * them, deletes identities which are not own identities. Nothing else must be updated: WoT does not change the nickname of an
	 * identity once it has one, and an identity which loses the Freetalk context is not listed anymore, so it is garbage collected.
	 * 
	 * Takes and frees the lock of this identity manager for each identity to allow other threads to access it meanwhile.
	 */
	private void importIdentities(final WoTScoreSnapshot snapshot) {
		final HashSet<String> receivedIDs = snapshot.getImportableIdentityIDs();
		final HashSet<String> knownIDs;
		synchronized(this) {
			if(mIdentityFetchInProgress)
				return;
			// Keeps garbageCollectIdentities() from running before mLastIdentityFetchIDs contains the identities imported meanwhile.
			mIdentityFetchInProgress = true;
			knownIDs = mLastIdentityFetchIDs;
		}
		
		final long startTime = CurrentTimeUTC.getInMillis();
		final long fetchID = mRandom.nextLong();
		final ArrayList<String> lookedUpIDs = WoTScoreSnapshot.getUnknownIDs(receivedIDs, knownIDs);
		int newCount = 0;
		boolean complete = false;
		try {
			for(String identityID : lookedUpIDs) {
				final WoTScoreSnapshot.IdentityData identity = snapshot.getIdentityData(identityID);
				switch(storeReceivedIdentity(false, identityID, identity.requestURI, null, identity.nickname, fetchID)) {
					case NEW:
						++newCount;
						break;
					case FAILED:
						receivedIDs.remove(identityID); // So the next poll tries again
						break;
					case EXISTING:
						break;
				}
				Thread.yield();
			}
			complete = true;
		} finally {
			synchronized(this) {
				// Disable garbage collection until the next complete import if this one failed
				mLastIdentityFetchIDs = complete ? receivedIDs : null;
				mIdentityFetchInProgress = false;
			}
		}
		
		if(newCount > 0 || logMINOR) {
			Logger.normal(this, "Imported identities from the snapshot in " + (CurrentTimeUTC.getInMillis() - startTime) + " ms: "
				+ receivedIDs.size() + " received, " + lookedUpIDs.size() + " looked up, " + newCount + " new");
		}
	}
	
	/**
	 * Fetches the own identities with positive score from WoT and stores them in the database, see
	 * {@link #parseOwnIdentities(SimpleFieldSet, Set)}. Does not wait for WoT: The reply is parsed on {@link #mPollExecutor} when it
	 * arrives.
	 *
	 * @return Completes when the own identities are stored, at once if a fetch is in progress or the last one was less than
	 *     {@link #MINIMAL_OWN_IDENTITY_FETCH_DELAY} ago. Fails if WoT failed.
	 */
	private CompletableFuture<Void> fetchOwnIdentities() {
		// parseOwnIdentities() acquires and frees the WoTIdentityManager-lock for each identity to allow other threads to access the identity manager while the
		// parsing is in progress. Therefore, we do not take the lock for the whole execution of this function.
		synchronized(this) {
			if(mOwnIdentityFetchInProgress)
				return CompletableFuture.completedFuture(null);

			long now = CurrentTimeUTC.getInMillis();
			if((now - mLastOwnIdentityFetchTime) < MINIMAL_OWN_IDENTITY_FETCH_DELAY)
				return CompletableFuture.completedFuture(null);

			mOwnIdentityFetchInProgress = true;
		}

		Logger.normal(this, "Requesting own identities from WoT ...");
		SimpleFieldSet p2 = new SimpleFieldSet(true);
		p2.putOverwrite("Message","GetOwnIdentities");
		return request(p2, "OwnIdentities")
			.thenComposeAsync(params -> addFreetalkContexts(params)
				.thenAcceptAsync(contextFailedIDs -> parseOwnIdentities(params, contextFailedIDs), mPollExecutor), mPollExecutor)
			.whenComplete((v, failure) -> {
				synchronized(this) {
					// Disable garbage collection for the next iteration since importing failed
					if(failure != null)
						mLastOwnIdentityFetchIDs = null;
					mOwnIdentityFetchInProgress = false;
					mLastOwnIdentityFetchTime = CurrentTimeUTC.getInMillis();
				}
			});
	}
	

	private void onNewIdentityAdded(Identity identity) {
		Logger.normal(this, "onNewIdentityAdded " + identity);
		
		mShortestUniqueNicknameCacheNeedsUpdate = true;
		
		doNewIdentityCallbacks(identity);
		
		// Not own identities: updateFetchedIdentities() starts fetching them if an own identity wants their messages.
	}

	/**
	 * Called by this WoTIdentityManager after a new WoTIdentity has been stored to the database and before committing the transaction.
	 * 
	 * You have to lock this WoTIdentityManager, the PersistentTaskManager and the database before calling this function.
	 * 
	 * Does not add the Freetalk context to the identity in WoT, since that would wait for WoT while holding these locks: The callers
	 * did it before, see {@link #parseOwnIdentities(SimpleFieldSet)} and {@link #createOwnIdentity(String, boolean, boolean, boolean,
	 * boolean)}.
	 */
	private void onNewOwnIdentityAdded(OwnIdentity identity) {
		Logger.normal(this, "onNewOwnIdentityAdded " + identity);
		
		WoTOwnIdentity newIdentity = (WoTOwnIdentity)identity;
		
		PersistentTask introductionTask = new IntroduceIdentityTask((WoTOwnIdentity)newIdentity);
		mFreetalk.getTaskManager().storeTaskWithoutCommit(introductionTask);
		
		doNewOwnIdentityCallbacks(newIdentity);
		onShouldFetchStateChanged(newIdentity, false, true);
	}
	
	private void beforeIdentityDeletion(Identity identity) {
		Logger.normal(this, "beforeIdentityDeletion " + identity);
		
		doIdentityDeletedCallbacks(identity);
		
		if(!(identity instanceof OwnIdentity) // Don't call it twice
				&& mFetchedIdentityIDs.remove(identity.getID()))
			onShouldFetchStateChanged(identity, true, false);
	}
	
	private void beforeOwnIdentityDeletion(OwnIdentity identity) {
		Logger.normal(this, "beforeOwnIdentityDeletion " + identity);
		
		doOwnIdentityDeletedCallbacks(identity);
		onShouldFetchStateChanged(identity, true, false);
	}
	
	/**
	 * Gets from WoT the scores and trusts of the identities with the Freetalk context in the view of each own identity, like Sone
	 * does: per own identity, {@code GetIdentitiesByScore} with {@code Truster}, {@code Selection} {@code +} (score of 0 or more)
	 * then {@code -} (negative score), {@code Context} = Freetalk and {@code WantTrustValues=true}. WoT filters itself, so the replies
	 * only list the identities which matter to Freetalk. Two FCP calls per own identity instead of one per identity.
	 * 
	 * Polls the own identities which are in the database: The caller should fetch them from WoT before. Sends one request after the
	 * other, when WoT replied to the previous one, so a poll has at most one request waiting in WoT. Does not wait for WoT.
	 *
	 * @return Completes with the snapshot when WoT replied to all requests. Fails if WoT failed.
	 */
	private CompletableFuture<WoTScoreSnapshot> pollSnapshot() {
		final ArrayList<String> ownIdentityIDs = new ArrayList<String>();
		synchronized(this) {
			for(WoTOwnIdentity ownIdentity : ownIdentityIterator())
				ownIdentityIDs.add(ownIdentity.getID());
		}

		final WoTScoreSnapshot result = new WoTScoreSnapshot();
		CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
		for(final String ownIdentityID : ownIdentityIDs)
			chain = chain.thenCompose(v -> pollOwnIdentity(result, ownIdentityID));
		return chain.thenApply(v -> result);
	}

	/** Adds the replies to {@code GetIdentitiesByScore} for the own identity to the snapshot, see {@link #pollSnapshot()}. */
	private CompletableFuture<Void> pollOwnIdentity(final WoTScoreSnapshot snapshot, final String ownIdentityID) {
		return requestIdentitiesByScore(ownIdentityID, "+")
			.thenCompose(positive -> requestIdentitiesByScore(ownIdentityID, "-").thenAcceptAsync(negative -> {
				// The parsing of the replies is not done in the thread of fred which delivered them
				try {
					snapshot.addReply(ownIdentityID, positive);
					snapshot.addReply(ownIdentityID, negative);
				} catch(FSParseException e) {
					throw new CompletionException(e);
				}
			}, mPollExecutor))
			.exceptionally(failure -> {
				if(!(unwrap(failure) instanceof NoSuchIdentityException))
					throw failure instanceof CompletionException ? (CompletionException)failure : new CompletionException(failure);
				// Deleted in WoT, the garbage collection of own identities deletes it soon. Not polling it is right: WoT does not
				// list the identities which only it wants anymore. The snapshot cannot answer for it meanwhile.
				Logger.normal(this, "Own identity not in WoT anymore, not polling it: " + ownIdentityID);
				return null;
			});
	}

	private CompletableFuture<SimpleFieldSet> requestIdentitiesByScore(final String ownIdentityID, final String selection) {
		final SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", "GetIdentitiesByScore");
		request.putOverwrite("Truster", ownIdentityID);
		request.putOverwrite("Selection", selection);
		request.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		request.putOverwrite("WantTrustValues", "true");
		return request(request, "Identities");
	}

	/**
	 * Uses the polled {@link WoTScoreSnapshot}: publishes it, then starts fetching the message lists of the identities from which an
	 * own identity wants messages, and stops fetching the other ones, see {@link #mFetchedIdentityIDs}. Called at the end of each poll,
	 * see {@link #finishPoll(Poll, WoTScoreSnapshot, Throwable)}.
	 * 
	 * Before, Freetalk subscribed to the message list USK of every known identity, also the ones which never post and the ones
	 * which no own identity wants messages from.
	 * 
	 * @param trustChangeCount The value of {@link #mTrustChangeCount} before the snapshot was polled.
	 * @param pollStart When the poll started.
	 * @param importIdentities Whether to import the identities of the snapshot, see {@link #importIdentities(WoTScoreSnapshot)}. They are
	 *     imported before the wanted ones are fetched, also if a trust was changed during the poll.
	 * @return True if a trust was changed during the poll: The snapshot was not kept, and the caller must poll again at once.
	 */
	private boolean updateFetchedIdentities(final WoTScoreSnapshot snapshot, final int trustChangeCount, final long pollStart,
			final boolean importIdentities) {
		final boolean trustChanged;
		synchronized(mSnapshotLock) {
			trustChanged = mTrustChangeCount.get() != trustChangeCount;
			// Else it may hold a score from before the new trust: keep the current snapshot, in which the score of the pair is pending.
			if(!trustChanged)
				mSnapshot = snapshot;
		}
		final HashSet<String> wanted = snapshot.getWantedIdentityIDs();
		Logger.normal(this, "Polled WoT in " + (CurrentTimeUTC.getInMillis() - pollStart) + " ms: " + snapshot.size() + " scores of "
			+ snapshot.getIdentityCount() + " identities for " + snapshot.getOwnIdentityCount() + " own identities, " + wanted.size()
			+ " wanted" + (trustChanged ? "; a trust changed meanwhile, not keeping it" : ""));
		if(importIdentities) {
			try {
				importIdentities(snapshot);
			} catch(RuntimeException e) {
				Logger.error(this, "Importing the identities of the snapshot failed, will retry.", e);
			}
		}
		if(trustChanged)
			return true; // The scores may be from before the new trust: poll again instead of using them
		
		synchronized(this) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				final ArrayList<String> started = new ArrayList<String>();
				final ArrayList<String> stopped = new ArrayList<String>();
				
				for(String identityID : wanted) {
					if(mFetchedIdentityIDs.contains(identityID))
						continue;
					try {
						final WoTIdentity identity = getIdentity(identityID);
						if(identity instanceof OwnIdentity)
							continue; // Always fetched
						onShouldFetchStateChanged(identity, false, true);
						started.add(identityID);
					} catch(NoSuchIdentityException e) {
						// Not imported, for example because its nickname is invalid
					}
				}
				
				for(String identityID : mFetchedIdentityIDs) {
					if(wanted.contains(identityID))
						continue;
					try {
						onShouldFetchStateChanged(getIdentity(identityID), true, false);
					} catch(NoSuchIdentityException e) {
						// Deleted meanwhile, beforeIdentityDeletion() should have removed it
					}
					stopped.add(identityID);
				}
				
				Persistent.checkedCommit(db, this);
				
				mFetchedIdentityIDs.addAll(started);
				mFetchedIdentityIDs.removeAll(stopped);
				if(!started.isEmpty() || !stopped.isEmpty() || logMINOR) {
					Logger.normal(this, "Fetching the message lists of " + mFetchedIdentityIDs.size() + " identities: started "
						+ started.size() + ", stopped " + stopped.size());
				}
			} catch(RuntimeException e) {
				Persistent.checkedRollback(db, this, e);
			}
		}
		}
		return false;
	}
	
	private void onShouldFetchStateChanged(Identity author, boolean oldShouldFetch, boolean newShouldFetch) {
		Logger.normal(this, "onShouldFetchStateChanged " + author);
		doShouldFetchStateChangedCallbacks(author, oldShouldFetch, newShouldFetch);
	}
	
	private void importIdentity(boolean ownIdentity, String identityID, String requestURI, String insertURI, String nickname, long fetchID) {
		synchronized(mFreetalk.getTaskManager()) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				Logger.normal(this, "Importing identity from WoT: " + requestURI);
				final WoTIdentity id = ownIdentity ? new WoTOwnIdentity(identityID, new FreenetURI(requestURI), new FreenetURI(insertURI), nickname) :
					new WoTIdentity(identityID, new FreenetURI(requestURI), nickname);

				id.initializeTransient(mFreetalk);
				id.setLastReceivedFromWoT(fetchID);
				id.storeWithoutCommit();

				onNewIdentityAdded(id);

				if(ownIdentity)
					onNewOwnIdentityAdded((WoTOwnIdentity)id);

				id.checkedCommit(this);
			}
			catch(Exception e) {
				Persistent.checkedRollbackAndThrow(db, this, new RuntimeException(e));
			}
		}
		}
	}
	
	/** The result of {@link WoTIdentityManager#storeReceivedIdentity(boolean, String, String, String, String, long)}. */
	private static enum ReceivedIdentityResult {
		/** The identity was imported. */
		NEW,
		/** The identity was in the database already, with the right type. */
		EXISTING,
		/** Importing the identity failed, it is not in the database. */
		FAILED
	}
	
	/**
	 * Imports an identity received from WoT if it is not in the database, or replaces it if its type changed (own identity or not).
	 * Takes the lock of this identity manager: the caller must not hold the lock of the database.
	 */
	@SuppressWarnings("unchecked")
	private ReceivedIdentityResult storeReceivedIdentity(boolean ownIdentity, String identityID, String requestURI, String insertURI,
			String nickname, long fetchID) {
		
		synchronized(this) { /* We lock here and not during the whole parsing to allow other threads to execute */
			Query q = db.query(); // TODO: Encapsulate the query in a function...
			q.constrain(WoTIdentity.class);
			q.descend("mID").constrain(identityID);
			ObjectSet<WoTIdentity> result = q.execute();
			WoTIdentity id = null; 
			
			if(result.size() == 0) {
				try {
					importIdentity(ownIdentity, identityID, requestURI, insertURI, nickname, fetchID);
					return ReceivedIdentityResult.NEW;
				}
				catch(Exception e) {
					Logger.error(this, "Importing a new identity failed.", e);
					return ReceivedIdentityResult.FAILED;
				}
			} else {
				if(logDEBUG) Logger.debug(this, "Not importing already existing identity " + requestURI);
				
				assert(result.size() == 1);
				id = result.next();
				id.initializeTransient(mFreetalk);
				
				if(ownIdentity != (id instanceof WoTOwnIdentity)) {
					// The type of the identity changed so we need to delete and re-import it.
					
					try {
						Logger.normal(this, "Identity type changed, replacing it: " + id);
						// We MUST NOT take the following locks because deleteIdentity does other locks (MessageManager/TaskManager) which must happen before...
						// synchronized(id)
						// synchronized(Persistent.transactionLock(db)) 
						deleteIdentity(id, mFreetalk.getMessageManager(), mFreetalk.getTaskManager());
						importIdentity(ownIdentity, identityID, requestURI, insertURI, nickname, fetchID);
					}
					catch(Exception e) {
						Logger.error(this, "Replacing a WoTIdentity with WoTOwnIdentity failed.", e);
						return ReceivedIdentityResult.FAILED;
					}
					
				}
				// Normal case: Nothing to store, the set of received IDs keeps the identity from being garbage collected.
				return ReceivedIdentityResult.EXISTING;
			}
		}
	}
	
	/** @return True if the identity is in the database as an own identity. Takes the lock of this identity manager for a moment. */
	private boolean isStoredAsOwnIdentity(String identityID) {
		try {
			getOwnIdentity(identityID);
			return true;
		} catch(NoSuchIdentityException e) {
			return false;
		}
	}

	/** @return True if the reply to {@code GetOwnIdentities} lists the Freetalk context for the own identity with the given index. */
	static boolean hasFreetalkContext(SimpleFieldSet ownIdentities, int index) {
		for(int i = 0; ; ++i) {
			final String context = ownIdentities.get("Contexts" + index + ".Context" + i);
			if(context == null)
				return false;
			if(context.equals(Freetalk.WOT_CONTEXT))
				return true;
		}
	}

	/**
	 * Imports the own identities received from WoT which are not in the database. The Freetalk context was added before to the ones
	 * which will be imported, see {@link #addFreetalkContexts(SimpleFieldSet)}.
	 *
	 * Must be called without holding any lock of Freetalk.
	 *
	 * @param contextFailedIDs The own identities to which adding the Freetalk context failed: They are not imported.
	 */
	private void parseOwnIdentities(SimpleFieldSet params, Set<String> contextFailedIDs) {
		Logger.normal(this, "Parsing received own identities...");
	
		int idx;
		int ignoredCount = 0;
		int newCount = 0;
		
		long fetchID = mRandom.nextLong();
		final HashSet<String> receivedIDs = new HashSet<String>();
		
		for(idx = 0; ; idx++) {
			String identityID = params.get("Identity"+idx);
			if(identityID == null || identityID.equals("")) /* TODO: Figure out whether the second condition is necessary */
				break;
			String requestURI = params.get("RequestURI"+idx);
			String insertURI = params.get("InsertURI"+idx);
			String nickname = params.get("Nickname"+idx);
			
			if(nickname == null || nickname.length() == 0) {
				// If an identity publishes an invalid nickname in one of its first WoT inserts then WoT will return an empty
				// nickname for that identity until a new XML was published with a valid nickname. We ignore the identity until
				// then to prevent confusing error logs.
				// TODO: Maybe handle this in WoT. Would require checks in many places though.
				continue;
			}
			
			receivedIDs.add(identityID);
			
			// Its context was added before, without holding a lock, since importing it holds the locks of this identity manager, the
			// task manager and the database. If it failed, the identity is not imported, the next fetch retries.
			if(contextFailedIDs.contains(identityID))
				continue;

			switch(storeReceivedIdentity(true, identityID, requestURI, insertURI, nickname, fetchID)) {
				case NEW:
					++newCount;
					break;
				case EXISTING:
					++ignoredCount;
					break;
				case FAILED:
					break;
			}
			
			Thread.yield();
		}
		
		try {
			final int expectedIdentityAmount = params.getInt("Amount");
			if(idx == expectedIdentityAmount) {
				// We must update the fetch-ID after the parsing and only if the parsing succeeded:
				// If we updated before the parsing and parsing failed then the garbage collector would delete identities.
				synchronized(this) {
					mLastOwnIdentityFetchIDs = receivedIDs;
				}
			} else { // Importing failed - we received a corrupted data set
				Logger.error(this, "Parsed identity count does not match expected amount: expected: " + expectedIdentityAmount + "; actual amount: " + idx);
				
				// Disable garbage collection for the next iteration since importing failed
				synchronized(this) {
					mLastOwnIdentityFetchIDs = null;
				}
			}
		} catch(FSParseException e) {
			Logger.error(this, "GetOwnIdentities did not specify Amount of identities! Maybe WOT older than build0012?", e);
		}
		
		Logger.normal(this, "parseOwnIdentities() received " + idx + " identities. Ignored " + ignoredCount + "; New: " + newCount );
	}

	private void garbageCollectIdentities() {
		garbageCollectIdentities(true);
		garbageCollectIdentities(false);
	}
	
	/**
	 * Deletes all identities which were not received by the last complete fetch from WoT, see mLast(Own)IdentityFetchIDs.
	 */
	@SuppressWarnings("unchecked")
	private void garbageCollectIdentities(boolean ownIdentities) {
		final MessageManager messageManager = mFreetalk.getMessageManager();
		final PersistentTaskManager taskManager = mFreetalk.getTaskManager();
		
		synchronized(this) {
			// We must abort garbage collection if an identity fetch is in progress since a new identity is imported before the
			// fetch completes and mLast(Own)IdentityFetchIDs, which would not contain it yet, is replaced.
			if(mIdentityFetchInProgress || mOwnIdentityFetchInProgress)
				return;
			
			final HashSet<String> acceptIDs = ownIdentities ? mLastOwnIdentityFetchIDs : mLastIdentityFetchIDs;
			if(acceptIDs == null)
				return;

			Query q = db.query();
			if(ownIdentities)
				q.constrain(WoTOwnIdentity.class);
			else {
				q.constrain(WoTIdentity.class);
				q.constrain(WoTOwnIdentity.class).not();
			}
			
			ObjectSet<WoTIdentity> result = q.execute();
			
			// Collect them before deleting: deleting while iterating the result of the query is not safe
			final ArrayList<WoTIdentity> obsolete = new ArrayList<WoTIdentity>();
			for(WoTIdentity identity : result) {
				identity.initializeTransient(mFreetalk);
				if(!acceptIDs.contains(identity.getID()))
					obsolete.add(identity);
			}

			for(WoTIdentity identity : obsolete) {
				identity.initializeTransient(mFreetalk);
				if(logDEBUG) Logger.debug(this, "Garbage collecting identity " + identity);
				deleteIdentity(identity, messageManager, taskManager);
			}

			if(mShortestUniqueNicknameCacheNeedsUpdate)
				updateShortestUniqueNicknameCache();
		}
	}
	
	private synchronized void deleteIdentity(WoTIdentity identity, MessageManager messageManager, PersistentTaskManager taskManager) {
		identity.initializeTransient(mFreetalk);
		
		beforeIdentityDeletion(identity);

		if(identity instanceof WoTOwnIdentity)
 			beforeOwnIdentityDeletion((WoTOwnIdentity)identity);
		
		synchronized(identity) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				identity.deleteWithoutCommit();
				
				Logger.normal(this, "Identity deleted: " + identity);
				identity.checkedCommit(this);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(db, this, e);
			}
		}
		}
		
		mShortestUniqueNicknameCacheNeedsUpdate = true;
	}

	/**
	 * Returns the connection to WoT. Opens a new one if there is none, or if WoT was unloaded or
	 * reloaded since it was opened.
	 * @throws WoTDisconnectedException If WoT is not loaded.
	 */
	private FCPPluginConnection getConnection() throws WoTDisconnectedException {
		if(mIsUnitTest)
			throw new WoTDisconnectedException();

		final PluginRespirator pr = mFreetalk.getPluginRespirator();
		final FCPPluginConnection connection;
		boolean reconnected = false;
		boolean dropped = false;
		synchronized(mConnectionLock) {
			try {
				final ServerSideFCPMessageHandler wot
					= pr.getNode().getPluginManager().getPluginFCPServer(Freetalk.WOT_PLUGIN_NAME);

				if(mConnection == null || mConnectedWoT.get() != wot) {
					dropped = mConnection != null;
					mConnection = pr.connectToOtherPlugin(Freetalk.WOT_PLUGIN_NAME, this);
					mConnectedWoT = new WeakReference<ServerSideFCPMessageHandler>(wot);
					reconnected = true;
				}
			} catch(PluginNotFoundException e) {
				dropped = mConnection != null;
				mConnection = null;
				mConnectedWoT = null;
			}
			connection = mConnection;
		}

		// Not inside the lock: Freetalk has its own one, and the callers of the requests may take any lock.
		if(dropped)
			mPendingRequests.failAll(); // Their replies would arrive on the old connection, if ever
		if(connection == null) {
			mFreetalk.handleWotDisconnected();
			throw new WoTDisconnectedException();
		}
		if(reconnected)
			mFreetalk.handleWotConnected();
		return connection;
	}

	/**
	 * Drops the given connection to WoT so {@link #getConnection()} opens a new one, unless it was
	 * replaced already. Fails the requests which wait for a reply on it.
	 */
	private void disconnect(FCPPluginConnection connection) {
		boolean dropped = false;
		synchronized(mConnectionLock) {
			if(mConnection == connection) {
				mConnection = null;
				mConnectedWoT = null;
				dropped = true;
			}
		}
		if(dropped)
			mPendingRequests.failAll();
	}

	/**
	 * Handles the FCP messages from WoT: The replies to the requests sent by {@link #sendRequest(SimpleFieldSet, String, boolean)},
	 * which {@link #mPendingRequests} matches with their request. WoT only sends messages on its own for subscriptions, which we do
	 * not use.
	 */
	@Override public FCPPluginMessage handlePluginFCPMessage(FCPPluginConnection connection,
			FCPPluginMessage message) {

		if(message.isReplyMessage()) {
			if(mPendingRequests.onReply(message, CurrentTimeUTC.getInMillis()) == null) {
				// For example the reply to a request which was failed when its connection was dropped
				Logger.warning(this, "Reply from WoT to an unknown request, maybe one which failed meanwhile: " + message);
			}
			return null; // Replying to a reply is not allowed.
		}

		Logger.warning(this, "Unexpected FCP message from WoT: " + message);
		return FCPPluginMessage.constructErrorReply(message, "NotSupported", "Freetalk does not handle FCP messages from WoT");
	}

	/**
	 * Called by {@link #mPendingRequests} when WoT replied to the requests which kept it busy, or when they were lost: Polls at once if
	 * the main loop did not poll because WoT was busy, and sends the pending trust changes. Takes no lock of Freetalk.
	 */
	private void onWoTAvailable() {
		Logger.normal(this, "WoT is not busy anymore, sending requests again");
		if(mPollSkippedWhileBusy) {
			mPollSkippedWhileBusy = false;
			pollSoon();
		}
		mFreetalk.getMessageManager().sendTrustChangesSoon();
	}

	/**
	 * Opens a connection to WoT if there is none, and checks that it is alive: Sends a Ping, which WoT answers without its lock, and
	 * reconnects if WoT did not answer the previous one within {@link #WOT_PING_TIMEOUT}. Does not wait for WoT. Called by the main
	 * loop only.
	 *
	 * @return False if WoT is not loaded.
	 */
	private boolean connectToWoT() {
		final FCPPluginConnection connection;
		try {
			connection = getConnection(); /* Reconnects if WoT was unloaded or reloaded */
		} catch(WoTDisconnectedException e) {
			return false;
		}

		final PendingWoTRequests.Request ping = mPing;
		if(ping != null && !ping.getResult().isDone()
				&& CurrentTimeUTC.getInMillis() - ping.mSendTime >= WOT_PING_TIMEOUT) {
			Logger.warning(this, "WoT did not reply to " + ping + " in time, reconnecting");
			disconnect(connection);
		}

		if(ping == null || ping.getResult().isDone()) {
			final SimpleFieldSet sfs = new SimpleFieldSet(true);
			sfs.putOverwrite("Message", "Ping");
			try {
				/* Verify that the connection is still alive */
				mPing = sendRequest(sfs, "Pong", true);
			} catch(WoTDisconnectedException e) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Sends {@code GetOwnIdentities}, which needs the lock of WoT but is quick, even though WoT is busy, unless the previous one is
	 * still waiting for its reply: So {@link #mPendingRequests} notices a lost reply. Ignores the reply. Called by the main loop only,
	 * instead of polling while WoT is busy.
	 */
	private void sendProbe() {
		if(mProbe != null && !mProbe.getResult().isDone())
			return;
		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "GetOwnIdentities");
		try {
			mProbe = sendRequest(sfs, "OwnIdentities", true);
		} catch(WoTDisconnectedException e) {
			Logger.normal(this, "Sending the probe to WoT failed", e);
		}
	}

	/**
	 * The main loop: Every {@link #POLL_PERIOD}, checks the connection to WoT, see {@link #connectToWoT()}, and starts a poll, see
	 * {@link #startPoll()}, unless one is outstanding: the poll waits for WoT without blocking a thread, and its steps run when the
	 * replies arrive. So at most one poll is outstanding, also if WoT is busy for long. While WoT is busy, the poll is not started,
	 * see {@link #onWoTAvailable()}.
	 *
	 * {@link #setTrust(OwnIdentity, Identity, byte, String)} may run it at once, see {@link #pollSoon()}: If a poll is outstanding then,
	 * it polls again as soon as it is finished, see {@link #mPollGuard}.
	 */
	@Override public void run() {
		if(logDEBUG) Logger.debug(this, "Main loop running...");

		mConnectedToWoT = connectToWoT();
		final long sleepTime = mConnectedToWoT ? POLL_PERIOD : WOT_RECONNECT_DELAY;
		if(logDEBUG) Logger.debug(this, "Running again in " + (sleepTime / 1000) + " seconds.");
		mTicker.queueTimedJob(this, "Freetalk " + this.getClass().getSimpleName(), sleepTime, false, true);
		if(!mConnectedToWoT)
			return;

		final boolean busy = mPendingRequests.isBusy(CurrentTimeUTC.getInMillis());
		if(busy)
			sendProbe();

		if(!mPollGuard.tryStart()) {
			if(logDEBUG) Logger.debug(this, "A poll is outstanding, it will poll again when it is finished.");
			return;
		}

		if(busy) {
			mPollGuard.finish();
			// The poll would fail at once: onWoTAvailable() polls when WoT replied.
			mPollSkippedWhileBusy = true;
			if(logMINOR) {
				final PendingWoTRequests.Request oldest = mPendingRequests.getOldest();
				Logger.minor(this, "Not polling: WoT has not replied to " + mPendingRequests.size() + " requests"
					+ (oldest != null ? ", the oldest one, " + oldest + ", was sent "
						+ (CurrentTimeUTC.getInMillis() - oldest.mSendTime) / 1000 + " s ago." : "."));
			}
			return;
		}

		startPoll();
	}

	/** A poll of WoT, from {@link WoTIdentityManager#startPoll()} to {@link WoTIdentityManager#finishPoll(Poll, WoTScoreSnapshot, Throwable)}. */
	private static final class Poll {
		final long mStartTime = CurrentTimeUTC.getInMillis();
		/** Set when the own identities were fetched. */
		volatile boolean mOwnIdentitiesFetched = false;
		/** {@link WoTIdentityManager#mTrustChangeCount} before the snapshot was polled. */
		volatile int mTrustChangeCount;
	}

	/**
	 * Polls WoT, i.e. fetches the own identities, see {@link #fetchOwnIdentities()}, and then the {@link WoTScoreSnapshot}, see
	 * {@link #pollSnapshot()}. Does not wait for WoT: The steps run on {@link #mPollExecutor} when the replies arrived, and the poll
	 * ends with {@link #finishPoll(Poll, WoTScoreSnapshot, Throwable)}, also if WoT failed. The caller must have started it with
	 * {@link #mPollGuard}.
	 */
	private void startPoll() {
		final Poll poll = new Poll();
		CompletableFuture.completedFuture(null)
			// Fetch the own identities first to prevent own-identities from being imported as normal identity, and to poll the snapshot
			// for all of them.
			.thenCompose(v -> fetchOwnIdentities())
			.handle((v, failure) -> {
				if(failure != null)
					Logger.error(this, "Fetching own identities failed.", unwrap(failure));
				poll.mOwnIdentitiesFetched = failure == null;
				poll.mTrustChangeCount = mTrustChangeCount.get();
				return null;
			})
			.thenCompose(v -> pollSnapshot())
			.whenCompleteAsync((snapshot, failure) -> finishPoll(poll, snapshot, failure), mPollExecutor);
	}

	/**
	 * Ends the poll started by {@link #startPoll()}: Uses the snapshot, see
	 * {@link #updateFetchedIdentities(WoTScoreSnapshot, int, long, boolean)}, and imports the identities from it. Every
	 * {@link #THREAD_PERIOD} on average, also garbage collects the identities. Polls again at once if a trust was changed during the
	 * poll or if a poll was asked for meanwhile.
	 *
	 * @param snapshot Null if the poll failed.
	 * @param failure Why the poll failed, null if it did not.
	 */
	private void finishPoll(final Poll poll, final WoTScoreSnapshot snapshot, final Throwable failure) {
		boolean pollAgain = false;
		try {
			if(snapshot != null) {
				// Without the own identities, the snapshot may miss identities which only a new own identity wants: do not import
				// nor garbage collect then.
				pollAgain = updateFetchedIdentities(snapshot, poll.mTrustChangeCount, poll.mStartTime, poll.mOwnIdentitiesFetched);
			} else {
				final Throwable cause = unwrap(failure);
				if(cause instanceof WoTBusyException)
					mPollSkippedWhileBusy = true; // onWoTAvailable() polls again
				Logger.warning(this, "Getting the scores and trusts of the own identities failed, will retry.", cause);
			}

			final long now = CurrentTimeUTC.getInMillis();
			if(poll.mOwnIdentitiesFetched && now >= mNextGarbageCollectionTime) {
				mNextGarbageCollectionTime = now + THREAD_PERIOD/2 + mRandom.nextInt(THREAD_PERIOD);
				garbageCollectIdentities();
			}
		} catch(RuntimeException e) {
			Logger.error(this, "Using the poll of WoT failed", e);
		} finally {
			pollAgain |= mPollGuard.finish();
			if(pollAgain)
				pollSoon();
		}

		if(logDEBUG) Logger.debug(this, "Poll finished.");
	}

	@Override public int getPriority() {
		return NativeThread.MIN_PRIORITY;
	}

	@Override public void start() {
		if(logDEBUG) Logger.debug(this, "Starting...");
		
		if(logDEBUG)
			deleteDuplicateIdentities();
		
		mTicker.queueTimedJob(this, "Freetalk " + this.getClass().getSimpleName(), 0, false, true);
		
		// TODO: Queue this as a job aswell.
		try {
			updateShortestUniqueNicknameCache();
		} catch(Exception e) {
			Logger.error(this, "Initializing shortest unique nickname cache failed", e);
		}
		
		if(logDEBUG) Logger.debug(this, "Started.");
	}
	
	/**
	 * Checks for duplicate identity objects and deletes duplicates if they exist.
	 * I have absolutely NO idea why Bombe does happen to have a duplicate identity, I see no code path which could cause this.
	 * TODO: Get rid of this function if nobody reports a duplicate for some time - the function was added at 2011-01-10
	 */
	private synchronized void deleteDuplicateIdentities() {
		WoTMessageManager messageManager = mFreetalk.getMessageManager();
		PersistentTaskManager taskManager = mFreetalk.getTaskManager();
		
		synchronized(messageManager) {
		synchronized(taskManager) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				HashSet<String> deleted = new HashSet<String>();

				Logger.debug(this, "Searching for duplicate identities ...");

				for(WoTIdentity identity : getAllIdentities()) {
					Query q = db.query();
					q.constrain(WoTIdentity.class);
					q.descend("mID").constrain(identity.getID());
					q.constrain(identity).identity().not();
					ObjectSet<WoTIdentity> duplicates = new Persistent.InitializingObjectSet<WoTIdentity>(mFreetalk, q);
					
					for(WoTIdentity duplicate : duplicates) {
						if(deleted.contains(duplicate.getID()) == false) {
							Logger.error(duplicate, "Deleting duplicate identity " + duplicate.getRequestURI());
							deleteIdentity(duplicate, messageManager, taskManager);
						}
					}
					deleted.add(identity.getID());
				}
				Persistent.checkedCommit(db, this);

				Logger.debug(this, "Finished searching for duplicate identities.");
			}
			catch(RuntimeException e) {
				Persistent.checkedRollback(db, this, e);
			}
		}
		}
		}
	}

	@Override public void terminate() {
		if(logDEBUG) Logger.debug(this, "Terminating ...");
		mTicker.shutdown();
		if(logDEBUG) Logger.debug(this, "Terminated.");
	}

	
	// TODO: This function should be a feature of WoT.
	private synchronized void updateShortestUniqueNicknameCache() {
		if(logDEBUG) Logger.debug(this, "Updating shortest unique nickname cache...");
		
		// We don't use getAllIdentities() because we do not need to have intializeTransient() called on each identity, we only query strings anyway.
		final Query q = db.query();
		q.constrain(WoTIdentity.class);
		ObjectSet<WoTIdentity> result = new Persistent.InitializingObjectSet<WoTIdentity>(mFreetalk, q);
		final WoTIdentity[] identities = result.toArray(new WoTIdentity[result.size()]);
		
		Arrays.sort(identities, new Comparator<WoTIdentity>() {

			@Override public int compare(WoTIdentity i1, WoTIdentity i2) {
				return i1.getFreetalkAddress().compareToIgnoreCase(i2.getFreetalkAddress());
			}
			
		});
		
		final String[] nicknames = new String[identities.length];
		
		for(int i=0; i < identities.length; ++i) {
			nicknames[i] = identities[i].getNickname();
			
			int minLength = nicknames[i].length();
			int firstDuplicate;
			
			do {
				firstDuplicate = i;
				
				while((firstDuplicate-1) >= 0 && nicknames[firstDuplicate-1].equalsIgnoreCase(nicknames[i])) {
					--firstDuplicate;
				}
			
				if(firstDuplicate < i) {
					++minLength;
					
					for(int j=i; j >= firstDuplicate; --j) {
						nicknames[j] = identities[j].getFreetalkAddress(minLength);
					}
				}
			} while(firstDuplicate != i);
		}
		
		final HashMap<String,String> newCache = new HashMap<String, String>(identities.length * 2);
		
		for(int i = 0; i < identities.length; ++i)
			newCache.put(identities[i].getID(), nicknames[i]);
		
		mShortestUniqueNicknameCache = newCache;
		mShortestUniqueNicknameCacheNeedsUpdate = false;
		
		if(logDEBUG) Logger.debug(this, "Finished updating shortest unique nickname cache.");
	}

	@Override
	public String getShortestUniqueName(Identity identity) {
		// We must not synchronize anything according to the specification of this function (to prevent deadlocks)
		String nickname = mShortestUniqueNicknameCache.get(identity.getID());
		
		if(nickname == null)
			nickname = identity.getFreetalkAddress();
		
		return nickname;
	}
	
	/**
	 * Caches the trust and score values which we got from WoT, including the absence of a value, so the web interface and the
	 * checks of {@link WoTOwnIdentity#wantsMessagesFrom(Identity)} do not need a blocking FCP call for every message.
	 */
	private static final class WebOfTrustCache {
		public static final long EXPIRATION_DELAY = 5 * 60 * 1000;
		
		/**
		 * Enough for the scores of all identities of a node which knows some thousands, as seen by a few own identities.
		 * An entry needs about 200 bytes.
		 */
		public static final int MAX_SIZE = 16 * 1024;
		
		private static final class TrustKey {
			public final String mTrusterID;
			public final String mTrusteeID;
			
			public TrustKey(final WoTTrust trust) {
				this(trust.getTruster().getID(), trust.getTrustee().getID());
			}
			
			public TrustKey(final WoTIdentity truster, final WoTIdentity trustee) {
				this(truster.getID(), trustee.getID());
			}
			
			private TrustKey(final String trusterID, final String trusteeID) {
				mTrusterID = trusterID;
				mTrusteeID = trusteeID;
			}
			
			@Override
			public boolean equals(final Object o) {
				if(!(o instanceof TrustKey))
					return false;
				final TrustKey other = (TrustKey)o;
				return mTrusterID.equals(other.mTrusterID) && mTrusteeID.equals(other.mTrusteeID);
			}
			
			@Override
			public int hashCode() {
				return mTrusterID.hashCode() * 31 + mTrusteeID.hashCode();
			}
		}
		
		private final ExpiringLRUCache<TrustKey, Byte> mTrustCache = new ExpiringLRUCache<TrustKey, Byte>(MAX_SIZE, EXPIRATION_DELAY);
		private final ExpiringLRUCache<TrustKey, Integer> mScoreCache = new ExpiringLRUCache<TrustKey, Integer>(MAX_SIZE, EXPIRATION_DELAY);
		
		/** @see ExpiringLRUCache#get(Object) */
		public Object getTrust(final String trusterID, final String trusteeID) {
			return mTrustCache.get(new TrustKey(trusterID, trusteeID));
		}
		
		/** @see ExpiringLRUCache#get(Object) */
		public Object getScore(final String trusterID, final String trusteeID) {
			return mScoreCache.get(new TrustKey(trusterID, trusteeID));
		}
		
		public void putTrust(final WoTIdentity truster, final WoTIdentity trustee, final byte value) {
			mTrustCache.put(new TrustKey(truster, trustee), value);
		}
		
		public void putTrust(final String trusterID, final String trusteeID, final byte value) {
			mTrustCache.put(new TrustKey(trusterID, trusteeID), value);
		}

		public void putTrustAbsent(final String trusterID, final String trusteeID) {
			mTrustCache.putAbsent(new TrustKey(trusterID, trusteeID));
		}

		public void putScoreAbsent(final String trusterID, final String trusteeID) {
			mScoreCache.putAbsent(new TrustKey(trusterID, trusteeID));
		}

		public void putTrust(final WoTTrust trust) {
			mTrustCache.put(new TrustKey(trust), trust.getValue());
		}
		
		public void putTrustAbsent(final WoTIdentity truster, final WoTIdentity trustee) {
			mTrustCache.putAbsent(new TrustKey(truster, trustee));
		}
		
		public void putScore(final WoTOwnIdentity truster, final WoTIdentity trustee, final int value) {
			mScoreCache.put(new TrustKey(truster, trustee), value);
		}
		
		public void putScore(final String trusterID, final String trusteeID, final int value) {
			mScoreCache.put(new TrustKey(trusterID, trusteeID), value);
		}
		
		public void putScoreAbsent(final WoTOwnIdentity truster, final WoTIdentity trustee) {
			mScoreCache.putAbsent(new TrustKey(truster, trustee));
		}
		
		public void removeScore(final WoTOwnIdentity truster, final WoTIdentity trustee) {
			mScoreCache.remove(new TrustKey(truster, trustee));
		}

	}

}
