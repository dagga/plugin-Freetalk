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
import java.util.LinkedHashMap;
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
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotInTrustTreeException;
import plugins.Freetalk.exceptions.NotTrustedException;
import plugins.Freetalk.exceptions.WoTBusyException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.tasks.PersistentTaskManager;
import plugins.Freetalk.tasks.WoT.IntroduceIdentityTask;

import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;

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
	 * How long a caller of {@link #await(CompletableFuture, String)} waits for the reply of WoT, in milliseconds: Only the creation of
	 * an own identity waits for WoT, see {@link #createOwnIdentity(SimpleFieldSet, String, boolean, boolean)}. If WoT does not reply,
	 * the caller gets a {@link WoTBusyException}. The request is not cancelled: its reply is matched when it arrives, see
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
	 * {@link #useWebInterfaceTimeoutInThisThread()}: A busy WoT must not block the pages of Freetalk. Only the identity creation wizard
	 * waits for WoT, the other pages use the snapshot and the caches. WoT usually replies within seconds.
	 */
	private static final long WOT_WEB_INTERFACE_TIMEOUT = TimeUnit.SECONDS.toMillis(3);

	/** True in the threads which wait at most {@link #WOT_WEB_INTERFACE_TIMEOUT} for WoT, see {@link #useWebInterfaceTimeoutInThisThread()}. */
	private static final ThreadLocal<Boolean> sWebInterfaceTimeout = new ThreadLocal<Boolean>();

	/**
	 * After how long without reply a request makes WoT busy, in milliseconds, if WoT did not reply to another request meanwhile, see
	 * {@link PendingWoTRequests#isBusy(long)}: No other request is sent then, except the probe of the main loop, until WoT replied. WoT
	 * has been seen computing scores under its global lock for more than 50 minutes, each request sent meanwhile would wait for it in a
	 * thread of fred.
	 * Longer than the replies of a WoT which is slow but alive: While WoT imports its whole graph again, it replies after 3 to 7 s.
	 * With the 3 s used before, each such reply made WoT busy for seconds, and the requests sent meanwhile failed: the next step of a
	 * poll, the trust counts and values fetched for the pages, the trust changes, which were then sent again only minutes later. Each
	 * chain of requests has at most one request waiting in WoT, so waiting longer only blocks a few more threads of fred when WoT is
	 * really busy.
	 */
	private static final long WOT_BUSY_DELAY = TimeUnit.SECONDS.toMillis(15);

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
	 * {@link #garbageCollectIdentities()} deletes the other identities once they were missing for long enough, see
	 * {@link IdentityGarbageCollectionPolicy}, and keeps the other own identities, see {@link #isMissingFromWoT(OwnIdentity)}.
	 * Null if the last import or fetch failed or there was none since Freetalk started: no garbage collection then. A poll which
	 * fails keeps the identities of the previous one.
	 * 
	 * They are kept in memory only: Storing them in each identity would write and commit every identity at each fetch, and the
	 * value would be useless after a restart anyway since garbage collection waits for a new complete fetch.
	 */
	private HashSet<String> mLastIdentityFetchIDs = null;
	private HashSet<String> mLastOwnIdentityFetchIDs = null;

	/**
	 * The own identities of WoT as of its last reply to {@code GetOwnIdentities} of a poll, see {@link #getWoTOwnIdentities()}. Null
	 * until WoT answered since Freetalk started or since it opened a new connection to WoT, see {@link #getConnection()}.
	 */
	private volatile WoTOwnIdentities mWoTOwnIdentities = null;

	/** Decides which identities {@link #garbageCollectIdentities()} deletes. Only used by it, at the end of a poll. */
	private final IdentityGarbageCollectionPolicy mGarbageCollectionPolicy = new IdentityGarbageCollectionPolicy();

	/**
	 * {@link #mConnection} at the last {@link #garbageCollectIdentities()}: If it changed, WoT may have been reloaded, and the
	 * observations of {@link #mGarbageCollectionPolicy} are reset. Only used by the garbage collection. Weak: fred closes a
	 * connection once it is garbage collected.
	 */
	private WeakReference<FCPPluginConnection> mGarbageCollectionConnection = new WeakReference<FCPPluginConnection>(null);

	/**
	 * How many identities {@link #garbageCollectIdentities()} deletes at most in one transaction, while holding the lock of this
	 * identity manager: Freetalk 0.1 committed each identity, so 4,140 identities took 18 minutes, see issue #112. The size of a batch
	 * adapts to {@link #GARBAGE_COLLECTION_BATCH_TIME}, starting at {@link #GARBAGE_COLLECTION_INITIAL_BATCH_SIZE}: Deleting an identity
	 * with its message lists took about 50 ms on a test node.
	 */
	static final int GARBAGE_COLLECTION_BATCH_SIZE = 100;

	/** The size of the first batch of {@link #garbageCollectIdentities()}, see {@link #GARBAGE_COLLECTION_BATCH_SIZE}. */
	static final int GARBAGE_COLLECTION_INITIAL_BATCH_SIZE = 10;

	/** How many identities {@link #garbageCollectIdentities()} marks as missing from WoT, or as listed again, in one transaction. */
	static final int GARBAGE_COLLECTION_MARK_BATCH_SIZE = 1000;

	/**
	 * How long a batch of {@link #garbageCollectIdentities()} should hold the lock of this identity manager, in milliseconds, commit
	 * included: The pages of the web interface wait for it meanwhile. The batches are made smaller or larger to stay near it.
	 */
	static final long GARBAGE_COLLECTION_BATCH_TIME = 500;

	/** How many milliseconds {@link #garbageCollectIdentities()} waits between two batches, without holding a lock. */
	static final long GARBAGE_COLLECTION_PAUSE = 50;

	/**
	 * The WoT property in which each own identity publishes the index of its latest inserted message list, see
	 * {@link #publishMessageListIndices()}. WoT inserts it with the identity, so the other Freetalks know from which index to look for
	 * the message lists of the identity, see {@link WoTNewMessageListFetcher#onMessageListIndices(Map)}: Without it, a new Freetalk
	 * looks for them from index 0 and cannot get past the first lists of an author once they are not available anymore.
	 */
	public static final String MESSAGE_LIST_INDEX_PROPERTY = "Freetalk.MessageListIndex";

	/**
	 * The highest index which each own identity had as {@link #MESSAGE_LIST_INDEX_PROPERTY} in WoT since Freetalk started, see
	 * {@link #getMessageListIndexInWoT(String)}: from the replies to {@code GetOwnIdentities}, see
	 * {@link #parseOwnIdentities(SimpleFieldSet)}, and as set by {@link #publishMessageListIndices()}. It never decreases: a reply may
	 * be older than what Freetalk set. In memory only: WoT keeps it, so it is still known if the database of Freetalk was lost.
	 */
	private final java.util.concurrent.ConcurrentHashMap<String, Long> mMessageListIndicesInWoT =
		new java.util.concurrent.ConcurrentHashMap<String, Long>();

	/**
	 * When publishing the index of each own identity last failed, see {@link #publishMessageListIndices()}: It is not retried for
	 * {@link #PUBLISH_RETRY_DELAY}, so an identity for which WoT refuses it does not block the other ones.
	 */
	private final java.util.concurrent.ConcurrentHashMap<String, Long> mMessageListIndexPublishFailures =
		new java.util.concurrent.ConcurrentHashMap<String, Long>();

	/** See {@link #mMessageListIndexPublishFailures}. */
	static final long PUBLISH_RETRY_DELAY = Freetalk.FAST_DEBUG_MODE ? (2 * 60 * 1000) : (30 * 60 * 1000);
	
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
	 * not know yet, see {@link #setScoreNotFetchedForUnitTest(String, boolean)}. The others have the score 0, unless a test published a
	 * snapshot with {@link #updateFetchedIdentities(WoTScoreSnapshot, int, long, boolean)}: their score is the one of the snapshot then.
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
	 * Set by {@link #terminate()}: The replies of WoT which arrive later are ignored, see
	 * {@link #handlePluginFCPMessage(FCPPluginConnection, FCPPluginMessage)}.
	 */
	private volatile boolean mTerminated = false;
	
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
	 * How long {@link #mIdentitiesKnownToWoT} keeps an identity: WoT never forgets an identity while it runs, only a new database, which
	 * Freetalk notices as a new connection, see {@link #getConnection()}, makes it unknown again.
	 */
	static final long KNOWN_TO_WOT_EXPIRATION_DELAY = 60 * 60 * 1000;
	
	/**
	 * How long {@link #mIdentitiesUnknownToWoT} keeps an identity: WoT may fetch it at any time, then it knows it.
	 */
	static final long UNKNOWN_TO_WOT_EXPIRATION_DELAY = WebOfTrustCache.EXPIRATION_DELAY;
	
	/**
	 * The IDs of the identities which WoT knew when it was asked, see {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}. Cleared
	 * when Freetalk connects to WoT again: WoT may have been reloaded with another database.
	 */
	private final ExpiringLRUCache<String, Boolean> mIdentitiesKnownToWoT
		= new ExpiringLRUCache<String, Boolean>(WebOfTrustCache.MAX_SIZE, KNOWN_TO_WOT_EXPIRATION_DELAY);
	
	/** The IDs of the identities which WoT did not know when it was asked, see {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}. */
	private final ExpiringLRUCache<String, Boolean> mIdentitiesUnknownToWoT
		= new ExpiringLRUCache<String, Boolean>(WebOfTrustCache.MAX_SIZE, UNKNOWN_TO_WOT_EXPIRATION_DELAY);
	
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
	 * The minimal time between two batches of {@link #retryNewlyWantedIdentitiesIfDue(long)}: Each batch costs one pass over the
	 * unwanted messages of each subscription, so the hidden messages of the identities which become wanted are shown at most this
	 * period, plus the time to the next poll, after WoT listed them. Their retries continue meanwhile, see
	 * {@link plugins.Freetalk.SubscribedBoard#retryAllUnwantedMessages(java.util.Date)}.
	 */
	static final long RETRY_NEWLY_WANTED_PERIOD = Freetalk.FAST_DEBUG_MODE ? (3 * 60 * 1000) : (30 * 60 * 1000);
	
	/**
	 * The identities which own identities want messages from and did not at a previous poll, until the next batch of
	 * {@link #retryNewlyWantedIdentitiesIfDue(long)}. The first batch is due a period after Freetalk started.
	 */
	private final NewlyWantedIdentities mNewlyWantedIdentities
		= new NewlyWantedIdentities(RETRY_NEWLY_WANTED_PERIOD, CurrentTimeUTC.getInMillis());
	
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

	/** How long the trust counts of an identity are used before they are fetched again, see {@link #getTrustCounts(Collection)}. */
	private static final long TRUST_COUNTS_FRESH_TIME = 5 * 60 * 1000;

	/** Enough for the authors of the threads which a user reads. An entry needs about 150 bytes. */
	private static final int TRUST_COUNTS_CACHE_SIZE = 4096;

	/** The maximal amount of identities in {@link #mTrustCountsToFetch}. Each needs four FCP calls. */
	private static final int MAX_QUEUED_TRUST_COUNTS_FETCHES = 256;

	/** The last trust counts which WoT sent for each identity, see {@link #getTrustCounts(Collection)}. */
	private final LastKnownValueCache<String, TrustCounts> mTrustCounts =
		new LastKnownValueCache<String, TrustCounts>(TRUST_COUNTS_CACHE_SIZE, TRUST_COUNTS_FRESH_TIME);

	/** The IDs of the identities whose trust counts {@link #mTrustCountsFetcher} must fetch. */
	private final FetchQueue<String> mTrustCountsToFetch = new FetchQueue<String>(MAX_QUEUED_TRUST_COUNTS_FETCHES);

	/**
	 * The introduction puzzles of the last fetch from WoT for each own identity, by ID of the own identity, see
	 * {@link #getIntroductionPuzzles(WoTOwnIdentity, int)}. Also the lock of {@link #mIntroductionPuzzleFetches}.
	 */
	private final HashMap<String, List<IntroductionPuzzle>> mIntroductionPuzzles = new HashMap<String, List<IntroductionPuzzle>>();

	/** The IDs of the own identities whose introduction puzzles are being fetched. */
	private final HashSet<String> mIntroductionPuzzleFetches = new HashSet<String>();

	/** Enough for the puzzles of the pages which the users see at a time. A puzzle needs a few KiB. */
	private static final int INTRODUCTION_PUZZLE_CACHE_SIZE = 256;

	/**
	 * The last fetched introduction puzzles, by ID, see {@link #getIntroductionPuzzle(String)}: A page still shows a puzzle after the
	 * next fetch replaced it in {@link #mIntroductionPuzzles}. Synchronized on {@link #mIntroductionPuzzles}.
	 */
	private final LinkedHashMap<String, IntroductionPuzzle> mIntroductionPuzzleCache =
		new LinkedHashMap<String, IntroductionPuzzle>(16, 0.75f, true) {
			private static final long serialVersionUID = 1L;

			@Override protected boolean removeEldestEntry(Map.Entry<String, IntroductionPuzzle> eldest) {
				return size() > INTRODUCTION_PUZZLE_CACHE_SIZE;
			}
		};

	/**
	 * The IDs of the introduction puzzles which were solved recently, see
	 * {@link #solveIntroductionPuzzle(WoTOwnIdentity, String, String)}: A fetch which WoT answered before it stored the solution
	 * still returns the puzzle, {@link #fetchIntroductionPuzzles(WoTOwnIdentity, int)} drops it. Synchronized on
	 * {@link #mIntroductionPuzzles}.
	 */
	private final LinkedHashMap<String, Boolean> mSolvedIntroductionPuzzles = new LinkedHashMap<String, Boolean>() {
			private static final long serialVersionUID = 1L;

			@Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
				return size() > INTRODUCTION_PUZZLE_CACHE_SIZE;
			}
		};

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
		mRandom = new Random(); // For the fetch IDs and the period of the garbage collection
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
	 * Creates the identity in WoT, with the Freetalk context, then stores it, see {@link #createOwnIdentity(SimpleFieldSet, String,
	 * boolean, boolean)}.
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
		return createOwnIdentity(params, newNickname, autoSubscribeToNewBoards, displayImages);
	}

	/**
	 * Creates the identity in WoT, with the Freetalk context, then stores it, see {@link #createOwnIdentity(SimpleFieldSet, String,
	 * boolean, boolean)}.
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
		return createOwnIdentity(params, newNickname, autoSubscribeToNewBoards, displayImages);
	}
	
	/**
	 * Sends {@code CreateIdentity} to WoT, also if WoT is busy: WoT creates it once it is done with its current work. Stores the
	 * identity when WoT replied, see {@link #storeCreatedOwnIdentity(SimpleFieldSet, String, boolean, boolean)}, also if the caller
	 * stopped waiting meanwhile, with the settings of the user. Waits at most {@link #WOT_WEB_INTERFACE_TIMEOUT} in the web interface:
	 * The user waits for the result, there is nothing else to show meanwhile.
	 *
	 * Not synchronized: Waiting for WoT must not be done while holding the lock of this identity manager.
	 *
	 * @throws WoTBusyException If WoT did not reply in time: It will probably still create the identity, which is stored then.
	 */
	private WoTOwnIdentity createOwnIdentity(final SimpleFieldSet params, final String newNickname,
			final boolean autoSubscribeToNewBoards, final boolean displayImages) throws Exception {
		final PendingWoTRequests.Request request = sendRequest(params, "IdentityCreated", true);
		final CompletableFuture<WoTOwnIdentity> stored = request.getResult().thenApply(result -> {
			try {
				return storeCreatedOwnIdentity(result, newNickname, autoSubscribeToNewBoards, displayImages);
			} catch(RuntimeException e) {
				throw e;
			} catch(Exception e) {
				throw new CompletionException(e);
			}
		});
		stored.whenComplete((identity, failure) -> {
			if(failure != null)
				Logger.error(this, "Creating the own identity " + newNickname + " failed", unwrap(failure));
		});
		return await(stored, request.toString());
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

	/**
	 * @return The own identities which WoT listed in its last reply to the {@code GetOwnIdentities} of a poll, also the ones which
	 *     Freetalk does not import, see {@link WoTOwnIdentities}. Null if WoT has not answered yet since Freetalk started, or since
	 *     Freetalk opened a new connection to WoT, e.g. after WoT was reloaded: Then Freetalk cannot know whether the user has an
	 *     identity, and must not offer to create one, see the log-in page. Does not ask WoT and takes no lock.
	 */
	public WoTOwnIdentities getWoTOwnIdentities() {
		return mWoTOwnIdentities;
	}

	/**
	 * Adds the Freetalk context to the own identity in WoT, for the user who chose to use it with Freetalk on the log-in page, then
	 * polls WoT, which imports it. Sent also if WoT is busy: the user asked for it. Does not wait for WoT and takes no lock of
	 * Freetalk.
	 *
	 * @return Completes when WoT added the context. Fails if WoT failed, for example with {@link NoSuchIdentityException} if it does not
	 *     know the own identity.
	 * @throws WoTDisconnectedException If WoT is not loaded.
	 */
	public CompletableFuture<Void> enableFreetalk(final String ownIdentityID) throws WoTDisconnectedException {
		Logger.normal(this, "Adding the Freetalk context to the own identity " + ownIdentityID + " as the user asked");
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "AddContext");
		params.putOverwrite("Identity", ownIdentityID);
		params.putOverwrite("Context", Freetalk.WOT_CONTEXT);
		return sendRequest(params, "ContextAdded", true).getResult().handle((reply, failure) -> {
			if(failure != null) {
				Logger.error(this, "Adding the Freetalk context to the own identity " + ownIdentityID + " failed", unwrap(failure));
				throw failure instanceof CompletionException ? (CompletionException)failure : new CompletionException(failure);
			}
			pollSoon();
			return null;
		});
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

	@Override public synchronized WoTOwnIdentity getOwnIdentity(String id)
			throws NoSuchIdentityException {
		return queryOwnIdentity(id);
	}

	/**
	 * Like {@link #getOwnIdentity(String)}, but without taking the lock of this identity manager: For the web interface, which needs
	 * the own identity of the session on every page, also while a background task holds that lock for long, for example the
	 * garbage collection of the identities. Still waits for the lock of the database, which a commit holds for the time of one sync to disk.
	 * 
	 * As with {@link #getOwnIdentity(String)} once its lock is released, the identity may be deleted meanwhile: Callers which modify
	 * it or store objects which reference it must get it again while holding the lock.
	 */
	public WoTOwnIdentity getOwnIdentityWithoutLock(String id) throws NoSuchIdentityException {
		return queryOwnIdentity(id);
	}

	@SuppressWarnings("unchecked")
	private WoTOwnIdentity queryOwnIdentity(String id) throws NoSuchIdentityException {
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
	 * Gets the score from the {@link #mSnapshot}, without FCP call: a trustee which WoT did not list for the truster is not in its
	 * trust tree. If the snapshot cannot answer, see {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)}, or if the score is
	 * pending after {@link #setTrust(OwnIdentity, Identity, byte, String)}, gets it from the cache. A value from the snapshot is as old
	 * as the last poll, one from the cache can be up to {@link WebOfTrustCache#EXPIRATION_DELAY} old.
	 *
	 * Never waits for WoT, since the callers may hold locks of Freetalk, for example the ones of a board and of the database while
	 * adding a message: If neither the snapshot nor the cache can answer, fetches the score and trust in the background and throws.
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
			if(mSnapshot == null)
				return 0;
			// A test published a snapshot, see updateFetchedIdentities(): use it like with WoT.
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
	 * Whether the trustee has no score in the view of the truster only because WoT does not know the trustee yet, so the score may come
	 * soon: After its database was restored or emptied, WoT fetches the identities of the trust tree again, over hours, and only knows
	 * the ones which it fetched, and the ones which they trust. An identity which WoT knows but which is not in the trust tree, for
	 * example because the identity which introduced it was distrusted, has no score as well: Its messages are hidden as before.
	 *
	 * WoT never forgets an identity while it runs, so an identity which it does not know is missing from its database. WoT tells it with
	 * the error UnknownIdentityException to {@code GetIdentity}, which WoT build0021 has as well.
	 *
	 * Never waits for WoT, like {@link #getScore(WoTOwnIdentity, WoTIdentity)}: If it was not asked yet whether it knows the trustee,
	 * asks it in the background and throws.
	 *
	 * @return True if {@link #getScore(WoTOwnIdentity, WoTIdentity)} throws {@link NotInTrustTreeException} because WoT did not list
	 *     the trustee for the truster at the last poll, and WoT does not know the trustee. False if it does not throw
	 *     {@link NotInTrustTreeException}, if WoT knows the trustee, or if the snapshot cannot tell: the score is then from a reply of
	 *     WoT to {@code GetIdentity} about the trustee, so WoT knows it.
	 * @throws NotFetchedFromWoTYetException If WoT was not asked yet whether it knows the trustee.
	 */
	public boolean isScoreUnknown(final WoTOwnIdentity truster, final WoTIdentity trustee) throws NotFetchedFromWoTYetException {
		if(!isNotListedBySnapshot(truster, trustee))
			return false;
		final Boolean known = isKnownToWoT(trustee.getID());
		if(known == null) {
			fetchKnownToWoTLater(trustee.getID());
			throw new NotFetchedFromWoTYetException("whether WoT knows " + trustee);
		}
		return !known;
	}

	/** Whether WoT did not list the trustee for the truster at the last poll, see {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)}. */
	private boolean isNotListedBySnapshot(final WoTOwnIdentity truster, final WoTIdentity trustee) {
		if(truster.getID().equals(trustee.getID()))
			return false;
		final WoTScoreSnapshot.Values values = getSnapshotValues(truster, trustee);
		return values != null && !values.isScorePending() && !values.hasScore();
	}

	/** @return Whether WoT knew the identity when it was asked, null if it was not asked recently. */
	private Boolean isKnownToWoT(final String identityID) {
		if(!ExpiringLRUCache.isMiss(mIdentitiesKnownToWoT.get(identityID)))
			return Boolean.TRUE;
		if(!ExpiringLRUCache.isMiss(mIdentitiesUnknownToWoT.get(identityID)))
			return Boolean.FALSE;
		return null;
	}

	/**
	 * Caches whether WoT knows the identity, see {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}.
	 */
	private void cacheKnownToWoT(final String identityID, final boolean known) {
		if(known) {
			mIdentitiesUnknownToWoT.remove(identityID);
			mIdentitiesKnownToWoT.put(identityID, Boolean.TRUE);
		} else {
			mIdentitiesKnownToWoT.remove(identityID);
			mIdentitiesUnknownToWoT.put(identityID, Boolean.FALSE);
		}
	}

	/**
	 * For unit tests, which have no WoT: Tells whether WoT knows the identity, as if WoT was asked, see
	 * {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}.
	 */
	void setKnownToWoTForUnitTest(final String identityID, final boolean known) {
		if(!mIsUnitTest)
			throw new IllegalStateException("Only for unit tests");
		cacheKnownToWoT(identityID, known);
	}

	/**
	 * Gets the trust from the {@link #mSnapshot}, without FCP call: a trustee which WoT did not list for the truster, or listed without
	 * trust value, is not trusted by it. If the snapshot cannot answer, see {@link #getSnapshotValues(WoTOwnIdentity, WoTIdentity)},
	 * gets it from the cache, see {@link #getTrustWithoutFCP(WoTOwnIdentity, WoTIdentity)}. A value from the snapshot is as old as the
	 * last poll or {@link #setTrust(OwnIdentity, Identity, byte, String)}, one from the cache can be up to
	 * {@link WebOfTrustCache#EXPIRATION_DELAY} old, but it is updated by {@link #setTrust(OwnIdentity, Identity, byte, String)} too.
	 *
	 * Never waits for WoT, like {@link #getScore(WoTOwnIdentity, WoTIdentity)}: If neither the snapshot nor the cache knows the trust,
	 * fetches it in the background and throws.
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
	 * @return The trust value, or null if neither the snapshot nor the cache knows it: Then the caller can use
	 *     {@link #getTrust(WoTOwnIdentity, WoTIdentity)}, which fetches it in the background.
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
	 * Fetches the score and trust in the background if {@link #getScore(WoTOwnIdentity, WoTIdentity)} cannot answer them without WoT,
	 * see {@link #fetchValuesLater(WoTOwnIdentity, WoTIdentity)}: {@link WoTOwnIdentity#wantsMessagesFrom(Identity)} uses the score.
	 * If WoT did not list the identity, asks WoT in the background whether it knows the identity, for
	 * {@link WoTOwnIdentity#isWantedStateUnknown(Identity)}, see {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}.
	 * Does not wait for WoT.
	 */
	@Override public void prefetchWantedState(final OwnIdentity ownIdentity, final Identity identity) {
		if(mIsUnitTest)
			return;
		final WoTOwnIdentity truster = (WoTOwnIdentity)ownIdentity;
		final WoTIdentity trustee = (WoTIdentity)identity;
		if(!areValuesKnown(truster.getID(), trustee.getID(), trustee instanceof WoTOwnIdentity))
			fetchValuesLater(truster, trustee);
		else if(isNotListedBySnapshot(truster, trustee) && isKnownToWoT(trustee.getID()) == null)
			fetchKnownToWoTLater(trustee.getID()); // For isScoreUnknown()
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
	 * Asks WoT whether it knows the identity, with one FCP message ({@code GetIdentity} without {@code Truster}), and caches the
	 * answer, see {@link #isScoreUnknown(WoTOwnIdentity, WoTIdentity)}. Does not wait for WoT and takes no lock of Freetalk.
	 *
	 * @return Completes when the answer is cached. Fails if WoT failed otherwise, or with {@link WoTBusyException} if WoT is busy.
	 */
	private CompletableFuture<Void> fetchKnownToWoT(final String identityID) {
		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "GetIdentity");
		sfs.putOverwrite("Identity", identityID);
		return request(sfs, "Identity").handle((reply, failure) -> {
			if(failure == null) {
				cacheKnownToWoT(identityID, true);
				return null;
			}
			if(unwrap(failure) instanceof NoSuchIdentityException) {
				cacheKnownToWoT(identityID, false);
				return null;
			}
			throw failure instanceof CompletionException ? (CompletionException)failure : new CompletionException(failure);
		});
	}

	/**
	 * Queues the identity for {@link #mValueFetcher}, which asks WoT in the background whether it knows it, see
	 * {@link #fetchKnownToWoT(String)}. Takes no lock of Freetalk, so it can be called while holding any lock.
	 */
	private void fetchKnownToWoTLater(final String identityID) {
		if(mTicker == null)
			return;
		if(mValuesToFetch.add(new ValueRequest(null, identityID, false)))
			mTicker.queueTimedJob(mValueFetcher, "Freetalk " + getClass().getSimpleName() + " value fetcher", 0, false, false);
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
		} while(request.isKnownCheck() ? isKnownToWoT(request.mTrusteeID) != null
			: areValuesKnown(request.mTrusterID, request.mTrusteeID, request.mTrusteeIsOwnIdentity));

		final CompletableFuture<?> fetch = request.isKnownCheck() ? fetchKnownToWoT(request.mTrusteeID)
			: fetchValuesFromWoT(request.mTrusterID, request.mTrusteeID);
		fetch.whenComplete((result, failure) -> {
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

	/**
	 * A pair queued in {@link WoTIdentityManager#mValuesToFetch}, or an identity of which WoT is asked whether it knows it, see
	 * {@link #isKnownCheck()}. Equal if the IDs are.
	 */
	private static final class ValueRequest {
		/** Null if WoT is asked whether it knows the trustee, see {@link WoTIdentityManager#fetchKnownToWoT(String)}. */
		final String mTrusterID;
		final String mTrusteeID;
		final boolean mTrusteeIsOwnIdentity;

		ValueRequest(final String trusterID, final String trusteeID, final boolean trusteeIsOwnIdentity) {
			mTrusterID = trusterID;
			mTrusteeID = trusteeID;
			mTrusteeIsOwnIdentity = trusteeIsOwnIdentity;
		}

		boolean isKnownCheck() {
			return mTrusterID == null;
		}

		@Override public boolean equals(final Object o) {
			if(!(o instanceof ValueRequest))
				return false;
			final ValueRequest other = (ValueRequest)o;
			return (isKnownCheck() ? other.isKnownCheck() : mTrusterID.equals(other.mTrusterID)) && mTrusteeID.equals(other.mTrusteeID);
		}

		@Override public int hashCode() {
			return (isKnownCheck() ? 0 : mTrusterID.hashCode() * 31) + mTrusteeID.hashCode();
		}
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
			// After incrementing the count, under the lock: fetchValuesFromWoT() then does not overwrite them with older values.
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
	 * Sends {@code GetTrustersCount} or {@code GetTrusteesCount} to WoT, without waiting for the reply.
	 *
	 * @param selection 1 to count the trust values greater than or equal to zero, 0 for the ones equal to 0, and -1 for the ones less
	 *     than zero.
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

	/** The amounts of trust values which an identity received and gave, see {@link WoTIdentityManager#getTrustCounts(Collection)}. */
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
	 * Gets the trust counts of the given identities, for the web interface: from the cache. Queues the ones which were not fetched in
	 * the last {@link #TRUST_COUNTS_FRESH_TIME} for {@link #mTrustCountsFetcher}, which fetches them in the background, one identity
	 * after the other. So each identity is fetched once at a time however many pages ask for it, at most once per
	 * {@link #TRUST_COUNTS_FRESH_TIME} if WoT answers.
	 *
	 * Does not wait for WoT and takes no lock of Freetalk.
	 *
	 * @return The last known counts by ID of the identity, however old. The identities whose counts were never fetched are missing.
	 */
	public Map<String, TrustCounts> getTrustCounts(Collection<? extends Identity> identities) {
		final HashMap<String, TrustCounts> result = new HashMap<String, TrustCounts>();
		final long now = CurrentTimeUTC.getInMillis();

		for(Identity identity : identities) {
			final String identityID = identity.getID();
			final boolean fresh;
			synchronized(mTrustCounts) {
				fresh = mTrustCounts.getFresh(identityID, now) != null;
				final TrustCounts counts = mTrustCounts.getLastKnown(identityID);
				if(counts != null)
					result.put(identityID, counts);
			}
			if(!fresh && mTicker != null && mTrustCountsToFetch.add(identityID))
				mTicker.queueTimedJob(mTrustCountsFetcher, "Freetalk " + getClass().getSimpleName() + " trust counts fetcher", 0, false, false);
		}

		return result;
	}

	/**
	 * Fetches the trust counts queued by {@link #getTrustCounts(Collection)}, one identity after the other: each when WoT replied to the
	 * previous one, without waiting for WoT. Skips the ones which were fetched meanwhile. Holds no lock of Freetalk. If WoT fails, drops
	 * the queue: the next pages queue them again.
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
				}
				fetchQueuedTrustCounts();
			} else if(cause instanceof NoSuchIdentityException) {
				// Deleted in WoT, the garbage collection deletes it soon
				fetchQueuedTrustCounts();
			} else {
				Logger.normal(this, "Fetching trust counts from WoT failed, dropping the " + mTrustCountsToFetch.size()
					+ " queued ones, the next pages queue them again", cause);
				mTrustCountsToFetch.clear();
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
	 * Gets introduction puzzles which the given own identity might solve, for the web interface: the ones of the last fetch from WoT,
	 * with their data, see {@link #getIntroductionPuzzle(String)}. Fetches new ones in the background, see
	 * {@link #fetchIntroductionPuzzles(WoTOwnIdentity, int)}, so the next call gets them. Does not wait for WoT and takes no lock of
	 * Freetalk.
	 * 
	 * @param ownIdentity The identity which wants to solve the puzzles.
	 * @param amount The amount of puzzles to request.
	 * @return The puzzles. The amount might be less than the requested amount and even zero if WoT has not downloaded puzzles yet, or
	 *     if they were never fetched: The page must be reloaded then.
	 */
	public List<IntroductionPuzzle> getIntroductionPuzzles(WoTOwnIdentity ownIdentity, int amount) {
		final ArrayList<IntroductionPuzzle> puzzles = new ArrayList<IntroductionPuzzle>(amount);
		synchronized(mIntroductionPuzzles) {
			final List<IntroductionPuzzle> fetched = mIntroductionPuzzles.get(ownIdentity.getID());
			if(fetched != null)
				puzzles.addAll(fetched.subList(0, Math.min(amount, fetched.size())));
		}
		fetchIntroductionPuzzles(ownIdentity, amount);
		return puzzles;
	}

	/**
	 * Fetches the IDs of introduction puzzles from WoT, then their data, one puzzle after the other, each when WoT replied to the
	 * previous request, and replaces the puzzles of the own identity in {@link #mIntroductionPuzzles} with them. Does not wait for
	 * WoT. Does nothing if a fetch for the own identity is in progress.
	 */
	private void fetchIntroductionPuzzles(final WoTOwnIdentity ownIdentity, final int amount) {
		final String ownIdentityID = ownIdentity.getID();
		synchronized(mIntroductionPuzzles) {
			if(!mIntroductionPuzzleFetches.add(ownIdentityID))
				return;
		}
		
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "GetIntroductionPuzzles");
		params.putOverwrite("Identity", ownIdentityID);
		params.putOverwrite("Type", "Captcha"); // TODO: Don't hardcode the String
		params.put("Amount", amount);
		
		request(params, "IntroductionPuzzles").thenCompose(result -> {
			final ArrayList<IntroductionPuzzle> puzzles = new ArrayList<IntroductionPuzzle>(amount);
			CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
			for(int idx = 0; ; idx++) {
				final String id = result.get("Puzzle" + idx);
				if(id == null || id.equals("")) /* TODO: Figure out whether the second condition is necessary */
					break;
				chain = chain.thenCompose(v -> fetchIntroductionPuzzle(id)).thenAccept(puzzle -> {
					if(puzzle != null)
						puzzles.add(puzzle);
				});
			}
			return chain.thenApply(v -> puzzles);
		}).whenComplete((puzzles, failure) -> {
			synchronized(mIntroductionPuzzles) {
				mIntroductionPuzzleFetches.remove(ownIdentityID);
				if(puzzles != null) {
					puzzles.removeIf(puzzle -> mSolvedIntroductionPuzzles.containsKey(puzzle.ID));
					mIntroductionPuzzles.put(ownIdentityID, puzzles);
					for(IntroductionPuzzle puzzle : puzzles)
						mIntroductionPuzzleCache.put(puzzle.ID, puzzle);
				}
			}
			if(failure != null)
				Logger.normal(this, "Getting introduction puzzles for " + ownIdentity + " from WoT failed", unwrap(failure));
		});
	}
	
	/**
	 * Fetches the data of an introduction puzzle from WoT, without waiting for WoT.
	 *
	 * @return Completes with the puzzle, or with null if WoT did not send valid data.
	 */
	private CompletableFuture<IntroductionPuzzle> fetchIntroductionPuzzle(final String id) {
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "GetIntroductionPuzzle");
		params.putOverwrite("Puzzle", id);
		
		return request(params, "IntroductionPuzzle").thenApply(result -> {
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
		});
	}
	
	/**
	 * Gets an introduction puzzle which {@link #getIntroductionPuzzles(WoTOwnIdentity, int)} returned, with its data, without
	 * asking WoT.
	 *
	 * @return The puzzle, or null if it is not known anymore, see {@link #mIntroductionPuzzleCache}.
	 */
	public IntroductionPuzzle getIntroductionPuzzle(String id) {
		synchronized(mIntroductionPuzzles) {
			return mIntroductionPuzzleCache.get(id);
		}
	}

	/**
	 * Sends the solution of an introduction puzzle to WoT, without waiting for WoT. Failures are logged: WoT does not tell whether the
	 * solution is right anyway, the identity which published the puzzle checks it.
	 *
	 * @throws WoTBusyException If WoT is busy: The solution is not sent.
	 * @throws WoTDisconnectedException If WoT is not loaded.
	 */
	public void solveIntroductionPuzzle(WoTOwnIdentity ownIdentity, String puzzleID, String solution) throws WoTBusyException,
			WoTDisconnectedException {
		SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "SolveIntroductionPuzzle");
		params.putOverwrite("Identity", ownIdentity.getID());
		params.putOverwrite("Puzzle", puzzleID);
		params.putOverwrite("Solution", solution);
		
		final PendingWoTRequests.Request request = sendRequest(params, "PuzzleSolved", false);
		request.getResult().whenComplete((result, failure) -> {
			if(failure != null)
				Logger.error(this, "Solving the introduction puzzle " + puzzleID + " failed", unwrap(failure));
		});

		synchronized(mIntroductionPuzzles) {
			mSolvedIntroductionPuzzles.put(puzzleID, Boolean.TRUE);
			final List<IntroductionPuzzle> puzzles = mIntroductionPuzzles.get(ownIdentity.getID());
			if(puzzles != null) {
				for(Iterator<IntroductionPuzzle> i = puzzles.iterator(); i.hasNext(); ) {
					if(i.next().ID.equals(puzzleID))
						i.remove();
				}
			}
		}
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
	 * Imports in batches, see {@link #importBatch(WoTScoreSnapshot, ArrayList, int, long, HashSet, int[])}: one transaction per batch instead
	 * of one per identity. Each commit syncs the database file to the disk, which takes from 10 ms to more than 0.5 s, and holds the lock
	 * of the database meanwhile, which every page of the web interface needs many times. So importing 4,000 identities one by one took 6.5
	 * minutes on a test node, and its pages took 4 to 12 s meanwhile. Takes and frees the locks of this identity manager, of the task manager and of
	 * the database for each batch, so other threads get them between the batches.
	 * Package-private for the unit tests.
	 */
	void importIdentities(final WoTScoreSnapshot snapshot) {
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
		final int[] newCount = { 0 };
		int batchCount = 0;
		boolean complete = false;
		try {
			for(int next = 0; next < lookedUpIDs.size(); ) {
				if(mTerminated)
					return; // Not complete: no garbage collection with the IDs imported so far
				if(batchCount > 0)
					pauseBetweenImportBatches();
				next = importBatch(snapshot, lookedUpIDs, next, fetchID, receivedIDs, newCount);
				++batchCount;
			}
			complete = true;
		} finally {
			synchronized(this) {
				// Disable garbage collection until the next complete import if this one failed
				mLastIdentityFetchIDs = complete ? receivedIDs : null;
				mIdentityFetchInProgress = false;
			}
		}
		
		if(newCount[0] > 0 || logMINOR) {
			Logger.normal(this, "Imported identities from the snapshot in " + (CurrentTimeUTC.getInMillis() - startTime) + " ms: "
				+ receivedIDs.size() + " received, " + lookedUpIDs.size() + " looked up, " + newCount[0] + " new, " + batchCount
				+ " transactions");
		}
	}

	/** The maximal number of identities which {@link #importBatch(WoTScoreSnapshot, ArrayList, int, long, HashSet, int[])} imports in one transaction. */
	static final int IMPORT_BATCH_SIZE = 200;

	/**
	 * How long {@link #importBatch(WoTScoreSnapshot, ArrayList, int, long, HashSet, int[])} looks up and stores identities before it commits:
	 * It holds the locks of this identity manager, of the task manager and of the database for about this time plus one commit.
	 */
	private static final long IMPORT_BATCH_TIME = 200;

	/**
	 * The pause between two batches of {@link #importIdentities(WoTScoreSnapshot)}, in ms: Java's locks are not fair, without a pause
	 * the import would often take them again before the threads which wait for them, for example the ones of the web interface.
	 */
	private static final long IMPORT_BATCH_PAUSE = 20;

	private static void pauseBetweenImportBatches() {
		try {
			Thread.sleep(IMPORT_BATCH_PAUSE);
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * Imports the identities of {@code ids}, from {@code start}, which are not in the database, in one transaction: at most
	 * {@link #IMPORT_BATCH_SIZE} of them, and stops after {@link #IMPORT_BATCH_TIME}. If the transaction fails, imports the identities
	 * of the batch one by one, so only the ones which fail are not imported.
	 * 
	 * Called only by {@link #importIdentities(WoTScoreSnapshot)}, which {@link #mIdentityFetchInProgress} keeps from running twice at
	 * a time. Takes the locks of this identity manager, of the task manager and of the database, like
	 * {@link #storeReceivedIdentity(boolean, String, String, String, String, long)}: the caller must not hold them.
	 * 
	 * @param receivedIDs The IDs which the import received from WoT: The ones whose import failed are removed, so the next poll tries
	 *     again.
	 * @param newCount Its first element is incremented by the number of identities which were imported.
	 * @return The index of the first identity which was not handled, {@code ids.size()} if all were.
	 */
	private int importBatch(final WoTScoreSnapshot snapshot, final ArrayList<String> ids, final int start, final long fetchID,
			final HashSet<String> receivedIDs, final int[] newCount) {
		final ArrayList<String> typeChangedIDs = new ArrayList<String>();
		final ArrayList<String> invalidIDs = new ArrayList<String>();
		int batchNewCount = 0;
		int end = start;
		boolean committed = false;
		
		synchronized(this) {
		synchronized(mFreetalk.getTaskManager()) {
		synchronized(Persistent.transactionLock(db)) {
			final long deadline = CurrentTimeUTC.getInMillis() + IMPORT_BATCH_TIME;
			try {
				while(end < ids.size() && end - start < IMPORT_BATCH_SIZE && (end == start || CurrentTimeUTC.getInMillis() < deadline)) {
					final String identityID = ids.get(end++);
					final WoTScoreSnapshot.IdentityData data = snapshot.getIdentityData(identityID);
					final WoTIdentity stored = findIdentity(identityID);
					if(stored != null) {
						// Normal case: Nothing to store, the set of received IDs keeps the identity from being garbage collected.
						if(stored instanceof WoTOwnIdentity)
							typeChangedIDs.add(identityID); // Replaced below, as before, by storeReceivedIdentity()
						continue;
					}
					final WoTIdentity identity;
					try {
						identity = new WoTIdentity(identityID, new FreenetURI(data.requestURI), data.nickname);
					} catch(Exception e) { // Invalid URI or nickname: Nothing was stored, the transaction goes on
						Logger.error(this, "Importing a new identity failed: " + data.requestURI, e);
						invalidIDs.add(identityID);
						continue;
					}
					// Not normal: onNewIdentityAdded() logs it, and fred's logger drops lines when thousands are logged at once.
					if(logMINOR) Logger.minor(this, "Importing identity from WoT: " + data.requestURI);
					identity.initializeTransient(mFreetalk);
					identity.setLastReceivedFromWoT(fetchID);
					identity.storeWithoutCommit();
					onNewIdentityAdded(identity);
					++batchNewCount;
				}
				Persistent.checkedCommit(db, this);
				committed = true;
			} catch(RuntimeException e) {
				Persistent.checkedRollback(db, this, e);
			}
		}
		}
		}
		
		receivedIDs.removeAll(invalidIDs);
		if(!committed) {
			// Find the identities which fail: import them one by one, each in its own transaction.
			Logger.warning(this, "Importing a batch of " + (end - start) + " identities failed, importing them one by one");
			batchNewCount = 0;
			for(int i = start; i < end; ++i) {
				final String identityID = ids.get(i);
				if(invalidIDs.contains(identityID))
					continue;
				final WoTScoreSnapshot.IdentityData data = snapshot.getIdentityData(identityID);
				switch(storeReceivedIdentity(false, identityID, data.requestURI, null, data.nickname, fetchID)) {
					case NEW:
						++batchNewCount;
						break;
					case FAILED:
						receivedIDs.remove(identityID); // So the next poll tries again
						break;
					case EXISTING:
						break;
				}
			}
		} else {
			for(String identityID : typeChangedIDs) {
				final WoTScoreSnapshot.IdentityData data = snapshot.getIdentityData(identityID);
				if(storeReceivedIdentity(false, identityID, data.requestURI, null, data.nickname, fetchID)
						== ReceivedIdentityResult.FAILED)
					receivedIDs.remove(identityID);
			}
		}
		newCount[0] += batchNewCount;
		return end;
	}

	/**
	 * Gets the identity with the given ID from the database, null if there is none. The caller must hold the lock of this identity
	 * manager.
	 */
	@SuppressWarnings("unchecked")
	private WoTIdentity findIdentity(final String identityID) {
		final Query q = db.query();
		q.constrain(WoTIdentity.class);
		q.descend("mID").constrain(identityID);
		final ObjectSet<WoTIdentity> result = q.execute();
		if(result.size() == 0)
			return null;
		final WoTIdentity identity = result.next();
		identity.initializeTransient(mFreetalk);
		return identity;
	}
	
	/**
	 * Fetches the own identities with positive score from WoT and stores them in the database, see
	 * {@link #parseOwnIdentities(SimpleFieldSet)}. Does not wait for WoT: The reply is parsed on {@link #mPollExecutor} when it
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
			.thenAcceptAsync(params -> {
				try {
					parseOwnIdentities(params);
				} finally {
					// After the import, so the log-in page does not show the imported ones as not imported meanwhile
					mWoTOwnIdentities = WoTOwnIdentities.parse(params);
				}
			}, mPollExecutor)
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
	 * Does not add the Freetalk context to the identity in WoT, since that would wait for WoT while holding these locks: It has it
	 * already, see {@link #parseOwnIdentities(SimpleFieldSet)}, {@link #enableFreetalk(String)} and {@link #createOwnIdentity(String,
	 * boolean, boolean, boolean, boolean)}.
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
				// Deleted in WoT, or WoT is empty or being restored: Freetalk keeps it, see isMissingFromWoT(), and does not garbage
				// collect identities meanwhile. Not polling it is right: WoT does not list the identities which only it wants
				// anymore. The snapshot cannot answer for it meanwhile.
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
	 * see {@link #finishPoll(Poll, WoTScoreSnapshot, Throwable)}. Then collects which identities each own identity wants messages from
	 * and did not at the previous poll, or since Freetalk started, for the next batch of {@link #retryNewlyWantedIdentitiesIfDue(long)},
	 * which shows their hidden messages.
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
	boolean updateFetchedIdentities(final WoTScoreSnapshot snapshot, final int trustChangeCount, final long pollStart, // Package-private for the unit tests
			final boolean importIdentities) {
		final boolean trustChanged;
		final WoTScoreSnapshot previous;
		synchronized(mSnapshotLock) {
			trustChanged = mTrustChangeCount.get() != trustChangeCount;
			previous = mSnapshot;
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
		
		mNewlyWantedIdentities.add(snapshot.getNewlyWantedIdentityIDs(previous));
		retryNewlyWantedIdentitiesIfDue(CurrentTimeUTC.getInMillis());
		
		final WoTNewMessageListFetcher fetcher = mFreetalk != null ? mFreetalk.getNewMessageListFetcher() : null;
		if(fetcher != null)
			fetcher.onMessageListIndices(snapshot.getMessageListIndices(wanted));
		return false;
	}

	/**
	 * Gets the index of the latest message list which the own identity published, as WoT knows it: WoT still has it if the database of
	 * Freetalk was lost or replaced by an old one. Does not ask WoT and takes no lock, so it can be called while holding any lock.
	 *
	 * @return The index, or -1 if the own identity did not publish a valid one. Null if it is not known: WoT did not list the own
	 *     identity since Freetalk started, or it is still restoring it from the network and does not know its properties yet.
	 */
	public Long getMessageListIndexInWoT(final String ownIdentityID) {
		return mMessageListIndicesInWoT.get(ownIdentityID);
	}

	/**
	 * Gets the index which {@link #publishMessageListIndices()} should publish for the own identity: the one of its latest inserted
	 * message list, if it is higher than the one which WoT has. A lower one is never published, it would mislead all readers: The
	 * database was lost then.
	 * Must be called without holding a lock: It takes the one of the message manager.
	 *
	 * @return The index, or -1 if there is nothing to publish, or if the index which WoT has is not known yet.
	 */
	long getMessageListIndexToPublish(final WoTOwnIdentity ownIdentity) { // Package-private for the unit tests
		final Long indexInWoT = getMessageListIndexInWoT(ownIdentity.getID());
		if(indexInWoT == null)
			return -1;
		final long index = mFreetalk.getMessageManager().getLatestInsertedOwnMessageListIndex(ownIdentity);
		return index > indexInWoT ? index : -1;
	}

	/**
	 * Publishes in WoT, as {@link #MESSAGE_LIST_INDEX_PROPERTY} of each own identity, the index of its latest inserted message list, if
	 * it is higher than the one which WoT has, see {@link #getMessageListIndexToPublish(WoTOwnIdentity)}. Called at the end of each
	 * poll: WoT is not busy then, see {@link #request(SimpleFieldSet, String)}. Sends one request per poll at most, the next poll
	 * publishes the other ones.
	 * Must be called without holding a lock: It takes the one of the message manager.
	 */
	void publishMessageListIndices() {
		if(mFreetalk == null || mFreetalk.getMessageManager() == null)
			return; // Unit tests
		final ArrayList<WoTOwnIdentity> ownIdentities = new ArrayList<WoTOwnIdentity>();
		synchronized(this) {
			for(WoTOwnIdentity ownIdentity : ownIdentityIterator())
				ownIdentities.add(ownIdentity);
		}
		final long now = CurrentTimeUTC.getInMillis();
		for(final WoTOwnIdentity ownIdentity : ownIdentities) {
			final String ownIdentityID = ownIdentity.getID();
			final Long failedAt = mMessageListIndexPublishFailures.get(ownIdentityID);
			if(failedAt != null && now - failedAt < PUBLISH_RETRY_DELAY)
				continue;
			final long index = getMessageListIndexToPublish(ownIdentity);
			if(index < 0)
				continue;
			
			final SimpleFieldSet params = new SimpleFieldSet(true);
			params.putOverwrite("Message", "SetProperty");
			params.putOverwrite("Identity", ownIdentityID);
			params.putOverwrite("Property", MESSAGE_LIST_INDEX_PROPERTY);
			params.putOverwrite("Value", Long.toString(index));
			request(params, "PropertyAdded").whenComplete((reply, failure) -> {
				if(failure != null) {
					Logger.warning(this, "Publishing the message list index " + index + " of " + ownIdentityID + " failed, will retry in "
						+ (PUBLISH_RETRY_DELAY / (60 * 1000)) + " minutes", unwrap(failure));
					mMessageListIndexPublishFailures.put(ownIdentityID, CurrentTimeUTC.getInMillis());
				} else {
					Logger.normal(this, "Published the message list index " + index + " of " + ownIdentityID);
					mMessageListIndicesInWoT.merge(ownIdentityID, index, Math::max);
					mMessageListIndexPublishFailures.remove(ownIdentityID);
				}
			});
			return; // WoT is busy with it now
		}
	}
	
	/**
	 * If {@link #RETRY_NEWLY_WANTED_PERIOD} elapsed since the previous batch, and there are some, tells the message manager in one batch
	 * which identities each own identity wants messages from and did not at a previous poll since the previous batch, or since Freetalk
	 * started, see {@link MessageManager#onIdentitiesWanted(Map)}: Their hidden messages are shown then, not at their next retry, which
	 * is up to a day later. Called at the end of each poll, see {@link #updateFetchedIdentities(WoTScoreSnapshot, int, long, boolean)}.
	 * Must be called without holding a lock: The message manager takes its own ones.
	 * 
	 * @param now The current time: The unit tests pass other times.
	 */
	void retryNewlyWantedIdentitiesIfDue(final long now) { // Package-private for the unit tests
		final HashMap<String, HashSet<String>> newlyWanted = mNewlyWantedIdentities.takeIfDue(now);
		if(newlyWanted == null)
			return;
		int count = 0;
		for(HashSet<String> identityIDs : newlyWanted.values())
			count += identityIDs.size();
		Logger.normal(this, "Retrying the hidden messages of " + count + " identities which own identities want now");
		mFreetalk.getMessageManager().onIdentitiesWanted(newlyWanted);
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
				
				if(!ownIdentity && id instanceof WoTOwnIdentity) {
					// WoT lists an own identity of Freetalk as a normal identity: It was deleted in WoT, or WoT is being restored, and
					// another own identity trusts it. Own identities are never deleted automatically, their data cannot be fetched
					// again, see IdentityGarbageCollectionPolicy: Keep it.
					if(logMINOR) Logger.minor(this, "WoT lists the own identity " + id + " as a normal identity, keeping it");
				} else if(ownIdentity != (id instanceof WoTOwnIdentity)) {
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

	/**
	 * Imports the own identities received from WoT which have the Freetalk context and are not in the database.
	 *
	 * Does not add the Freetalk context to the other own identities: WoT publishes the contexts, so all identities of the user receiving
	 * it at the same time would tell others that they belong to the same user. The user chooses the ones to use with Freetalk: the
	 * log-in page offers the others, see {@link #enableFreetalk(String)}, and the ones created through Freetalk have the context.
	 *
	 * Also remembers the message list index which each own identity published, see {@link #getMessageListIndexInWoT(String)}.
	 *
	 * Must be called without holding any lock of Freetalk. Not private for unit tests.
	 */
	void parseOwnIdentities(SimpleFieldSet params) {
		Logger.normal(this, "Parsing received own identities...");
	
		int idx;
		int ignoredCount = 0;
		int newCount = 0;
		
		long fetchID = mRandom != null ? mRandom.nextLong() : 0; // Null in unit tests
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
			
			// Before the import, so the subscription to the message lists of a new own identity knows it
			mMessageListIndicesInWoT.merge(identityID, WoTScoreSnapshot.parseMessageListIndex(params, idx), Math::max);
			
			// Not used with Freetalk, unless it was imported before, e.g. when Freetalk still added the context to all own identities
			if(!WoTOwnIdentities.hasFreetalkContext(params, idx) && !isStoredAsOwnIdentity(identityID))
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

	/**
	 * The garbage collection of identities: Deletes the identities, not own identities, which WoT does not list anymore, once
	 * {@link IdentityGarbageCollectionPolicy} allows it, with their messages and message lists. Own identities are never garbage
	 * collected, the user can delete them, see {@link #deleteOwnIdentity(String)}. Does nothing if the last poll cannot be used, see
	 * {@link IdentityGarbageCollectionPolicy#whyNotUsable(Collection, Set, int, Set)}.
	 *
	 * Stores in each identity since when it is missing from WoT, see {@link WoTIdentity#getMissingFromWoTSince()}.
	 *
	 * Called at the end of a poll, so it does not run while identities are imported. Works in batches of at most
	 * {@link #GARBAGE_COLLECTION_BATCH_SIZE} identities and about {@link #GARBAGE_COLLECTION_BATCH_TIME} ms, each in one transaction,
	 * and frees the lock of this identity manager between
	 * the batches, so the web interface and the other threads can use the identity manager meanwhile. Stops when Freetalk is
	 * terminated: The next garbage collection does the rest.
	 */
	void garbageCollectIdentities() { // Package-private for the unit tests
		garbageCollectIdentities(CurrentTimeUTC.getInMillis());
	}

	/** @param now The current time: The unit tests pass other times. */
	void garbageCollectIdentities(final long now) {
		final FCPPluginConnection connection;
		synchronized(mConnectionLock) {
			connection = mConnection;
		}
		if(connection != mGarbageCollectionConnection.get()) {
			// WoT may have been reloaded, or replaced by another one: Only observations made since count.
			mGarbageCollectionPolicy.reset();
			mGarbageCollectionConnection = new WeakReference<FCPPluginConnection>(connection);
		}

		final long startTime = System.currentTimeMillis();
		final HashMap<String, Long> missing = new HashMap<String, Long>(); // Value: since when, as stored in the identity
		final ArrayList<String> newlyMissing = new ArrayList<String>();
		final ArrayList<String> listedAgain = new ArrayList<String>();
		final ArrayList<String> obsolete = new ArrayList<String>();
		synchronized(this) {
			// We must abort garbage collection if an identity fetch is in progress since a new identity is imported before the
			// fetch completes and mLast(Own)IdentityFetchIDs, which would not contain it yet, is replaced.
			if(mIdentityFetchInProgress || mOwnIdentityFetchInProgress)
				return;

			final ArrayList<String> ownIdentityIDs = new ArrayList<String>();
			for(WoTOwnIdentity ownIdentity : ownIdentityIterator())
				ownIdentityIDs.add(ownIdentity.getID());

			final Query q = db.query();
			q.constrain(WoTIdentity.class);
			q.constrain(WoTOwnIdentity.class).not();
			final ObjectSet<WoTIdentity> identities = q.execute();

			final HashSet<String> received = mLastIdentityFetchIDs;
			final String whyNotUsable = IdentityGarbageCollectionPolicy.whyNotUsable(ownIdentityIDs, mLastOwnIdentityFetchIDs,
				identities.size(), received);
			if(whyNotUsable != null) {
				Logger.normal(this, "Not garbage collecting identities: " + whyNotUsable);
				return;
			}

			for(WoTIdentity identity : identities) {
				identity.initializeTransient(mFreetalk);
				final String id = identity.getID();
				final long missingSince = identity.getMissingFromWoTSince();
				if(received.contains(id)) {
					if(missingSince != 0)
						listedAgain.add(id);
				} else {
					missing.put(id, missingSince != 0 ? missingSince : now);
					if(missingSince == 0)
						newlyMissing.add(id);
				}
			}

			mGarbageCollectionPolicy.onCheck(missing.keySet(), now);
			for(Map.Entry<String, Long> entry : missing.entrySet()) {
				if(mGarbageCollectionPolicy.mayDelete(entry.getKey(), entry.getValue(), now))
					obsolete.add(entry.getKey());
			}
		}

		final int marked = setMissingFromWoTSince(newlyMissing, now);
		final int unmarked = setMissingFromWoTSince(listedAgain, 0);
		final int deleted = deleteIdentities(obsolete);

		synchronized(this) {
			if(mShortestUniqueNicknameCacheNeedsUpdate)
				updateShortestUniqueNicknameCache();
		}

		if(marked > 0 || unmarked > 0 || deleted > 0 || logMINOR) {
			Logger.normal(this, "Garbage collection of identities in " + (System.currentTimeMillis() - startTime) + " ms: "
				+ missing.size() + " not listed by WoT, of which " + marked + " newly; " + unmarked + " listed again; " + deleted
				+ " of " + obsolete.size() + " deleted");
		}
	}

	/**
	 * Stores since when the given identities are missing from WoT, 0 if they are listed again, see
	 * {@link WoTIdentity#getMissingFromWoTSince()}. In batches, see {@link #garbageCollectIdentities()}.
	 *
	 * @return How many identities were stored.
	 */
	private int setMissingFromWoTSince(final List<String> ids, final long missingSince) {
		int stored = 0;
		for(int start = 0; start < ids.size(); ) {
			if(mTerminated)
				break;
			synchronized(this) {
			synchronized(Persistent.transactionLock(db)) {
				final long batchStart = System.currentTimeMillis();
				int end = start;
				int batchStored = 0;
				try {
					for(; end < ids.size() && end - start < GARBAGE_COLLECTION_MARK_BATCH_SIZE
							&& System.currentTimeMillis() - batchStart < GARBAGE_COLLECTION_BATCH_TIME; ++end) {
						final WoTIdentity identity;
						try {
							identity = getIdentity(ids.get(end));
						} catch(NoSuchIdentityException e) {
							continue; // Deleted meanwhile
						}
						if(identity instanceof WoTOwnIdentity)
							continue; // Replaced by an own identity meanwhile
						identity.setMissingFromWoTSinceWithoutCommit(missingSince);
						++batchStored;
					}
					Persistent.checkedCommit(db, this);
				} catch(RuntimeException e) {
					Persistent.checkedRollback(db, this, e);
					return stored;
				}
				stored += batchStored;
				start = end;
			}
			}
			if(!pauseGarbageCollection())
				break;
		}
		return stored;
	}

	/**
	 * Deletes the given identities, with their messages and message lists, in batches, see {@link #garbageCollectIdentities()}. Checks
	 * again before deleting each one that it is still not listed by WoT, and is not an own identity.
	 *
	 * Calls {@link MessageManager#deleteMessagesOfIdentity(Identity)} and
	 * {@link MessageManager#deleteObjectsOfIdentityWithoutCommit(Identity)} itself, instead of {@link #doIdentityDeletedCallbacks(Identity)}
	 * through {@link #beforeIdentityDeletion(Identity)}: {@link MessageManager#beforeIdentityDeletion(Identity)} commits each identity.
	 * The message manager is the only {@link IdentityManager.IdentityDeletedCallback}.
	 *
	 * @return How many identities were deleted.
	 */
	private int deleteIdentities(final List<String> ids) {
		final MessageManager messageManager = mFreetalk.getMessageManager();
		assert(mIdentityDeletedCallbacks.isEmpty()
			|| (mIdentityDeletedCallbacks.size() == 1 && mIdentityDeletedCallbacks.get(0) == messageManager));

		int deleted = 0;
		int batchSize = GARBAGE_COLLECTION_INITIAL_BATCH_SIZE;
		for(int start = 0; start < ids.size(); ) {
			if(mTerminated) {
				Logger.normal(this, "Freetalk is terminated, stopping the garbage collection of identities");
				break;
			}
			synchronized(this) {
				final HashSet<String> received = mLastIdentityFetchIDs;
				if(mIdentityFetchInProgress || mOwnIdentityFetchInProgress || received == null)
					break; // The next garbage collection does the rest
				
				synchronized(messageManager) {
					final long batchStart = System.currentTimeMillis();
					final ArrayList<WoTIdentity> batch = new ArrayList<WoTIdentity>();
					int end = start;
					for(; end < ids.size() && batch.size() < batchSize
							&& System.currentTimeMillis() - batchStart < GARBAGE_COLLECTION_BATCH_TIME; ++end) {
						final WoTIdentity identity;
						try {
							identity = getIdentity(ids.get(end));
						} catch(NoSuchIdentityException e) {
							continue; // Deleted meanwhile
						}
						if(identity instanceof WoTOwnIdentity || received.contains(identity.getID())
								|| identity.getMissingFromWoTSince() == 0)
							continue; // Changed meanwhile
						// Usually nothing to delete: few identities post. Commits each message, see its JavaDoc.
						messageManager.deleteMessagesOfIdentity(identity);
						batch.add(identity);
					}
					start = end;

					final ArrayList<String> stopped = new ArrayList<String>();
					synchronized(Persistent.transactionLock(db)) {
						try {
							for(WoTIdentity identity : batch) {
								if(mFetchedIdentityIDs.contains(identity.getID())) {
									onShouldFetchStateChanged(identity, true, false);
									stopped.add(identity.getID());
								}
								messageManager.deleteObjectsOfIdentityWithoutCommit(identity);
								identity.deleteWithoutCommit();
								if(logMINOR) Logger.minor(this, "Garbage collecting identity " + identity);
							}
							Persistent.checkedCommit(db, this);
						} catch(RuntimeException e) {
							Persistent.checkedRollback(db, this, e);
							break;
						}
					}
					mFetchedIdentityIDs.removeAll(stopped);
					if(!batch.isEmpty())
						mShortestUniqueNicknameCacheNeedsUpdate = true;
					deleted += batch.size();
					final long batchTime = System.currentTimeMillis() - batchStart;
					if(logMINOR)
						Logger.minor(this, "Garbage collected " + batch.size() + " identities in " + batchTime + " ms");
					// Most of the time is spent deleting the message lists of each identity, not in the commit
					if(batchTime > GARBAGE_COLLECTION_BATCH_TIME)
						batchSize = Math.max(1, batchSize / 2);
					else if(batchTime < GARBAGE_COLLECTION_BATCH_TIME / 2 && batch.size() == batchSize)
						batchSize = Math.min(GARBAGE_COLLECTION_BATCH_SIZE, batchSize * 2);
				}
			}
			if(!pauseGarbageCollection())
				break;
		}
		return deleted;
	}

	/**
	 * Pauses between two batches of the garbage collection without holding a lock, so the threads which wait for the lock of this
	 * identity manager get it: The lock is not fair. @return False if the thread was interrupted.
	 */
	private boolean pauseGarbageCollection() {
		try {
			Thread.sleep(GARBAGE_COLLECTION_PAUSE);
			return true;
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/**
	 * Whether WoT did not list the own identity at the last complete fetch of the own identities: WoT is empty, being restored, or the
	 * own identity was deleted in WoT. Freetalk keeps the own identity, see {@link IdentityGarbageCollectionPolicy}: The user should
	 * restore it in WoT, or delete it in Freetalk, see {@link #deleteOwnIdentity(String)}.
	 *
	 * @return False if WoT lists it, or if it is not known yet, e.g. before the first poll of WoT.
	 */
	public synchronized boolean isMissingFromWoT(final OwnIdentity ownIdentity) {
		return mLastOwnIdentityFetchIDs != null && !mLastOwnIdentityFetchIDs.contains(ownIdentity.getID());
	}

	/**
	 * Deletes an own identity which WoT does not list anymore, see {@link #isMissingFromWoT(OwnIdentity)}, with all its data in Freetalk:
	 * its subscriptions, messages, ratings and tasks. For the user: Own identities are never deleted automatically.
	 *
	 * @throws IllegalStateException If WoT lists the own identity, or if it is not known whether it does: The next poll would import
	 *     it again.
	 */
	public synchronized void deleteOwnIdentity(final String ownIdentityID) throws NoSuchIdentityException {
		final WoTOwnIdentity ownIdentity = getOwnIdentity(ownIdentityID);
		if(mOwnIdentityFetchInProgress || !isMissingFromWoT(ownIdentity))
			throw new IllegalStateException("The Web of Trust lists the own identity " + ownIdentity + ", it cannot be deleted");

		Logger.normal(this, "Deleting the own identity on request of the user: " + ownIdentity);
		deleteIdentity(ownIdentity, mFreetalk.getMessageManager(), mFreetalk.getTaskManager());
		if(mShortestUniqueNicknameCacheNeedsUpdate)
			updateShortestUniqueNicknameCache();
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
					// WoT may have been reloaded, maybe with another database: wait for its own identities
					mWoTOwnIdentities = null;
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
		if(reconnected) {
			// WoT may have been reloaded with another database, which may not know the same identities
			mIdentitiesKnownToWoT.clear();
			mIdentitiesUnknownToWoT.clear();
			mFreetalk.handleWotConnected();
		}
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
			if(mTerminated) {
				// The connection outlives Freetalk, and WoT may reply to a request long after it was sent, for example while the node
				// shuts down. Using the reply would access the closed database, and load classes from the closed JAR of Freetalk.
				Logger.normal(this, "Ignoring a reply from WoT which arrived after Freetalk was terminated: " + message);
				return null;
			}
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
				if(!pollAgain)
					publishMessageListIndices();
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
		mTerminated = true;
		if(mTicker != null) // Null in unit tests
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
		final WoTIdentity[] identities = result.toList().toArray(new WoTIdentity[result.size()]);
		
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
