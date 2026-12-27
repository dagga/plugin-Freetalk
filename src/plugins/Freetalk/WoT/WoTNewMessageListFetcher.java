/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.IdentityManager;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList.MessageReference;
import plugins.Freetalk.MessageListFetcher;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.Persistent.IndexedClass;
import plugins.Freetalk.exceptions.NoSuchIdentityException;

import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;

import freenet.client.FetchContext;
import freenet.client.FetchException;
import freenet.client.FetchResult;
import freenet.client.HighLevelSimpleClient;
import freenet.client.async.ClientContext;
import freenet.client.async.ClientGetCallback;
import freenet.client.async.ClientGetState;
import freenet.client.async.ClientGetter;
import freenet.client.async.USKFetcherCallback;
import freenet.client.async.USKManager;
import freenet.client.async.USKRetriever;
import freenet.client.async.USKRetrieverCallback;
import freenet.keys.FreenetURI;
import freenet.keys.USK;
import freenet.node.PrioRunnable;
import freenet.node.RequestClient;
import freenet.node.RequestStarter;
import freenet.support.CurrentTimeUTC;
import freenet.support.Logger;
import freenet.support.TrivialTicker;
import freenet.support.api.Bucket;
import freenet.support.codeshortification.IfNull;
import freenet.support.io.Closer;
import freenet.support.io.NativeThread;
import freenet.support.io.ResumeFailedException;

/**
 * Finds the new {@link WoTMessageList}s of the own identities, and of the identities from which an own identity wants messages, see
 * {@link WoTIdentityManager#updateFetchedIdentities()}.
 * 
 * The own identities, and the wanted identities which posted recently, have a permanent subscription to their message list USK. The
 * other wanted identities, most of which never post, are checked by a single USK lookup once per {@link #CHECK_PERIOD}, at most
 * {@link #MAX_RUNNING_CHECKS} at a time, see {@link MessageListSubscriptionSchedule} for the rules and the expected delays.
 * 
 * TODO: This class was copy-pasted from plugins.WoT.IdentityFetcher and adapted & improved. The changes should be backported.
 *  
 * @author xor (xor@freenetproject.org)
 */
public final class WoTNewMessageListFetcher implements MessageListFetcher, USKRetrieverCallback, PrioRunnable, IdentityManager.ShouldFetchStateChangedCallback {

	private static final long PROCESS_COMMANDS_DELAY = 60 * 1000;
	
	/**
	 * A wanted identity whose newest message is at most this old has a permanent subscription. An author who posted in the last
	 * 30 days is likely to post again soon, and there are few of them.
	 * The dates come from the message lists, which only hold the day of each message, see {@link WoTMessageListXML}: A message
	 * counts as posted at 00:00 UTC of its day, so its author stays subscribed for 29 to 30 days after it.
	 */
	private static final long ACTIVE_PERIOD = Freetalk.FAST_DEBUG_MODE ? (10 * 60 * 1000) : (30L * 24 * 60 * 60 * 1000);
	
	/**
	 * Each wanted identity which did not post recently is checked once per this period: A new message list of such an identity is
	 * found at most this late, if the node completes the checks in time. With about 4,000 such identities on a real node, that is
	 * about 6 checks per minute.
	 */
	private static final long CHECK_PERIOD = Freetalk.FAST_DEBUG_MODE ? (3 * 60 * 1000) : (12 * 60 * 60 * 1000);
	
	/** A check which runs longer than this is cancelled. It is done again one {@link #CHECK_PERIOD} later. */
	private static final long CHECK_TIMEOUT = Freetalk.FAST_DEBUG_MODE ? (2 * 60 * 1000) : (15 * 60 * 1000);
	
	/** At most this many checks run at a time, like the fetcher of old message lists. */
	private static final int MAX_RUNNING_CHECKS = 32;
	
	/**
	 * A check fetches at most this many consecutive message lists directly, see {@link Check}. The others follow at the next check, or
	 * the {@link WoTOldMessageListFetcher} fetches them.
	 */
	private static final int MAX_DIRECT_FETCHES_PER_CHECK = 32;
	
	/** How often the schedule is updated: subscriptions started and stopped, checks started and timed out. */
	private static final long SCHEDULE_UPDATE_PERIOD = Freetalk.FAST_DEBUG_MODE ? (20 * 1000) : (60 * 1000);
	
	private final Freetalk mFreetalk;
	private final WoTIdentityManager mIdentityManager;
	private final WoTMessageManager mMessageManager;
	private final Database mDB;
	
	private final HighLevelSimpleClient mClient;
	private final ClientContext mClientContext;
	private final RequestClient mRequestClient;
	private final USKManager mUSKManager;

	/** All current requests */
	/* TODO: We use those HashSets for checking whether we have already have a request for the given identity if someone calls fetch().
	 * This sucks: We always request ALL identities to allow ULPRs so we must assume that those HashSets will not fit into memory
	 * if the WoT becomes large. We should instead ask the node whether we already have a request for the given SSK URI. 
	 * Therefore, we should change the node to provide interfaces which serve the purposes of this HashMap. */
	private final HashMap<String, USKRetriever> mRequests = new HashMap<String, USKRetriever>(1024); /* TODO: profile & tweak */
	
	/** Which wanted identities are subscribed and which are checked. Synchronized on this fetcher. */
	private final MessageListSubscriptionSchedule mSchedule;
	
	/** The running checks, by identity ID. Synchronized on this fetcher. */
	private final HashMap<String, Check> mChecks = new HashMap<String, Check>();
	
	/**
	 * False until the first wanted identities were added to {@link #mSchedule}: After a restart, the identity manager asks to fetch
	 * all of them at once. If they are more than {@link #MAX_RUNNING_CHECKS}, their first check is spread over one
	 * {@link #CHECK_PERIOD}. Synchronized on this fetcher.
	 */
	private boolean mFirstWantedIdentitiesAdded = false;

	/**
	 * The message list indices referenced by the replies received since the last {@link #updateSchedule()}, see
	 * {@link #onMessageListReferenced(String, long)}: Key = ID of the referenced author, value = the highest index. Not synchronized
	 * on this fetcher: The message manager tells them while holding its lock, which must be taken after the one of this fetcher.
	 */
	private final ConcurrentHashMap<String, Long> mReferencedIndices = new ConcurrentHashMap<String, Long>();

	/**
	 * When each author of {@link #mReferencedIndices} was queued. An author who is not wanted yet stays queued for
	 * {@link #REFERENCED_INDEX_LIFETIME}: For a new user, the reply often makes the author known, so WoT fetches the author only after
	 * the reply was received, and Freetalk adds it to the wanted identities at its next poll.
	 */
	private final ConcurrentHashMap<String, Long> mReferencedSince = new ConcurrentHashMap<String, Long>();

	/**
	 * See {@link #mReferencedSince}. Not shorter in {@link Freetalk#FAST_DEBUG_MODE}: It covers the time which WoT takes to fetch the
	 * author, which is not shorter there. On test nodes, more than 15 minutes were seen.
	 */
	private static final long REFERENCED_INDEX_LIFETIME = 60 * 60 * 1000;

	/**
	 * At most this many authors are in {@link #mReferencedIndices}, the others are ignored: The replies are written by anyone, the
	 * map must not grow without bound between two updates of the schedule.
	 */
	private static final int MAX_REFERENCED_INDICES = 1024;

	/** True once {@link #stop()} was called: No subscription or check is started anymore. Synchronized on this fetcher. */
	private boolean mStopped = false;
	
	private final Runnable mScheduleUpdater = new Runnable() {
		@Override public void run() {
			updateSchedule();
		}
	};
	
	private final TrivialTicker mTicker;
	
	private final WoTMessageListXML mXML;
	
	/* These booleans are used for preventing the construction of log-strings if logging is disabled (for saving some cpu cycles) */
	
	private static transient volatile boolean logDEBUG = false;
	private static transient volatile boolean logMINOR = false;
	
	static {
		Logger.registerClass(WoTNewMessageListFetcher.class);
	}
	
	
	
	public WoTNewMessageListFetcher(Freetalk myFreetalk, String myName, WoTMessageListXML myMessageListXML, Database myDB) {
		mFreetalk = myFreetalk;
		
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		mDB = myDB;
		
		mClient = mFreetalk.getPluginRespirator().getHLSimpleClient();
		mClientContext = mFreetalk.getPluginRespirator().getNode().clientCore.clientContext;
		mRequestClient = mMessageManager.mRequestClient;
		mUSKManager = mFreetalk.getPluginRespirator().getNode().clientCore.uskManager;
		
		mTicker = new TrivialTicker(mFreetalk.getPluginRespirator().getNode().executor);
		
		mXML = myMessageListXML;
		
		mSchedule = new MessageListSubscriptionSchedule(ACTIVE_PERIOD, CHECK_PERIOD, CHECK_TIMEOUT, MAX_RUNNING_CHECKS,
			mFreetalk.getPluginRespirator().getNode().fastWeakRandom);
		
		deleteAllCommands();
		mIdentityManager.registerShouldFetchStateChangedCallback(this);
	}

	public static abstract class FetcherCommand extends Persistent {
		
		@IndexedField
		private String mIdentityID;


		/** Only for the database, which sets the fields. */
		protected FetcherCommand() { }

		protected FetcherCommand(String myIdentityID) {
			mIdentityID = myIdentityID;
		}
		
		@Override
		public void databaseIntegrityTest() throws Exception {
			checkedActivate(1); // String is a db4o primitive type so 1 is enough
			IfNull.thenThrow(mIdentityID, "mIdentityID");
		}
		
		protected String getIdentityID() {
			checkedActivate(1); // String is a db4o primitive type so 1 is enough
			return mIdentityID;
		}

		@Override protected void storeWithoutCommit() {
			super.storeWithoutCommit(1);
		}

		@Override protected void deleteWithoutCommit() {
			super.deleteWithoutCommit(1);
		}

	}
	
	@IndexedClass
	public static final class StartFetchCommand extends FetcherCommand {

		/** Only for the database, which sets the fields. */
		private StartFetchCommand() { }

		protected StartFetchCommand(WoTIdentity identity) {
			super(identity.getID());
		}
		
		protected StartFetchCommand(String identityID) {
			super(identityID);
		}
		
	}
	
	@IndexedClass
	public static final class AbortFetchCommand extends FetcherCommand {

		/** Only for the database, which sets the fields. */
		private AbortFetchCommand() { }

		protected AbortFetchCommand(WoTIdentity identity) {
			super(identity.getID());
		}
		
	}
	
	@IndexedClass
	public static final class UpdateEditionHintCommand extends FetcherCommand {

		/** Only for the database, which sets the fields. */
		private UpdateEditionHintCommand() { }

		protected UpdateEditionHintCommand(WoTIdentity identity) {
			super(identity.getID());
		}
		
		protected UpdateEditionHintCommand(String identityID) {
			super(identityID);
		}
		
	}
	
	private static final class NoSuchCommandException extends Exception {
		private static final long serialVersionUID = 1L;
	}
	
	private static final class DuplicateCommandException extends RuntimeException {
		private static final long serialVersionUID = 1L;
	}
	
	private FetcherCommand getCommand(Class<? extends FetcherCommand> commandType, WoTIdentity identity) throws NoSuchCommandException {
		return getCommand(commandType, identity.getID());
	}
	
	private FetcherCommand getCommand(Class<? extends FetcherCommand> commandType, String identityID) throws NoSuchCommandException {
		final Query q = mDB.query();
		q.constrain(commandType);
		q.descend("mIdentityID").constrain(identityID);
		final ObjectSet<FetcherCommand> result = new Persistent.InitializingObjectSet<FetcherCommand>(mFreetalk, q);
		
		switch(result.size()) {
			case 1: return result.next();
			case 0: throw new NoSuchCommandException();
			default: throw new DuplicateCommandException();
		}
	}
	
	private ObjectSet<FetcherCommand> getCommands(Class<? extends FetcherCommand> commandType) {
		final Query q = mDB.query();
		q.constrain(commandType);
		return new Persistent.InitializingObjectSet<FetcherCommand>(mFreetalk, q);
	}
	
	private synchronized void deleteAllCommands() {
		synchronized(Persistent.transactionLock(mDB)) {
			try {
				if(logDEBUG) Logger.debug(this, "Deleting all commands ...");
				
				int amount = 0;
				
				for(FetcherCommand command : getCommands(FetcherCommand.class)) {
					command.deleteWithoutCommit();
					++amount;
				}
				
				if(logDEBUG) Logger.debug(this, "Deleted " + amount + " commands.");
				
				Persistent.checkedCommit(mDB, this);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(mDB, this, e);
			}
		}
	}
	
	private void storeStartFetchCommandWithoutCommit(WoTIdentity identity) {
		storeStartFetchCommandWithoutCommit(identity.getID());
	}
	
	private void storeStartFetchCommandWithoutCommit(String identityID) {
		if(logDEBUG) Logger.debug(this, "Start fetch command received for " + identityID);
		
		try {
			getCommand(AbortFetchCommand.class, identityID).deleteWithoutCommit();
			if(logDEBUG) Logger.debug(this, "Deleting abort fetch command for " + identityID);
		}
		catch(NoSuchCommandException e) { }
		
		try {
			getCommand(StartFetchCommand.class, identityID);
			if(logDEBUG) Logger.debug(this, "Start fetch command already in queue!");
		}
		catch(NoSuchCommandException e) {
			final StartFetchCommand c = new StartFetchCommand(identityID);
			c.initializeTransient(mFreetalk);
			c.storeWithoutCommit();
			scheduleCommandProcessing();
		}
	}
	
	private void storeAbortFetchCommandWithoutCommit(WoTIdentity identity) {
		if(logDEBUG) Logger.debug(this, "Abort fetch command received for " + identity);
		
		try {
			getCommand(StartFetchCommand.class, identity).deleteWithoutCommit();
			if(logDEBUG) Logger.debug(this, "Deleting start fetch command for " + identity);
		}
		catch(NoSuchCommandException e) { }
		
		try {
			getCommand(AbortFetchCommand.class, identity);
			if(logDEBUG) Logger.debug(this, "Abort fetch command already in queue!");
		}
		catch(NoSuchCommandException e) {
			final AbortFetchCommand c = new AbortFetchCommand(identity);
			c.initializeTransient(mFreetalk);
			c.storeWithoutCommit();
			scheduleCommandProcessing();
		}
	}
	
	private void storeUpdateEditionHintCommandWithoutCommit(String identityID) {
		if(logDEBUG) Logger.debug(this, "Update edition hint command received for " + identityID);
		
		try {
			getCommand(AbortFetchCommand.class, identityID);
			Logger.error(this, "Update edition hint command is useless, an abort fetch command is queued!");
		}
		catch(NoSuchCommandException e1) {
			try {
				getCommand(UpdateEditionHintCommand.class, identityID);
				if(logDEBUG) Logger.debug(this, "Update edition hint command already in queue!");
			}
			catch(NoSuchCommandException e2) {
				final UpdateEditionHintCommand c = new UpdateEditionHintCommand(identityID);
				c.initializeTransient(mFreetalk);
				c.storeWithoutCommit();
				scheduleCommandProcessing();
			}
		}
	}
	
	/**
	 * Called by the {@link WoTMessageManager} when an own message list of the given identity was inserted.
	 * Queues an edition hint for the subscription of the identity so it does not depend on fred noticing the insert by itself.
	 * The hint is the index of the latest inserted list, see {@link WoTMessageManager#getNewMessageListIndexEditionHint(Identity)}.
	 */
	public void onOwnMessageListInserted(String authorID) {
		synchronized(Persistent.transactionLock(mDB)) {
			try {
				storeUpdateEditionHintCommandWithoutCommit(authorID);
				Persistent.checkedCommit(mDB, this);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollback(mDB, this, e);
			}
		}
	}

	private void scheduleCommandProcessing() {
		mTicker.queueTimedJob(this, "FT NewMessageListFetcher", PROCESS_COMMANDS_DELAY, false, true);
	}

	@Override public int getPriority() {
		return NativeThread.LOW_PRIORITY;
	}
	
	public void start() { 
		if(logDEBUG) Logger.debug(this, "Starting new-messagelist-fetches of own identities...");
		synchronized(this) {
		synchronized(mIdentityManager) {
			// The other identities are fetched once the identity manager knows from WoT which ones the own identities want
			// messages from, see WoTIdentityManager.updateFetchedIdentities().
			for(WoTIdentity identity : mIdentityManager.ownIdentityIterator()) {
				try {
					fetch(identity);
				}
				catch(Exception e) {
					Logger.error(this, "Fetching identity failed!", e);
				}
			}
		}
		}
		readRecentMessageDates();
		mTicker.queueTimedJob(mScheduleUpdater, "FT NewMessageListFetcher schedule", SCHEDULE_UPDATE_PERIOD, false, true);
	}
	
	/**
	 * Tells {@link #mSchedule} the dates of the messages of the last {@link #ACTIVE_PERIOD} which are in the database, so that their
	 * authors are subscribed at once after a restart, as soon as the identity manager asks to fetch them.
	 */
	private void readRecentMessageDates() {
		final long now = CurrentTimeUTC.getInMillis();
		int count = 0;
		synchronized(this) {
		synchronized(mMessageManager) {
			final Query q = mDB.query();
			q.constrain(MessageReference.class);
			q.descend("mDate").constrain(new Date(now - ACTIVE_PERIOD)).smaller().not();
			for(MessageReference reference : new Persistent.InitializingObjectSet<MessageReference>(mFreetalk, q)) {
				try {
					final String authorID = MessageID.construct(reference.getMessageID()).getAuthorID().toString();
					mSchedule.onPosted(authorID, reference.getDate().getTime(), now);
					++count;
				} catch(RuntimeException e) {
					Logger.error(this, "Reading the date of a message failed", e);
				}
			}
		}
		}
		Logger.normal(this, "Messages of the last " + (ACTIVE_PERIOD / (60 * 1000)) + " minutes in the database: " + count);
	}

	@Override public void run() {
		synchronized(this) {
		synchronized(mIdentityManager) { // Lock needed because we do getIdentityByID() in fetch()
		synchronized(mMessageManager) { // For getting latest edition numbers. TODO: Maybe cache them in the identity
		synchronized(Persistent.transactionLock(mDB)) {
			try  {
				if(logDEBUG) Logger.debug(this, "Processing commands ...");
				
				for(FetcherCommand command : getCommands(AbortFetchCommand.class)) {
					try {
						stopFetching(command.getIdentityID());
						command.deleteWithoutCommit();
					} catch(Exception e) {
						Logger.error(this, "Aborting fetch failed", e);
					}
				}
				
				final ArrayList<String> wantedIdentityIDs = new ArrayList<String>();
				for(FetcherCommand command : getCommands(StartFetchCommand.class)) {
					try {
						if(fetch(command.getIdentityID()))
							wantedIdentityIDs.add(command.getIdentityID());
						command.deleteWithoutCommit();
					} catch (Exception e) {
						Logger.error(this, "Fetching identity failed", e);
					}
					
				}
				if(!wantedIdentityIDs.isEmpty()) {
					// After a restart, the identity manager asks to fetch all wanted identities at once: spread their first checks
					final boolean spread = !mFirstWantedIdentitiesAdded && wantedIdentityIDs.size() > MAX_RUNNING_CHECKS;
					final long now = CurrentTimeUTC.getInMillis();
					for(String identityID : wantedIdentityIDs)
						mSchedule.add(identityID, now, spread);
					mFirstWantedIdentitiesAdded = true;
				}
				
				for(FetcherCommand command : getCommands(UpdateEditionHintCommand.class)) {
					try {
						updateEditionHint(command.getIdentityID());
						command.deleteWithoutCommit();
					} catch (Exception e) { 
						Logger.error(this, "Updating edition hint failed", e);
					}
				}
				
				if(logDEBUG) Logger.debug(this, "Processing finished.");
				
				Persistent.checkedCommit(mDB, this);
			} catch(RuntimeException e) {
				Persistent.checkedRollback(mDB, this, e);
			}
		}
		}
		}
		}
		updateSchedule(); // Subscribes to or checks the new wanted identities now
	}
	
	/**
	 * Subscribes to the given identity if it is an own identity. The caller adds the other ones, the wanted identities, to
	 * {@link #mSchedule}, which decides at the next {@link #updateSchedule()} whether they are subscribed or checked.
	 * @return True if it is a wanted identity, false if it is an own identity or was deleted already.
	 */
	private synchronized boolean fetch(String identityID) throws Exception {
		try {
			synchronized(mIdentityManager) {
				WoTIdentity identity = mIdentityManager.getIdentity(identityID);
				if(identity instanceof OwnIdentity) {
					fetch(identity);
					return false;
				}
				return true;
			}
		} catch (NoSuchIdentityException e) {
			Logger.normal(this, "Fetching identity failed, it was deleted already.", e);
			return false;
		}
	}
	
	/** Stops fetching the given identity: aborts its subscription or its check, and removes it from {@link #mSchedule}. */
	private synchronized void stopFetching(String identityID) {
		final MessageListSubscriptionSchedule.State state = mSchedule.remove(identityID);
		final Check check = mChecks.remove(identityID);
		if(check != null)
			check.cancel();
		// Own identities are not in the schedule and always subscribed
		if(state == null || state == MessageListSubscriptionSchedule.State.SUBSCRIBED)
			abortFetch(identityID);
	}
	
	/**
	 * Makes the changes which {@link MessageListSubscriptionSchedule#update(long)} asks for: subscribes to the wanted identities which
	 * posted recently, unsubscribes from the other ones, and starts and cancels checks. Runs every {@link #SCHEDULE_UPDATE_PERIOD}.
	 */
	private void updateSchedule() {
		try {
			synchronized(this) {
			synchronized(mIdentityManager) {
			synchronized(mMessageManager) {
				if(mStopped)
					return;
				processReferencedIndices();
				final long now = CurrentTimeUTC.getInMillis();
				final MessageListSubscriptionSchedule.Changes changes = mSchedule.update(now);
				
				for(String identityID : changes.unsubscribe)
					abortFetch(identityID);
				
				for(String identityID : changes.cancelChecks) {
					final Check check = mChecks.remove(identityID);
					if(check != null)
						check.cancel();
				}
				
				for(String identityID : changes.subscribe) {
					try {
						fetch(mIdentityManager.getIdentity(identityID));
					} catch(Exception e) {
						Logger.error(this, "Subscribing to the message lists failed for " + identityID, e);
					}
				}
				
				for(String identityID : changes.startChecks) {
					try {
						startCheck(mIdentityManager.getIdentity(identityID));
					} catch(Exception e) {
						Logger.error(this, "Checking the message lists failed for " + identityID, e);
						mChecks.remove(identityID);
						mSchedule.onCheckFinished(identityID, now);
					}
				}
				
				if(!changes.isEmpty() || logMINOR) {
					Logger.normal(this, "Message list subscriptions: " + mRequests.size() + " (started " + changes.subscribe.size()
						+ ", stopped " + changes.unsubscribe.size() + "); identities which did not post recently: "
						+ mSchedule.getDormantCount() + ", checks running: " + mSchedule.getRunningCheckCount() + " (started "
						+ changes.startChecks.size() + ", timed out " + changes.cancelChecks.size() + ")");
				}
			}
			}
			}
		} finally {
			mTicker.queueTimedJob(mScheduleUpdater, "FT NewMessageListFetcher schedule", SCHEDULE_UPDATE_PERIOD, false, true);
		}
	}
	
	/**
	 * Starts a {@link Check} of the given wanted identity, from the index after its latest fetched message list, or from the index of
	 * the latest message list which the identity published in WoT if that one is higher, see {@link #getStartIndex(WoTIdentity)}.
	 */
	private synchronized void startCheck(WoTIdentity identity) throws MalformedURLException {
		final USK usk;
		final long minEdition;
		final boolean isAnnounced;
		synchronized(mMessageManager) {
			minEdition = mMessageManager.getUnavailableNewMessageListIndex(identity);
			// A one-shot check from an index referenced by a reply, see onMessageListReferenced(), only changes this check
			final long index = Math.max(getStartIndex(identity), mSchedule.getOneShotIndex(identity.getID()));
			usk = USK.create(WoTMessageList.generateURI(identity, index));
			isAnnounced = index == mSchedule.getIndexHint(identity.getID()) || index == mSchedule.getOneShotIndex(identity.getID());
		}
		final Check check = new Check(identity.getID(), usk, minEdition, isAnnounced);
		mChecks.put(identity.getID(), check);
		if(logDEBUG) Logger.debug(this, "Checking " + usk);
		check.start();
	}
	
	/**
	 * Gets the index from which a {@link Check} looks for the new message lists of the given identity: the index after its latest
	 * fetched message list, or the index of the latest message list which the identity published in WoT if that one is higher: The
	 * lists before it may not be available anymore, a USK lookup cannot get past them. The lists between are fetched by the
	 * {@link WoTOldMessageListFetcher} once the published one, or the one before it, was fetched.
	 * Must be called while holding the locks of this fetcher and of the message manager.
	 */
	private long getStartIndex(WoTIdentity identity) {
		return Math.max(mMessageManager.getUnavailableNewMessageListIndex(identity), mSchedule.getIndexHint(identity.getID()));
	}

	/**
	 * Called by the identity manager after each poll of WoT with the index of the latest message list which each wanted identity
	 * published in WoT, see {@link WoTIdentityManager#MESSAGE_LIST_INDEX_PROPERTY}. If the index is newer than the fetched message lists
	 * of the identity, it is checked from that index at the next {@link #updateSchedule()}, before the other due checks, or its
	 * subscription is told about the edition.
	 * Must be called without holding the lock of the identity manager or of the message manager.
	 *
	 * @param indices Key = ID of the identity, value = the index which it published.
	 */
	public void onMessageListIndices(Map<String, Long> indices) {
		int newCount = 0;
		synchronized(this) {
		synchronized(mIdentityManager) {
		synchronized(mMessageManager) {
			for(Map.Entry<String, Long> entry : indices.entrySet()) {
				final String identityID = entry.getKey();
				final long index = entry.getValue();
				if(index <= mSchedule.getIndexHint(identityID))
					continue; // Known already: only the changed ones are looked up in the database
				try {
					final WoTIdentity identity = mIdentityManager.getIdentity(identityID);
					if(identity instanceof OwnIdentity)
						continue;
					final boolean isNew = index >= mMessageManager.getUnavailableNewMessageListIndex(identity);
					final MessageListSubscriptionSchedule.State state = mSchedule.onIndexHint(identityID, index, isNew);
					if(isNew)
						++newCount;
					if(state == MessageListSubscriptionSchedule.State.SUBSCRIBED) {
						final USKRetriever retriever = mRequests.get(identityID);
						if(retriever != null)
							updateEditionHint(retriever, index);
					}
				} catch(NoSuchIdentityException e) {
					// Not imported, for example because its nickname is invalid
				}
			}
		}
		}
		}
		if(newCount != 0 || logMINOR)
			Logger.normal(this, "Message list indices published in WoT: " + indices.size() + ", newer than the fetched lists: " + newCount);
	}

	/**
	 * Called by the message manager when a reply was received, with the author and the index of the message list in the URI of its
	 * parent message or of its thread, if that author is not the replier: The author has a list at that index, unless the replier lied.
	 * This finds the lists of an author who does not publish its index in WoT, see {@link #onMessageListIndices(Map)}, once someone
	 * replied to it, also when its first lists are not available anymore.
	 * Only queues the index, the next {@link #updateSchedule()} processes it, see {@link #processReferencedIndices()}: The message
	 * manager calls it while holding its lock, which must be taken after the one of this fetcher. Takes no lock.
	 */
	public void onMessageListReferenced(String authorID, long index) {
		if(index < 0)
			return;
		if(mReferencedIndices.size() >= MAX_REFERENCED_INDICES && !mReferencedIndices.containsKey(authorID))
			return;
		mReferencedSince.putIfAbsent(authorID, CurrentTimeUTC.getInMillis());
		mReferencedIndices.merge(authorID, index, Math::max);
	}

	/**
	 * Tells {@link #mSchedule} the indices queued by {@link #onMessageListReferenced(String, long)} which are not older than the fetched
	 * lists of their wanted author: A dormant author gets one check from the index, see
	 * {@link MessageListSubscriptionSchedule#onReferencedIndex(String, long)}, the subscription of a subscribed author is told about the
	 * edition, which only fetches it if it exists. The index was written by the replier: It never changes where the regular checks
	 * and the subscription look.
	 * Must be called while holding the locks of this fetcher, of the identity manager and of the message manager.
	 */
	private void processReferencedIndices() {
		int count = 0;
		final long now = CurrentTimeUTC.getInMillis();
		for(Map.Entry<String, Long> entry : mReferencedIndices.entrySet()) {
			final String identityID = entry.getKey();
			final long index = entry.getValue();
			if(mSchedule.getState(identityID) == null) {
				// Not wanted, maybe not yet: kept for a while, see mReferencedSince. No lookup in the database.
				final Long since = mReferencedSince.putIfAbsent(identityID, now); // Null if queued while it was processed
				if(since != null && now - since > REFERENCED_INDEX_LIFETIME && mReferencedIndices.remove(identityID, index))
					mReferencedSince.remove(identityID);
				continue;
			}
			if(!mReferencedIndices.remove(identityID, index))
				continue; // A higher index was queued meanwhile: processed at the next update
			mReferencedSince.remove(identityID);
			try {
				final WoTIdentity identity = mIdentityManager.getIdentity(identityID);
				if(index < mMessageManager.getUnavailableNewMessageListIndex(identity))
					continue; // Fetched already
				final MessageListSubscriptionSchedule.State state = mSchedule.onReferencedIndex(identityID, index);
				if(state == null)
					continue;
				++count;
				if(state == MessageListSubscriptionSchedule.State.SUBSCRIBED) {
					final USKRetriever retriever = mRequests.get(identityID);
					if(retriever != null)
						updateEditionHint(retriever, index);
				}
			} catch(NoSuchIdentityException e) {
				// Deleted meanwhile
			}
		}
		if(count != 0 || logMINOR)
			Logger.normal(this, "Message list indices referenced by replies, newer than the fetched lists: " + count);
	}

	/**
	 * A check of a wanted identity which did not post recently: a single USK lookup from the index after its latest fetched message list,
	 * which ends when the node has searched, then the fetch of the latest edition if the lookup found one. Unlike a subscription, it
	 * leaves no USK poller and no watched keys in the node. Tells {@link #mSchedule} when it ends.
	 *
	 * The lookup only tells what it found when it ends: once the next editions and the date hints were not found either, which takes many
	 * minutes. On a slow node it takes longer than {@link #CHECK_TIMEOUT}, so all checks were cancelled and nothing was ever found. So the
	 * message list at the start of the lookup is also fetched directly: It is the one which the author published in WoT, or the next
	 * one. This takes seconds if it exists, and it is stored whatever happens to the lookup. Then the following list is fetched the same
	 * way, and so on until one is not found or the check ends: On a slow node a check found a single list otherwise, so the lists of an
	 * author who did not post recently arrived one per {@link #CHECK_PERIOD}.
	 */
	private final class Check implements USKFetcherCallback, ClientGetCallback {
		
		private final String mIdentityID;
		
		private final USK mUSK;
		
		/**
		 * The lowest edition which the check fetches: the index after the latest fetched message list. The lookup starts from the
		 * published index if it is higher, see {@link WoTNewMessageListFetcher#getStartIndex(WoTIdentity)}, and also probes the
		 * edition before it: If the published list is not available anymore but the one before is, that one is fetched.
		 */
		private final long mMinEdition;
		
		/**
		 * True if the author published the edition at which the lookup starts in WoT, or a reply referenced it: The {@link DirectFetch}
		 * of it goes before the lookups of the thousands of identities which never posted.
		 */
		private final boolean mIsAnnounced;
		
		/** Synchronized on the fetcher. */
		private ClientGetState mLookup = null;
		
		/** The fetch of the edition which the lookup found. Synchronized on the fetcher. */
		private ClientGetter mGetter = null;
		
		/** The edition which the lookup found. Synchronized on the fetcher. */
		private long mEdition = -1;
		
		private final DirectFetch mDirectFetch;
		
		Check(String identityID, USK usk, long minEdition, boolean isAnnounced) {
			mIdentityID = identityID;
			mUSK = usk;
			mMinEdition = minEdition;
			mIsAnnounced = isAnnounced;
			mDirectFetch = new DirectFetch();
		}
		
		/** Must be called while holding the lock of the fetcher. */
		void start() {
			mDirectFetch.start();
			mLookup = mUSKManager.getFetcher(mUSK, mClient.getFetchContext(), false, false, false, this, false, mClientContext, false);
			mLookup.schedule(mClientContext);
		}
		
		/** Cancels the lookup or the fetch. Must be called while holding the lock of the fetcher, after removing it from mChecks. */
		void cancel() {
			mDirectFetch.cancel();
			if(mGetter != null)
				mGetter.cancel(mClientContext);
			else if(mLookup != null)
				mLookup.cancel(mClientContext);
		}
		
		/** Must be called while holding the lock of the fetcher. */
		private boolean isRunning() {
			return mChecks.get(mIdentityID) == this;
		}
		
		private ClientGetter fetchEdition(long edition, ClientGetCallback callback, short priority) throws FetchException {
			final FetchContext fetchContext = mClient.getFetchContext();
			fetchContext.maxSplitfileBlockRetries = 2;
			fetchContext.maxNonSplitfileRetries = 2;
			fetchContext.maxOutputLength = WoTMessageListXML.MAX_XML_SIZE;
			// A SSK, to disallow redirects
			return mClient.fetch(mUSK.copy(edition).getURI().sskForUSK(), WoTMessageListXML.MAX_XML_SIZE, callback, fetchContext,
				priority);
		}
		
		private void finish() {
			synchronized(WoTNewMessageListFetcher.this) {
				if(!isRunning())
					return; // Cancelled
				mChecks.remove(mIdentityID);
				mSchedule.onCheckFinished(mIdentityID, CurrentTimeUTC.getInMillis());
			}
		}
		
		@Override public void onFoundEdition(long edition, USK key, ClientContext context, boolean metadata, short codec, byte[] data,
				boolean newKnownGood, boolean newSlotToo) {
			synchronized(WoTNewMessageListFetcher.this) {
				if(!isRunning())
					return;
				if(edition >= mMinEdition && !mDirectFetch.hasFetched(edition)) {
					if(logDEBUG) Logger.debug(WoTNewMessageListFetcher.this, "Check found edition " + edition + " of " + mUSK);
					mEdition = edition;
					try {
						mGetter = fetchEdition(edition, this, RequestStarter.UPDATE_PRIORITY_CLASS);
						return;
					} catch(FetchException e) {
						Logger.error(WoTNewMessageListFetcher.this, "Fetching the message list found by a check failed: " + mUSK, e);
					}
				}
			}
			finish();
		}
		
		/** The lookup found no edition. */
		@Override public void onFailure(ClientContext context) {
			finish();
		}
		
		@Override public void onCancelled(ClientContext context) {
			finish();
		}
		
		@Override public void onSuccess(FetchResult result, ClientGetter state) {
			final long edition;
			synchronized(WoTNewMessageListFetcher.this) {
				edition = mEdition;
			}
			final FreenetURI uri = mUSK.copy(edition).getURI();
			Logger.normal(WoTNewMessageListFetcher.this, "Fetched WoTMessageList found by a check: " + uri);
			onMessageListFetched(uri, result);
			finish();
		}
		
		@Override public void onFailure(FetchException e, ClientGetter state) {
			if(e.getMode() != FetchException.FetchExceptionMode.CANCELLED)
				Logger.normal(WoTNewMessageListFetcher.this, "Fetching the message list found by a check failed: " + state.getURI(), e);
			finish();
		}
		
		@Override public void onResume(ClientContext context) throws ResumeFailedException {
			throw new ResumeFailedException("Checks are not persistent");
		}
		
		@Override public RequestClient getRequestClient() {
			return mRequestClient;
		}
		
		@Override public short getPollingPriorityNormal() {
			return RequestStarter.UPDATE_PRIORITY_CLASS;
		}
		
		@Override public short getPollingPriorityProgress() {
			return RequestStarter.UPDATE_PRIORITY_CLASS;
		}
		
		/**
		 * The fetches of the edition at which the lookup starts and of the following ones, one after the other, see {@link Check}. The
		 * check does not wait for them: It ends with the lookup, which also tries these editions.
		 */
		private final class DirectFetch implements ClientGetCallback {
			
			/** Synchronized on the fetcher. */
			private ClientGetter mDirectGetter = null;
			
			/** Synchronized on the fetcher. */
			private final ConsecutiveEditions mEditions = new ConsecutiveEditions(mUSK.suggestedEdition, MAX_DIRECT_FETCHES_PER_CHECK);
			
			/** Must be called while holding the lock of the fetcher. */
			void start() {
				try {
					mDirectGetter = fetchEdition(mEditions.getNext(), this,
						mIsAnnounced ? RequestStarter.IMMEDIATE_SPLITFILE_PRIORITY_CLASS : RequestStarter.UPDATE_PRIORITY_CLASS);
				} catch(FetchException e) {
					Logger.error(WoTNewMessageListFetcher.this, "Fetching a message list directly failed: " + mUSK, e);
				}
			}
			
			/** Must be called while holding the lock of the fetcher. */
			void cancel() {
				if(mDirectGetter != null)
					mDirectGetter.cancel(mClientContext);
			}
			
			/** Must be called while holding the lock of the fetcher. */
			boolean hasFetched(long edition) {
				return mEditions.hasFetched(edition);
			}
			
			@Override public void onSuccess(FetchResult result, ClientGetter state) {
				final FreenetURI uri;
				synchronized(WoTNewMessageListFetcher.this) {
					uri = mUSK.copy(mEditions.getNext()).getURI();
					// Not if the check ended: The lookup found the latest list then, the WoTOldMessageListFetcher fetches the ones before
					if(mEditions.onFetched() && isRunning())
						start();
				}
				Logger.normal(WoTNewMessageListFetcher.this, "Fetched WoTMessageList directly: " + uri);
				onMessageListFetched(uri, result);
			}
			
			@Override public void onFailure(FetchException e, ClientGetter state) {
				if(logDEBUG) Logger.debug(WoTNewMessageListFetcher.this, "No message list to fetch directly: " + state.getURI(), e);
			}
			
			@Override public void onResume(ClientContext context) throws ResumeFailedException {
				throw new ResumeFailedException("Checks are not persistent");
			}
			
			@Override public RequestClient getRequestClient() {
				return mRequestClient;
			}
		}
	}

	/**
	 * Subscribes to the {@link WoTMessageListUSK} of the given identity, using the latest unavailable message list index.
	 * If the identity is already being fetched, logs an error and does nothing.
	 */
	private synchronized void fetch(WoTIdentity identity) throws Exception {
		if(mRequests.get(identity.getID()) != null) {
			Logger.error(this, "Fetch already exists for identity " + identity);
			return;
		}

		final USK usk;
		final long editionHint;
		
		synchronized(mMessageManager) { // Don't acquire the lock twice
			// Not from the published index: The retriever ignores the editions below its start. The published one is a hint, which
			// updateEditionHint() fetches if it exists.
			usk = USK.create(WoTMessageList.generateURI(identity, mMessageManager.getUnavailableNewMessageListIndex(identity)));
			editionHint = Math.max(mMessageManager.getNewMessageListIndexEditionHint(identity), mSchedule.getIndexHint(identity.getID()));
		}
			
		final USKRetriever retriever = fetch(usk);
		mRequests.put(identity.getID(), retriever);
		updateEditionHint(retriever, editionHint);
	}

	@Override public int getRunningFetchCount() {
		return mRequests.size();
	}
	
	private synchronized void abortFetch(String identityID) {
		USKRetriever retriever = mRequests.remove(identityID);

		if(retriever == null) {
			Logger.error(this, "Aborting fetch failed (no fetch found) for identity " + identityID);
			return;
		}
			
		if(logDEBUG) Logger.debug(this, "Aborting fetch for identity " + identityID);
		abortFetch(retriever);
	}
	
	/**
	 * Has to be called when the edition hint of the given identity was updated. Tells the USKManager about the new hint.
	 * @throws Exception 
	 */
	private synchronized void updateEditionHint(String identityID) throws Exception {
		try {
			final WoTIdentity identity = mIdentityManager.getIdentity(identityID);
			final USKRetriever retriever = mRequests.get(identityID);
				
			if(retriever == null)
				throw new NoSuchIdentityException("updateEdtitionHint() called for an identity which is not being fetched: " + identityID);

			final long editionHint = mMessageManager.getNewMessageListIndexEditionHint(identity);
				
			if(logDEBUG) Logger.debug(this, "Updating edition hint to " + editionHint + " for " + identityID);
			updateEditionHint(retriever, editionHint);
		} catch (NoSuchIdentityException e) {
			Logger.error(this, "Updating edition hint failed, the identity was deleted already.", e);
		}
	}
	
	/**
	 * Fetches the given USK and returns the new USKRetriever. Does not check whether there is already a fetch for that USK.
	 */
	private USKRetriever fetch(USK usk) throws MalformedURLException {
		FetchContext fetchContext = mClient.getFetchContext();
		fetchContext.maxSplitfileBlockRetries = -1; // retry forever
		fetchContext.maxNonSplitfileRetries = -1; // retry forever
		fetchContext.maxOutputLength = WoTMessageListXML.MAX_XML_SIZE;
		if(logDEBUG) Logger.debug(this, "Subscribing to WoTMessageList queue " + usk); 
		return mUSKManager.subscribeContent(usk, this, true, fetchContext, RequestStarter.UPDATE_PRIORITY_CLASS, mRequestClient);
	}
	
	private void abortFetch(USKRetriever retriever) {
		retriever.cancel(mClientContext);
		mUSKManager.unsubscribeContent(retriever.getOriginalUSK(), retriever, true);
	}
	
	/**
	 * Checks whether the given edition exists and if it does, tells the given subscription about it.
	 * 
	 * {@link USKManager#hintUpdate(USK, long, ClientContext)} is not enough: Its fetch only updates the USKManager, and a subscription
	 * which polls in the background is notified through a USKSparseProxyCallback. Until the first polling round of its USKFetcher has
	 * finished, that proxy only passes on editions when the USKFetcher starts sending requests to the network, so an edition which
	 * arrives after that is withheld until the round has finished: On a busy node that takes hours, without peers it never happens.
	 */
	private void updateEditionHint(final USKRetriever retriever, final long newHint) {
		final USK usk = retriever.getOriginalUSK();
		if(newHint < mUSKManager.lookupLatestSlot(usk))
			return;
		
		try {
			mUSKManager.hintCheck(usk.copy(newHint).getURI(), null, mClientContext, RequestStarter.UPDATE_PRIORITY_CLASS,
				new EditionHintCallback(this, retriever, newHint));
		} catch(MalformedURLException e) {
			Logger.error(this, "Invalid edition hint for " + usk, e);
		}
	}

	/** Called by {@link EditionHintCallback}. */
	void onEditionHintExists(final USKRetriever retriever, final long edition) {
		synchronized(this) {
			if(!mRequests.containsValue(retriever)) // The fetch was aborted meanwhile
				return;
		}
		final USK usk = retriever.getOriginalUSK();
		if(logDEBUG) Logger.debug(this, "Edition hint exists, fetching it: " + usk.copy(edition));
		// Fetches the edition and calls onFound(), as if the subscription had found it
		retriever.onFoundEdition(edition, usk, mClientContext, false, (short)-1, null, true, true);
	}

	/**
	 * Stops all running requests.
	 */
	public synchronized void stop() {
		if(logDEBUG) Logger.debug(this, "Trying to stop all requests");
		
		mTicker.shutdown();
		mStopped = true;
		
		USKRetriever[] retrievers = mRequests.values().toArray(new USKRetriever[mRequests.size()]);		
		int counter = 0;		 
		for(USKRetriever r : retrievers) {
			r.cancel(mClientContext);
			mUSKManager.unsubscribeContent(r.getOriginalUSK(), r, true);
			 ++counter;
		}
		mRequests.clear();
		
		// Cancelling a check can call its finish() in this thread, which removes it from mChecks: Empty mChecks first.
		final Check[] checks = mChecks.values().toArray(new Check[mChecks.size()]);
		mChecks.clear();
		for(Check check : checks)
			check.cancel();
		
		if(logDEBUG) Logger.debug(this, "Stopped " + counter + " current requests");
	}

	@Override public short getPollingPriorityNormal() {
		return RequestStarter.UPDATE_PRIORITY_CLASS;
	}

	@Override public short getPollingPriorityProgress() {
		return RequestStarter.IMMEDIATE_SPLITFILE_PRIORITY_CLASS;
	}
	

	/**
	 * Called by the {@link IdentityManager} when the should-fetch state of an identity changed.
	 * This happens when a new identity is added or an existing one is deleted.
	 * 
	 * Schedules start-fetch/abort-fetch commands.
	 */
	@Override public void onShouldFetchStateChanged(
			Identity messageAuthor, boolean oldShouldFetch, boolean newShouldFetch) {
		
		if(oldShouldFetch == newShouldFetch) {
			throw new IllegalArgumentException("oldShouldFetch==newShouldFetch==" + newShouldFetch);
		}
		
		if(newShouldFetch == true) {
			storeStartFetchCommandWithoutCommit((WoTIdentity)messageAuthor);
		} else {
			storeAbortFetchCommandWithoutCommit((WoTIdentity)messageAuthor);
		}
	}

	/**
	 * Called when a {@link WoTMessageList} was successfully fetched.
	 */
	@Override public void onFound(USK origUSK, long edition, FetchResult result) {
		final FreenetURI uri = origUSK.getURI().setSuggestedEdition(edition);
		
		Logger.normal(this, "Fetched WoTMessageList: " + uri);
		onMessageListFetched(uri, result);
	}
	
	/**
	 * Parses and stores the given fetched message list, and tells {@link #mSchedule} the date of its newest message: an author who
	 * posted recently gets a permanent subscription.
	 * Must be called without holding the lock of the identity manager or of the message manager.
	 */
	private void onMessageListFetched(FreenetURI uri, FetchResult result) {
		Bucket bucket = null;
		InputStream inputStream = null;
		String authorID = null;
		long newestMessageDate = Long.MIN_VALUE;
		
		try {
			bucket = result.asBucket();
			inputStream = bucket.getInputStream();
			
			synchronized(mIdentityManager) {
				final WoTIdentity identity = (WoTIdentity)mIdentityManager.getIdentityByURI(uri);
				
				synchronized(mMessageManager) {
					try {
						WoTMessageList list = mXML.decode(mFreetalk, identity, uri, inputStream);
						authorID = identity.getID();
						for(MessageReference reference : list)
							newestMessageDate = Math.max(newestMessageDate, reference.getDate().getTime());
						mMessageManager.onMessageListReceived(list);
					}
					catch (Exception e) {
						Logger.error(this, "Parsing failed for MessageList " + uri, e);
						mMessageManager.onMessageListFetchFailed(identity, uri, FetchFailedMarker.Reason.ParsingFailed);
					}
				}
			}
		}
		catch (NoSuchIdentityException e) {
			Logger.normal(this, "Identity was deleted already, ignoring MessageList " + uri);
		}
		catch (IOException e) {
			Logger.error(this, "getInputStream() failed.", e);
		}
		finally {
			Closer.close(inputStream);
			Closer.close(bucket);
		}
		
		if(authorID != null) {
			synchronized(this) {
				mSchedule.onFetched(authorID, uri.getSuggestedEdition());
				if(newestMessageDate != Long.MIN_VALUE)
					mSchedule.onPosted(authorID, newestMessageDate, CurrentTimeUTC.getInMillis());
			}
		}
	}

}
