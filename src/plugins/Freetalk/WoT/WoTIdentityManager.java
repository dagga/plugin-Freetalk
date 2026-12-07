/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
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
import freenet.support.api.Bucket;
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
	 * How long to wait for the reply of WoT to a FCP message, in nanoseconds.
	 * This is the maximum which {@link FCPPluginConnection#sendSynchronous(FCPPluginMessage, long)}
	 * allows. The old PluginTalkerBlocking waited 10 minutes, which blocked the callers for that long
	 * when WoT was unloaded while they were waiting. WoT usually replies within seconds, also to the
	 * largest message (GetIdentitiesByScore). If it does not reply, the caller gets a
	 * {@link WoTDisconnectedException}, like before, and the identity fetches are retried later. */
	private static final long WOT_FCP_TIMEOUT = TimeUnit.MINUTES.toNanos(1);
	
	/**
	 * How long to wait for the reply of WoT to a Ping, in nanoseconds.
	 * WoT replies to Ping without accessing its database or taking its locks, so this only has to
	 * cover the delay until the node runs the thread which handles the message. If it expires, we only
	 * open a new connection, which is cheap. */
	private static final long WOT_PING_TIMEOUT = TimeUnit.SECONDS.toNanos(10);

	/**
	 * How long the web interface waits for the reply of WoT to a FCP message, in nanoseconds, see
	 * {@link #useWebInterfaceTimeoutInThisThread()}: A busy WoT must not block the pages of Freetalk. WoT usually replies within
	 * milliseconds to the messages which the pages send. If it does not reply in time, it is busy: The other requests are not sent
	 * until it replies, see {@link #mUnansweredRequests}, so the next pages do not wait at all.
	 */
	private static final long WOT_WEB_INTERFACE_TIMEOUT = TimeUnit.SECONDS.toNanos(3);

	/** True in the threads which wait at most {@link #WOT_WEB_INTERFACE_TIMEOUT} for WoT, see {@link #useWebInterfaceTimeoutInThisThread()}. */
	private static final ThreadLocal<Boolean> sWebInterfaceTimeout = new ThreadLocal<Boolean>();

	/**
	 * How long to wait for the late reply of WoT to a request which timed out, in milliseconds, see {@link #mUnansweredRequests}. WoT
	 * has been seen computing scores under its global lock for more than 50 minutes. The Ping of each poll checks meanwhile that the
	 * connection is alive, so this only covers a reply which was lost.
	 */
	private static final long UNANSWERED_REQUEST_MAX_WAIT = 2 * 60 * 60 * 1000;
	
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
	
	/** Makes sure that only one run of the main loop {@link #run()}, and thus one poll of WoT, happens at a time. */
	private final PollGuard mPollGuard = new PollGuard();
	
	/**
	 * When the main loop {@link #run()} next garbage collects identities, see {@link #THREAD_PERIOD}. Only accessed by the main loop,
	 * which {@link #mPollGuard} keeps from running twice at a time.
	 */
	private long mNextGarbageCollectionTime = 0;
	
	/** If true, this identity manager is being use in a unit test - it will return 0 for any score / trust value then */
	private final boolean mIsUnitTest;


	private final TrivialTicker mTicker;
	private final Random mRandom;

	/** Protects {@link #mConnection} and {@link #mConnectedWoT}. */
	private final Object mConnectionLock = new Object();
	
	/**
	 * The connection to WoT, null if there is none. Use {@link #getConnection()} to obtain it.
	 * fred considers the connection as closed once it is garbage collected, so we must keep it here
	 * instead of opening one for each message. */
	private FCPPluginConnection mConnection = null;

	/**
	 * The requests to which WoT did not reply in time. While one of them has no reply, no other request is sent to WoT, see
	 * {@link #sendFCPMessageBlocking(SimpleFieldSet, Bucket, String)}. Cleared when {@link #mConnection} is dropped or replaced: The
	 * replies would never arrive then.
	 */
	private final UnansweredWoTRequests mUnansweredRequests = new UnansweredWoTRequests(UNANSWERED_REQUEST_MAX_WAIT);
	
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

	/** Fetches the values queued in {@link #mValuesToFetch}, see {@link #fetchQueuedValues()}. */
	private final PrioRunnable mValueFetcher = new PrioRunnable() {
		@Override public void run() {
			fetchQueuedValues();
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
	

	public WoTIdentityManager(Freetalk myFreetalk, Executor myExecutor) {
		super(myFreetalk);
		mIsUnitTest = false;
		
		mTicker = new TrivialTicker(myExecutor);
		mRandom = mFreetalk.getPluginRespirator().getNode().fastWeakRandom;
	}
	
	/**
	 * For being used in JUnit tests to run without a node.
	 */
	public WoTIdentityManager(Freetalk myFreetalk) {
		super(myFreetalk);
		mIsUnitTest = true;
		mTicker = null;
		mRandom = null;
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
	 * Sends a blocking FCP message to the WoT plugin, checks whether the reply is really the expected reply message and throws an exception
	 * if not. Also checks whether the reply is an error message and throws an exception if it is. Therefore, the purpose of this function
	 * is that the callee can assume that no errors occurred if no exception is thrown.
	 * 
	 * @param params The params of the FCP message.
	 * @param expectedReplyMessage The excepted content of the "Message" field of the SimpleFieldSet of the reply message.
	 * @return The unmodified reply message of WoT.
	 * Does not send the message if WoT has not replied to a previous one yet, see {@link #mUnansweredRequests}: WoT does not cancel a
	 * request which timed out, the new one would only wait behind it.
	 *
	 * @throws WoTBusyException If WoT did not reply in time, or has not replied to a previous message yet.
	 * @throws WoTDisconnectedException If the connection to WoT was lost.
	 * @throws Exception If the WoT plugin replied with an error message or not with the expected message.
	 */
	private FCPPluginMessage sendFCPMessageBlocking(SimpleFieldSet params, Bucket data, String expectedReplyMessage) throws Exception {
		final FCPPluginConnection connection = getConnection();
		final long timeout = Boolean.TRUE.equals(sWebInterfaceTimeout.get()) ? WOT_WEB_INTERFACE_TIMEOUT : WOT_FCP_TIMEOUT;

		if(mUnansweredRequests.isWaiting(CurrentTimeUTC.getInMillis())) {
			if(logMINOR) Logger.minor(this, "Not sending " + params.get("Message") + ": WoT has not replied to a previous request yet.");
			throw new WoTBusyException();
		}

		final FCPPluginMessage message = FCPPluginMessage.construct(params, data);
		FCPPluginMessage result;
		try {
			result = connection.sendSynchronous(message, timeout);
		} catch (IOException e) {
			if(isCurrentConnection(connection)) {
				// fred also throws if the reply did not arrive in time. WoT is still loaded: it is busy. Keep the connection, the
				// reply will arrive in handlePluginFCPMessage(). connectToWoT() checks with a Ping that the connection is alive.
				mUnansweredRequests.add(message.identifier, params.get("Message"), CurrentTimeUTC.getInMillis());
				Logger.warning(this, "WoT did not reply to " + params.get("Message") + " in time, sending no other request until it"
					+ " replies", e);
				throw new WoTBusyException();
			}
			Logger.warning(this, "FCP message " + params.get("Message") + " to WoT failed", e);
			// WoT was unloaded or reloaded: The connection is dead.
			disconnect(connection);
			throw new WoTDisconnectedException();
		}
		
		// fred sends a reply without params if the message handler of WoT threw.
		if(result.params == null)
			throw new Exception("FCP message " + params.get("Message") + " failed: " + result.errorMessage);
		
		if(result.params.get("Message").equals("Error")) {
			final String description = result.params.get("Description");
			
			if(description.indexOf("UnknownIdentityException") >= 0)
				throw new NoSuchIdentityException(description);
			
			throw new Exception("FCP message " + result.params.get("OriginalMessage") + " failed: " + description);
		}
		
		if(result.params.get("Message").equals(expectedReplyMessage) == false)
			throw new Exception("FCP message " + params.get("Message") + " received unexpected reply: " + result.params.get("Message"));
		
		return result;
	}

	/**
	 * Creates the identity in WoT, with the Freetalk context, then stores it.
	 * 
	 * Not synchronized: The FCP call must not be done while holding the lock of this identity manager, see
	 * {@link #storeCreatedOwnIdentity(FCPPluginMessage, String, boolean, boolean)}.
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
		FCPPluginMessage result = sendFCPMessageBlocking(params, null, "IdentityCreated");
		
		return storeCreatedOwnIdentity(result, newNickname, autoSubscribeToNewBoards, displayImages);
	}

	/**
	 * Creates the identity in WoT, with the Freetalk context, then stores it.
	 * 
	 * Not synchronized: The FCP call must not be done while holding the lock of this identity manager, see
	 * {@link #storeCreatedOwnIdentity(FCPPluginMessage, String, boolean, boolean)}.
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
		FCPPluginMessage result = sendFCPMessageBlocking(params, null, "IdentityCreated");
		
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
	private WoTOwnIdentity storeCreatedOwnIdentity(FCPPluginMessage result, String newNickname, boolean autoSubscribeToNewBoards,
			boolean displayImages) throws Exception {
		
		/* We take the URIs which were returned by the WoT plugin instead of the requested ones because this allows the identity to work
		 * even if the WoT plugin ignores our requested URIs: If we just stored the URIs we requested, we would store an identity with
		 * wrong URIs which would result in the identity not being useable. */
		WoTOwnIdentity identity = new WoTOwnIdentity(result.params.get("ID"),
				new FreenetURI(result.params.get("RequestURI")),
				new FreenetURI(result.params.get("InsertURI")),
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

		return sendFCPMessageBlocking(sfs, null, "Identity").params.get(property);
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

		if(mIsUnitTest)
			return 0;
		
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
			fetchValuesFromWoT(truster.getID(), trustee.getID());
	}

	/** Calls {@link #fetchValuesIfUnknown(WoTOwnIdentity, WoTIdentity)}: {@link WoTOwnIdentity#wantsMessagesFrom(Identity)} uses the
	 * score. */
	@Override public void prefetchWantedState(final OwnIdentity ownIdentity, final Identity identity) throws Exception {
		fetchValuesIfUnknown((WoTOwnIdentity)ownIdentity, (WoTIdentity)identity);
	}

	/**
	 * Gets the score and trust of the trustee in the view of the truster from WoT, with one blocking FCP call ({@code GetIdentity}), and
	 * caches them. Does not cache them if a trust was set meanwhile: they might be from before it.
	 *
	 * Must be called without holding any lock of Freetalk: It waits for WoT.
	 *
	 * @return The trust in the reply, null if the truster does not trust the trustee.
	 */
	private Byte fetchValuesFromWoT(final String trusterID, final String trusteeID) throws Exception {
		final int trustChangeCount = mTrustChangeCount.get();

		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "GetIdentity");
		sfs.putOverwrite("Truster", trusterID);
		sfs.putOverwrite("Identity", trusteeID);
		final SimpleFieldSet reply = sendFCPMessageBlocking(sfs, null, "Identity").params;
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
	 * Fetches the values queued by {@link #fetchValuesLater(WoTOwnIdentity, WoTIdentity)}, one after the other, skipping the ones which
	 * are known meanwhile, for example because the main loop polled WoT. Holds no lock of Freetalk. If WoT fails, drops the queue: the
	 * next reads queue their values again.
	 */
	private void fetchQueuedValues() {
		int fetched = 0;
		for(ValueRequest request; (request = mValuesToFetch.take()) != null; ) {
			if(areValuesKnown(request.mTrusterID, request.mTrusteeID, request.mTrusteeIsOwnIdentity))
				continue;
			try {
				fetchValuesFromWoT(request.mTrusterID, request.mTrusteeID);
				++fetched;
			} catch(NoSuchIdentityException e) {
				// One of them was deleted in WoT, the garbage collection deletes it soon
			} catch(Exception e) {
				Logger.normal(this, "Fetching a score and trust from WoT failed, dropping the " + mValuesToFetch.size()
					+ " queued ones, the next reads queue them again", e);
				mValuesToFetch.clear();
				return;
			}
		}
		if(fetched > 0 && logMINOR) Logger.minor(this, "Fetched " + fetched + " scores and trusts from WoT in the background");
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

		final Byte value = fetchValuesFromWoT(truster.getID(), trustee.getID());
		if(value == null)
			throw new NotTrustedException(truster, trustee);
		return value;
	}

	/**
	 * Not synchronized, the involved identities might be deleted during the query or some other WoT client might modify the trust value
	 * during the query - which is not really a problem, you should not be modifying trust values of your own identity with multiple clients simultaneously.
	 */
	public void setTrust(OwnIdentity truster, Identity trustee, byte trust, String comment) throws Exception {
		WoTOwnIdentity wotTruster = (WoTOwnIdentity)truster;
		WoTIdentity wotTrustee = (WoTIdentity)trustee;
		
		SimpleFieldSet request = new SimpleFieldSet(true);
		request.putOverwrite("Message", "SetTrust");
		request.putOverwrite("Truster", wotTruster.getID());
		request.putOverwrite("Trustee", wotTrustee.getID());
		request.putOverwrite("Value", Integer.toString(trust));
		request.putOverwrite("Comment", comment);

		sendFCPMessageBlocking(request, null, "TrustSet");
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
			SimpleFieldSet answer = sendFCPMessageBlocking(request, null, "Identities").params;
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
			SimpleFieldSet answer = sendFCPMessageBlocking(request, null, "TrustersCount").params;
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
		
		try {
			SimpleFieldSet answer = sendFCPMessageBlocking(request, null, expectedReply).params;
			return Integer.parseInt(answer.get("Value"));
		}
		catch(PluginNotFoundException e) {
			throw new WoTDisconnectedException();
		}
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
		if(mUnansweredRequests.isWaiting(start))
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
	 * Fetches the trust counts queued by {@link #getTrustCounts(Collection, long)}, one identity after the other, skipping the ones which
	 * were fetched meanwhile, and wakes up the waiting readers. Holds no lock of Freetalk. If WoT fails, drops the queue and tells the
	 * readers to stop waiting.
	 */
	private void fetchQueuedTrustCounts() {
		for(String identityID; (identityID = mTrustCountsToFetch.take()) != null; ) {
			synchronized(mTrustCounts) {
				if(mTrustCounts.getFresh(identityID, CurrentTimeUTC.getInMillis()) != null)
					continue;
			}

			try {
				final TrustCounts counts = new TrustCounts(
					getTrustCountFromWoT("GetTrustersCount", "TrustersCount", identityID, 1),
					getTrustCountFromWoT("GetTrustersCount", "TrustersCount", identityID, -1),
					getTrustCountFromWoT("GetTrusteesCount", "TrusteesCount", identityID, 1),
					getTrustCountFromWoT("GetTrusteesCount", "TrusteesCount", identityID, -1));

				synchronized(mTrustCounts) {
					mTrustCounts.put(identityID, counts, CurrentTimeUTC.getInMillis());
					mTrustCounts.notifyAll();
				}
			} catch(NoSuchIdentityException e) {
				// Deleted in WoT, the garbage collection deletes it soon
			} catch(Exception e) {
				Logger.normal(this, "Fetching trust counts from WoT failed, dropping the " + mTrustCountsToFetch.size()
					+ " queued ones, the next pages queue them again", e);
				mTrustCountsToFetch.clear();
				synchronized(mTrustCounts) {
					++mTrustCountFetchFailureCount;
					mTrustCounts.notifyAll();
				}
				return;
		}
		}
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
			SimpleFieldSet result = sendFCPMessageBlocking(params, null, "IntroductionPuzzles").params;
			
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
			SimpleFieldSet result = sendFCPMessageBlocking(params, null, "IntroductionPuzzle").params;
			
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
		
		sendFCPMessageBlocking(params, null, "PuzzleSolved");
	}
	

	/**
	 * Adds the Freetalk context to the own identity in WoT, see {@link #parseOwnIdentities(SimpleFieldSet)}.
	 *
	 * Must be called without holding any lock of Freetalk: It waits for WoT.
	 */
	private void addFreetalkContext(String ownIdentityID) throws Exception {
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "AddContext");
		params.putOverwrite("Identity", ownIdentityID);
		params.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		sendFCPMessageBlocking(params, null, "ContextAdded");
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
	 * Fetches the own identities with positive score from WoT and stores them in the database.
	 * @throws Exception 
	 */
	private void fetchOwnIdentities() throws Exception {
		// parseOwnIdentities() acquires and frees the WoTIdentityManager-lock for each identity to allow other threads to access the identity manager while the
		// parsing is in progress. Therefore, we do not take the lock for the whole execution of this function.
		synchronized(this) {
			if(mOwnIdentityFetchInProgress)
				return;

			long now = CurrentTimeUTC.getInMillis();
			if((now - mLastOwnIdentityFetchTime) < MINIMAL_OWN_IDENTITY_FETCH_DELAY)
				return;
			
			mOwnIdentityFetchInProgress = true;
		}
		
		try {
			Logger.normal(this, "Requesting own identities from WoT ...");
			SimpleFieldSet p2 = new SimpleFieldSet(true);
			p2.putOverwrite("Message","GetOwnIdentities");
			parseOwnIdentities(sendFCPMessageBlocking(p2, null, "OwnIdentities").params);
		} catch(Exception e) {
			synchronized(this) {
				// Disable garbage collection for the next iteration since importing failed
				mLastOwnIdentityFetchIDs = null;
			}
			throw e;
		} finally {
			synchronized(this) {
				mOwnIdentityFetchInProgress = false;
				mLastOwnIdentityFetchTime = CurrentTimeUTC.getInMillis();
			}
		}
		
		// We usually call garbageCollectIdentities() after calling this function, it updates the cache already...
		// if(mShortestUniqueNicknameCacheNeedsUpdate)
		//	updateShortestUniqueNicknameCache();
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
	 * Polls the own identities which are in the database: The caller should fetch them from WoT before.
	 */
	private WoTScoreSnapshot pollSnapshot() throws Exception {
		final ArrayList<String> ownIdentityIDs = new ArrayList<String>();
		synchronized(this) {
			for(WoTOwnIdentity ownIdentity : ownIdentityIterator())
				ownIdentityIDs.add(ownIdentity.getID());
		}
		
		final WoTScoreSnapshot result = new WoTScoreSnapshot();
		for(String ownIdentityID : ownIdentityIDs) {
			final SimpleFieldSet[] replies = new SimpleFieldSet[2];
			try {
				for(int i = 0; i < 2; i++) {
					final SimpleFieldSet request = new SimpleFieldSet(true);
					request.putOverwrite("Message", "GetIdentitiesByScore");
					request.putOverwrite("Truster", ownIdentityID);
					request.putOverwrite("Selection", i == 0 ? "+" : "-");
					request.putOverwrite("Context", Freetalk.WOT_CONTEXT);
					request.putOverwrite("WantTrustValues", "true");
					replies[i] = sendFCPMessageBlocking(request, null, "Identities").params;
				}
			} catch(NoSuchIdentityException e) {
				// Deleted in WoT, the garbage collection of own identities deletes it soon. Not polling it is right: WoT does not
				// list the identities which only it wants anymore. The snapshot cannot answer for it meanwhile.
				Logger.normal(this, "Own identity not in WoT anymore, not polling it: " + ownIdentityID);
				continue;
			}
			for(SimpleFieldSet reply : replies)
				result.addReply(ownIdentityID, reply);
		}
		return result;
	}
	
	/**
	 * Polls the {@link WoTScoreSnapshot}, then starts fetching the message lists of the identities from which an own identity wants
	 * messages, and stops fetching the other ones, see {@link #mFetchedIdentityIDs}. Called by the main loop {@link #run()} every
	 * {@link #POLL_PERIOD}, and at once after {@link #setTrust(OwnIdentity, Identity, byte, String)}.
	 * 
	 * Before, Freetalk subscribed to the message list USK of every known identity, also the ones which never post and the ones
	 * which no own identity wants messages from.
	 * 
	 * @param importIdentities Whether to import the identities of the snapshot, see {@link #importIdentities(WoTScoreSnapshot)}. They are
	 *     imported before the wanted ones are fetched, also if a trust was changed during the poll.
	 * @return True if a trust was changed during the poll: The snapshot was not kept, and the caller must poll again at once.
	 */
	private boolean updateFetchedIdentities(boolean importIdentities) {
		final WoTScoreSnapshot snapshot;
		final int trustChangeCount = mTrustChangeCount.get();
		final long pollStart = CurrentTimeUTC.getInMillis();
		try {
			snapshot = pollSnapshot();
		} catch(Exception e) {
			Logger.warning(this, "Getting the scores and trusts of the own identities failed, will retry.", e);
			return false;
		}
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
	 * Imports the own identities received from WoT which are not in the database. Adds the Freetalk context to the ones which will be
	 * imported before, see {@link #addFreetalkContext(String)}.
	 *
	 * Must be called without holding any lock of Freetalk: It may wait for WoT.
	 */
	private void parseOwnIdentities(SimpleFieldSet params) {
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
			
			if(!isStoredAsOwnIdentity(identityID) && !hasFreetalkContext(params, idx)) {
				// It will be imported: Add the context before, without holding a lock, since importing it holds the locks of this
				// identity manager, the task manager and the database. If it fails, the identity is not imported, the next fetch retries.
				try {
					addFreetalkContext(identityID);
				} catch(Exception e) {
					Logger.error(this, "Adding the Freetalk context to the own identity " + identityID + " failed, not importing it", e);
					continue;
				}
			}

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
		synchronized(mConnectionLock) {
			try {
				final ServerSideFCPMessageHandler wot
					= pr.getNode().getPluginManager().getPluginFCPServer(Freetalk.WOT_PLUGIN_NAME);
				
				if(mConnection == null || mConnectedWoT.get() != wot) {
					mUnansweredRequests.clear(); // Their replies would arrive on the old connection, if ever
					mConnection = pr.connectToOtherPlugin(Freetalk.WOT_PLUGIN_NAME, this);
					mConnectedWoT = new WeakReference<ServerSideFCPMessageHandler>(wot);
					reconnected = true;
				}
			} catch(PluginNotFoundException e) {
				mConnection = null;
				mConnectedWoT = null;
				mUnansweredRequests.clear();
			}
			connection = mConnection;
		}
		
		// Not inside the lock: Freetalk has its own one.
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
	 * replaced already.
	 */
	private void disconnect(FCPPluginConnection connection) {
		synchronized(mConnectionLock) {
			if(mConnection == connection) {
				mConnection = null;
				mConnectedWoT = null;
				mUnansweredRequests.clear();
			}
		}
	}

	/** @return True if the connection is {@link #mConnection} and WoT was not unloaded or reloaded since it was opened. */
	private boolean isCurrentConnection(FCPPluginConnection connection) {
		synchronized(mConnectionLock) {
			if(mConnection != connection || mConnectedWoT == null)
				return false;
			try {
				return mConnectedWoT.get() == mFreetalk.getPluginRespirator().getNode().getPluginManager()
					.getPluginFCPServer(Freetalk.WOT_PLUGIN_NAME);
			} catch(PluginNotFoundException e) {
				return false;
			}
		}
	}
	
	/**
	 * Handles the FCP messages from WoT which are not a reply returned by
	 * {@link FCPPluginConnection#sendSynchronous(FCPPluginMessage, long)}. WoT only sends messages on
	 * its own for subscriptions, which we do not use. So we can only get replies which arrived after
	 * the timeout, see {@link #mUnansweredRequests}. When WoT replied to all of them, polls at once and
	 * sends the pending trust changes.
	 */
	@Override public FCPPluginMessage handlePluginFCPMessage(FCPPluginConnection connection,
			FCPPluginMessage message) {
		
		final String request = message.isReplyMessage() ? mUnansweredRequests.remove(message.identifier) : null;
		if(request != null) {
			final long now = CurrentTimeUTC.getInMillis();
			final boolean stillWaiting = mUnansweredRequests.isWaiting(now);
			Logger.warning(this, "WoT replied late to " + request + (stillWaiting ? ", still waiting for "
				+ mUnansweredRequests.size() + " replies" : ", sending requests again"));
			if(!stillWaiting) {
				pollSoon();
				mFreetalk.getMessageManager().sendTrustChangesSoon();
			}
			return null;
		}
		
		Logger.warning(this, "Unexpected FCP message from WoT, maybe a reply which arrived too late: "
			+ message);
		
		// Replying to a reply is not allowed.
		return message.isReplyMessage() ? null : FCPPluginMessage.constructErrorReply(message,
			"NotSupported", "Freetalk does not handle FCP messages from WoT");
	}
	
	/**
	 * Not synchronized: It sends a Ping to WoT, which must not be done while holding the lock of this identity manager.
	 * {@link #getConnection()} has its own lock.
	 */
	private boolean connectToWoT() {
		final FCPPluginConnection connection;
		try {
			connection = getConnection(); /* Reconnects if WoT was unloaded or reloaded */
		} catch(WoTDisconnectedException e) {
			return false;
		}
		
		SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "Ping");
		try {
			/* Verify that the connection is still alive */
			connection.sendSynchronous(FCPPluginMessage.construct(sfs, null), WOT_PING_TIMEOUT);
			return true;
		} catch(IOException e) {
			Logger.warning(this, "Ping to WoT failed, reconnecting", e);
			disconnect(connection);
			/* Do not return, try to reconnect in next try{} block */
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
		
		try {
			getConnection();
			return true;
		} catch(WoTDisconnectedException e) {
			return false;
		}
	}

	/**
	 * The main loop: Every {@link #POLL_PERIOD}, polls WoT, i.e. fetches the own identities and then the {@link WoTScoreSnapshot}, see
	 * {@link #updateFetchedIdentities(boolean)}, and imports the identities from it. Every {@link #THREAD_PERIOD} on average, also
	 * garbage collects the identities.
	 * 
	 * Never runs twice at a time, see {@link #mPollGuard}: {@link #setTrust(OwnIdentity, Identity, byte, String)} may run it while it
	 * is running already.
	 */
	@Override public void run() { 
		if(logDEBUG) Logger.debug(this, "Main loop running...");
		
		if(!mPollGuard.tryStart()) {
			if(logDEBUG) Logger.debug(this, "Main loop is running already, it will poll again when it is finished.");
			return;
		}
		
		boolean pollAgain = false;
		try {
			mConnectedToWoT = connectToWoT();
		
			final long oldestTimeout = mUnansweredRequests.getOldestTimeoutTime();
			if(mConnectedToWoT && mUnansweredRequests.isWaiting(CurrentTimeUTC.getInMillis())) {
				// The poll would fail at once: handlePluginFCPMessage() polls again when WoT replied.
				if(logMINOR) Logger.minor(this, "Not polling: WoT has not replied to " + mUnansweredRequests.size()
					+ " requests, the oldest one timed out " + (CurrentTimeUTC.getInMillis() - oldestTimeout) / 1000 + " s ago.");
			} else if(mConnectedToWoT) {
				boolean ownIdentitiesFetched = false;
				try {
					// Fetch the own identities first to prevent own-identities from being imported as normal identity, and to poll
					// the snapshot for all of them.
					fetchOwnIdentities();
					ownIdentitiesFetched = true;
				} catch (Exception e) {
					Logger.error(this, "Fetching own identities failed.", e);
				}
				// Without the own identities, the snapshot may miss identities which only a new own identity wants: do not import
				// nor garbage collect then.
				pollAgain = updateFetchedIdentities(ownIdentitiesFetched);
				
				final long now = CurrentTimeUTC.getInMillis();
				if(ownIdentitiesFetched && now >= mNextGarbageCollectionTime) {
					mNextGarbageCollectionTime = now + THREAD_PERIOD/2 + mRandom.nextInt(THREAD_PERIOD);
					garbageCollectIdentities();
				}
			}
		} finally {
			pollAgain |= mPollGuard.finish();
			final long sleepTime = !mConnectedToWoT ? WOT_RECONNECT_DELAY : (pollAgain ? 0 : POLL_PERIOD);
			if(logDEBUG) Logger.debug(this, "Sleeping for " + (sleepTime / 1000) + " seconds.");
			mTicker.queueTimedJob(this, "Freetalk " + this.getClass().getSimpleName(), sleepTime, false, true);
		}
		
		if(logDEBUG) Logger.debug(this, "Main loop finished.");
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
