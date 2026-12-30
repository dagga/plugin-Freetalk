/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import plugins.Freetalk.AttachmentFiles;
import plugins.Freetalk.Board;
import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.Identity.IdentityID;
import plugins.Freetalk.IdentityManager;
import plugins.Freetalk.IdentityStatistics;
import plugins.Freetalk.Message;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageList.MessageListID;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.MessageRating;
import plugins.Freetalk.MessageURI;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.OwnMessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.Persistent.InitializingObjectSet;
import plugins.Freetalk.exceptions.DuplicateElementException;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.exceptions.NoSuchFetchFailedMarkerException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageListException;
import plugins.Freetalk.exceptions.NoSuchMessageRatingException;
import plugins.Freetalk.exceptions.NoSuchObjectException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotTrustedException;
import plugins.Freetalk.exceptions.WoTBusyException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;
import plugins.Freetalk.tasks.PersistentTaskManager;

import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;

import freenet.client.InsertException.InsertExceptionMode;
import freenet.keys.FreenetURI;
import freenet.node.PrioRunnable;
import freenet.node.RequestClient;
import freenet.node.RequestClientBuilder;
import freenet.pluginmanager.PluginRespirator;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.support.Logger;
import freenet.support.io.NativeThread;

public final class WoTMessageManager extends MessageManager {
	
	/**
	 * One RequestClient is used for all requests and inserts of messages and message lists.
	 * This means their request priority values are enforced in relation to all other requests and
	 * inserts of messages and message lists.
	 * Requests and inserts of other plugins or fred itself have different RequestClients. Among
	 * those and our RequestClient fred will chose requests in a round robin fashion IIRC.
	 * TODO: Code quality: Make private and have external classes obtain this by a getter.
	 * FIXME: Code quality: Update "developer-documentation/RequestClient and priority map.txt" at
	 * the WoT repository to reflect this. */
	final RequestClient mRequestClient;
	
	/**
	 * After a failure of {@link #sendPendingTrustChanges(TrustSetter)}, {@link #mTrustChangeSender} runs again after a delay which
	 * starts at this and doubles at each failure, up to {@link #MAXIMAL_TRUST_CHANGE_RETRY_DELAY}: WoT may be busy for a long time,
	 * and each attempt makes it handle one more trust change.
	 */
	private static final long MINIMAL_TRUST_CHANGE_RETRY_DELAY = 60 * 1000;
	
	/** @see #MINIMAL_TRUST_CHANGE_RETRY_DELAY */
	private static final long MAXIMAL_TRUST_CHANGE_RETRY_DELAY = 32 * 60 * 1000;
	
	/** The comment of the trust values which {@link #sendPendingTrustChanges(TrustSetter)} sets in WoT. */
	private static final String TRUST_COMMENT = "Freetalk web interface";
	
	private static final String TRUST_CHANGE_SENDER_NAME = "Freetalk " + WoTMessageManager.class.getSimpleName() + " trust change sender";
	
	/** Makes sure that {@link #mTrustChangeSender} does not run twice at a time. */
	private final PollGuard mTrustChangeSenderGuard = new PollGuard();
	
	/** @see #MINIMAL_TRUST_CHANGE_RETRY_DELAY. Only accessed by {@link #mTrustChangeSender}, which {@link #mTrustChangeSenderGuard} keeps from running twice at a time. */
	private long mTrustChangeRetryDelay = MINIMAL_TRUST_CHANGE_RETRY_DELAY;
	
	/** See {@link #setFilesToInsertListener(Runnable)}. */
	private volatile Runnable mFilesToInsertListener = null;
	
	/* These booleans are used for preventing the construction of log-strings if logging is disabled (for saving some cpu cycles) */
	
	private static transient volatile boolean logDEBUG = false;
	private static transient volatile boolean logMINOR = false;
	
	static {
		Logger.registerClass(WoTMessageManager.class);
	}
	

	public WoTMessageManager(Database myDB, IdentityManager myIdentityManager, Freetalk myFreetalk, PluginRespirator myPluginRespirator) {
		super(myDB, myIdentityManager, myFreetalk, myPluginRespirator);
		
		// Not persistent and not real-time, we want throughput. Must not be an own class: Requests which are still running after Freetalk
		// was unloaded reference it, and with it they would keep this object in memory.
		mRequestClient = new RequestClientBuilder().build();
	}

	/**
	 * For being used in JUnit tests to run without a node.
	 */
	public WoTMessageManager(Freetalk myFreetalk) {
		super(myFreetalk);
		mRequestClient = null;
	}
	
	/**
	 * Only for being used by the MessageManager itself and by unit tests.
	 */
	/** Not synchronized: It takes the lock of this message manager for each batch of markers. */
	@Override protected void clearExpiredFetchFailedMarkers() {
		super.clearExpiredFetchFailedMarkers();
	}

	@Override public WoTOwnMessage postMessage(
			MessageURI myParentThreadURI, Message myParentMessage, Set<Board> myBoards,
			Board myReplyToBoard, OwnIdentity myAuthor, String myTitle, Date myDate, String myText,
			List<Attachment> myAttachments) throws Exception {

		return postMessage(myParentThreadURI, myParentMessage, myBoards, myReplyToBoard, myAuthor, myTitle, myDate, myText, myAttachments,
			Collections.<OutgoingAttachment>emptyList());
	}

	/**
	 * Like {@link #postMessage(MessageURI, Message, Set, Board, OwnIdentity, String, Date, String, List)}, but the attachments can be files which must
	 * be inserted first: They are inserted in the background, and the message is only sent after that. It is in the outbox until then.
	 *
	 * The content of the files must be in {@link Freetalk#getAttachmentFiles()} already. From now on they belong to the message, unless this throws.
	 *
	 * @param attachments In the order in which the readers see them.
	 * @throws InvalidParameterException If there are too many, or if they are too large.
	 */
	public WoTOwnMessage postMessageWithFiles(
			MessageURI myParentThreadURI, Message myParentMessage, Set<Board> myBoards,
			Board myReplyToBoard, OwnIdentity myAuthor, String myTitle, Date myDate, String myText,
			List<OutgoingAttachment> attachments) throws Exception {

		if(attachments.size() > OutgoingAttachment.MAX_ATTACHMENTS)
			throw new InvalidParameterException("Too many attachments: " + attachments.size() + ", the limit is " + OutgoingAttachment.MAX_ATTACHMENTS);

		final Set<String> files = new HashSet<String>();
		long size = 0;
		for(OutgoingAttachment attachment : attachments) {
			if(attachment.wasInserted())
				continue;
			if(attachment.getSize() > OutgoingAttachment.MAX_FILE_SIZE)
				throw new InvalidParameterException("The attached file is too large: " + attachment.getFilename());
			if(attachment.getSize() == 0)
				throw new InvalidParameterException("The attached file is empty: " + attachment.getFilename());
			if(mFreetalk.getAttachmentFiles().getSize(attachment.getStoredFile()) != attachment.getSize())
				throw new InvalidParameterException("The attached file does not exist anymore: " + attachment.getFilename());
			if(!files.add(attachment.getStoredFile()))
				throw new InvalidParameterException("The file is attached twice: " + attachment.getFilename());
			size += attachment.getSize();
		}
		if(size > OutgoingAttachment.MAX_SIZE_OF_ALL_FILES)
			throw new InvalidParameterException("The attached files are too large together: " + size + " bytes");

		if(files.isEmpty()) { // Nothing to wait for
			final List<Attachment> inserted = new ArrayList<Attachment>();
			for(OutgoingAttachment attachment : attachments)
				inserted.add(attachment.toAttachment());
			return postMessage(myParentThreadURI, myParentMessage, myBoards, myReplyToBoard, myAuthor, myTitle, myDate, myText,
				inserted.isEmpty() ? null : inserted);
		}
		return postMessage(myParentThreadURI, myParentMessage, myBoards, myReplyToBoard, myAuthor, myTitle, myDate, myText, null, attachments);
	}

	/** One of the two lists of attachments must be null or empty. */
	private WoTOwnMessage postMessage(
			MessageURI myParentThreadURI, Message myParentMessage, Set<Board> myBoards,
			Board myReplyToBoard, OwnIdentity myAuthor, String myTitle, Date myDate, String myText,
			List<Attachment> myAttachments, List<OutgoingAttachment> outgoingAttachments) throws Exception {
		
		WoTOwnMessage m;
		
		if(myParentThreadURI != null && !(myParentThreadURI instanceof WoTMessageURI))
			throw new IllegalArgumentException("Parent thread URI is no WoTMessageURI: " + myParentThreadURI);
		
		if(myParentMessage != null && !(myParentMessage instanceof WoTMessage))
			throw new IllegalArgumentException("Parent message is no WoTMessage");
		
		if(!(myAuthor instanceof WoTOwnIdentity))
			throw new IllegalArgumentException("Author is no WoTOwnIdentity");

		Date date = myDate!=null ? myDate : CurrentTimeUTC.get();
		m = WoTOwnMessage.construct(mFreetalk, (WoTMessageURI)myParentThreadURI, myParentMessage, myBoards, myReplyToBoard, myAuthor, myTitle, date, myText, myAttachments);
		m.initializeTransient(mFreetalk);
		synchronized(this) {
			// For example because the browser sent the form twice
			for(OutgoingAttachment attachment : outgoingAttachments) {
				if(attachment.getStoredFile() != null && getOutgoingAttachment(attachment.getStoredFile()) != null)
					throw new InvalidParameterException("The file belongs to another message already: " + attachment.getFilename());
			}
			storeAndCommit(m, outgoingAttachments);
		}

		final Runnable listener = mFilesToInsertListener;
		if(listener != null && !outgoingAttachments.isEmpty())
			listener.run();

		if(mFreetalk != null) {
			PersistentTaskManager taskManager = mFreetalk.getTaskManager();
			if(taskManager != null)
				taskManager.onOwnMessagePosted(m);
		}
		
		/* We do not add the message to the boards it is posted to because the user should only see the message if it has been downloaded
		 * successfully. This helps the user to spot problems: If he does not see his own messages we can hope that he reports a bug */
		
		return m;
	}
	
	/** In one transaction: Without its attachments the message would be sent at once. */
	private void storeAndCommit(WoTOwnMessage message, List<OutgoingAttachment> attachments) {
		synchronized(message) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				message.storeWithoutCommit();
				int position = 0;
				for(OutgoingAttachment attachment : attachments) {
					attachment.initializeTransient(mFreetalk);
					attachment.setMessage(message, position++);
					attachment.storeWithoutCommit();
				}
				Persistent.checkedCommit(db, this);
			} catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(db, this, e);
			}
		}
		}
	}

	/** @param listener Called after a message with files which must be inserted was posted. */
	void setFilesToInsertListener(Runnable listener) {
		mFilesToInsertListener = listener;
	}

	/**
	 * @return The attachments whose files are not inserted yet, those of the oldest message first. Without messages which cannot be sent because one of
	 *     their files is missing.
	 */
	synchronized List<OutgoingAttachment> getAttachmentsToInsert() {
		final List<OutgoingAttachment> result = new ArrayList<OutgoingAttachment>();
		final Set<String> impossibleMessages = new HashSet<String>();
		for(OutgoingAttachment attachment : getOutgoingAttachments()) {
			final OwnMessage message = attachment.getMessage();
			if(message == null || message.wasInserted()) // See checkOutgoingAttachments()
				continue;
			if(attachment.isFileMissing())
				impossibleMessages.add(message.getID());
			else if(!attachment.wasInserted())
				result.add(attachment);
		}
		result.removeIf(attachment -> impossibleMessages.contains(attachment.getMessage().getID()));
		result.sort(Comparator.comparing((OutgoingAttachment attachment) -> attachment.getMessage().getDate())
			.thenComparing(attachment -> attachment.getMessage().getID()).thenComparing(OutgoingAttachment::getPosition));
		return result;
	}

	private List<OutgoingAttachment> getOutgoingAttachments() {
		final Query query = db.query();
		query.constrain(OutgoingAttachment.class);
		final List<OutgoingAttachment> result = new ArrayList<OutgoingAttachment>();
		for(OutgoingAttachment attachment : new Persistent.InitializingObjectSet<OutgoingAttachment>(mFreetalk, query))
			result.add(attachment);
		return result;
	}

	/** @return True if the given one of the {@link plugins.Freetalk.AttachmentFiles} belongs to a message which waits for its insert. */
	public synchronized boolean isAttachedFile(String storedFile) {
		return getOutgoingAttachment(storedFile) != null;
	}

	/** @return The attachment whose content is in the given one of the {@link plugins.Freetalk.AttachmentFiles}. Null if there is none. */
	private OutgoingAttachment getOutgoingAttachment(String storedFile) {
		final Query query = db.query();
		query.constrain(OutgoingAttachment.class);
		query.descend("mStoredFile").constrain(storedFile);
		final ObjectSet<OutgoingAttachment> result = new Persistent.InitializingObjectSet<OutgoingAttachment>(mFreetalk, query);
		return result.hasNext() ? result.next() : null;
	}

	/**
	 * Must be called when an attached file was inserted. Deletes our copy of it.
	 *
	 * If the node is killed before the URI is stored, the file is inserted again, which results in the same URI. If it is killed before the copy is
	 * deleted, {@link #checkOutgoingAttachments(Set)} does that.
	 *
	 * @param storedFile See {@link OutgoingAttachment#getStoredFile()}.
	 * @return The ID of the message if this was its last file, so it can be sent now. Null if it waits for other files, or if it was deleted.
	 */
	public synchronized String onAttachedFileInserted(String storedFile, FreenetURI uri) {
		final OutgoingAttachment attachment = getOutgoingAttachment(storedFile);
		String completeMessage = null;
		if(attachment != null && !attachment.wasInserted()) {
			final OwnMessage message = attachment.getMessage();
			synchronized(message) {
			synchronized(Persistent.transactionLock(db)) {
				try {
					attachment.markAsInserted(uri);
					attachment.storeWithoutCommit();

					boolean isComplete = true;
					for(OutgoingAttachment other : message.getOutgoingAttachments())
						isComplete &= other.wasInserted();
					if(isComplete) {
						message.publishAttachments();
						completeMessage = message.getID();
					}
					Persistent.checkedCommit(db, this);
				} catch(RuntimeException e) {
					Persistent.checkedRollbackAndThrow(db, this, e);
				}
			}
			}
		}
		mFreetalk.getAttachmentFiles().delete(storedFile);
		return completeMessage;
	}

	/** Must be called if an attached file cannot be inserted because something else deleted or changed our copy of it. */
	void onAttachedFileMissing(String storedFile) {
		Logger.error(this, "Cannot send a message because an attached file is missing: " + storedFile);
		changeOutgoingAttachment(storedFile, attachment -> attachment.setFileMissing(true));
	}

	/** Must be called if the insert of an attached file failed. The outbox shows the reason. */
	void onAttachedFileInsertFailed(String storedFile, InsertExceptionMode reason) {
		changeOutgoingAttachment(storedFile, attachment -> attachment.setInsertError(reason));
	}

	/** Does nothing if the message was deleted. */
	private synchronized void changeOutgoingAttachment(String storedFile, Consumer<OutgoingAttachment> change) {
		final OutgoingAttachment attachment = getOutgoingAttachment(storedFile);
		if(attachment == null || attachment.wasInserted())
			return;
		synchronized(Persistent.transactionLock(db)) {
			try {
				change.accept(attachment);
				attachment.storeWithoutCommit();
				Persistent.checkedCommit(db, this);
			} catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(db, this, e);
			}
		}
	}

	/**
	 * Must be called at each startup, before files are inserted, and after messages were restored: Repairs what remained if the node was killed.
	 * <ul>
	 * <li>A message whose file is missing is kept, but it cannot be sent. The user has to decide.</li>
	 * <li>Version 0.5 and older do not know the attachments. If it was used meanwhile, it sent the message without them, or the user deleted it.</li>
	 * <li>Files without a message are deleted.</li>
	 * </ul>
	 *
	 * @param filesToKeep Files of messages which will be restored later, see {@link WoTUserData#getAttachedFiles()}.
	 */
	public synchronized void checkOutgoingAttachments(Set<String> filesToKeep) {
		final AttachmentFiles files = mFreetalk.getAttachmentFiles();
		final Set<String> neededFiles = new HashSet<String>(filesToKeep);

		for(OutgoingAttachment attachment : getOutgoingAttachments()) {
			final OwnMessage message = attachment.getMessage();
			final boolean isObsolete = message == null || message.wasInserted();
			if(!isObsolete && attachment.wasInserted())
				continue;
			final boolean isMissing = !isObsolete && files.getSize(attachment.getStoredFile()) != attachment.getSize();

			if(isObsolete)
				Logger.warning(this, "Deleting an attachment of a message which was sent without it, or deleted, by an older version: " + message);
			else {
				neededFiles.add(attachment.getStoredFile());
				if(isMissing == attachment.isFileMissing())
					continue;
				Logger.error(this, isMissing ? "Cannot send a message because an attached file is missing: " + message
					: "An attached file which was missing exists again: " + message);
			}
			synchronized(Persistent.transactionLock(db)) {
				try {
					if(isObsolete)
						attachment.deleteWithoutCommit();
					else {
						attachment.setFileMissing(isMissing);
						attachment.storeWithoutCommit();
					}
					Persistent.checkedCommit(db, this);
				} catch(RuntimeException e) {
					Persistent.checkedRollbackAndThrow(db, this, e);
				}
			}
		}

		files.deleteAllExcept(neededFiles);
	}

	/**
	 * Also tells the {@link WoTNewMessageListFetcher} about the inserted list: Own messages are only shown once their message list has
	 * been fetched back by the subscription to the author's message lists, so it must not miss the new edition.
	 */
	@Override
	public synchronized void onMessageListInsertSucceeded(FreenetURI uri) throws NoSuchMessageListException {
		super.onMessageListInsertSucceeded(uri);
		
		final WoTNewMessageListFetcher fetcher = mFreetalk != null ? mFreetalk.getNewMessageListFetcher() : null;
		if(fetcher != null)
			fetcher.onOwnMessageListInserted(getOwnMessageList(MessageListID.construct(uri).toString()).getAuthor().getID());
	}
	
	/**
	 * Also tells the {@link WoTNewMessageListFetcher} the message lists which the message references, in the URI of its parent message
	 * and of its thread: An author who does not publish the index of its latest message list in WoT, and whose first lists are not
	 * available anymore, cannot be found by a lookup from index 0, but a reply to one of its messages tells where its lists are.
	 * The fetcher only queues them: It takes its own lock before the one of the message manager, which is held here.
	 */
	@Override
	public synchronized void onMessageReceived(Message message) {
		final ArrayList<FreenetURI> referencedLists = new ArrayList<FreenetURI>(2);
		try {
			referencedLists.add(message.getParentURI().getFreenetURI());
		} catch(NoSuchMessageException e) { } // A thread
		try {
			referencedLists.add(message.getThreadURI().getFreenetURI());
		} catch(NoSuchMessageException e) { } // A thread

		super.onMessageReceived(message);

		final WoTNewMessageListFetcher fetcher = mFreetalk != null ? mFreetalk.getNewMessageListFetcher() : null;
		if(fetcher == null)
			return;
		final String replierID = MessageID.construct(message.getID()).getAuthorID().toString();
		for(FreenetURI uri : referencedLists) {
			final long index = WoTMessageList.getIndexFromSSK(uri);
			if(index < 0)
				continue;
			final String authorID = IdentityID.constructFromURI(uri).toString();
			if(!authorID.equals(replierID)) // The lists of the replier are fetched already, or will be
				fetcher.onMessageListReferenced(authorID, index);
		}
	}

	@Override
	public synchronized void onMessageListInsertFailed(FreenetURI uri,boolean collision) throws NoSuchMessageListException {
		synchronized(Persistent.transactionLock(db)) {
			try {
				WoTOwnMessageList list = (WoTOwnMessageList)getOwnMessageList(MessageListID.construct(uri).toString());
				list.cancelInsert();
				
				if(collision)
					list.incrementInsertIndex();
				
				Persistent.checkedCommit(db, this);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollback(db, this, e);
			}
		}
	}

	@Override public synchronized void onMessageListFetchFailed(
			Identity author, FreenetURI uri, FetchFailedMarker.Reason reason) {
		
		WoTMessageList ghostList = new WoTMessageList(mFreetalk, author, uri);
		ghostList.initializeTransient(mFreetalk);
		MessageList.MessageListFetchFailedMarker marker;
		
			try {
				getMessageList(ghostList.getID());
				
				long oldestIndex = -1; 
				long newestIndex = -1;
				
				try {
					oldestIndex = getUnavailableOldMessageListIndex(author);
					newestIndex = getUnavailableNewMessageListIndex(author);
				} catch(Exception e) {
					Logger.error(this, "Getting indices failed", e);
				}
				
				// TODO: Optimization: Remove the above debug code once the following exception doesn't happen anymore
				
				Logger.error(this, "Download failed of a MessageList which we already have (oldest available index: " +
						oldestIndex + "; newest available index: " + newestIndex + "):" + ghostList.getURI());
				return;
			}
			catch(NoSuchMessageListException e1) {
				try {
					marker = getMessageListFetchFailedMarker(ghostList.getID());
				} catch(NoSuchFetchFailedMarkerException e) {
					marker = null;
				}
			}
			
			// It's not possible to keep the synchronization order of message lists to synchronize BEFORE synchronizing on Persistent.transactionLock(db) some places so we 
			// do not synchronize here.
			// And in this function we don't need to synchronize on it anyway because it is not known to anything which might modify it anyway.
			// In general, due to those issues the functions which modify message lists just use the message manager as synchronization object.
			//synchronized(ghostList) {
			synchronized(Persistent.transactionLock(db)) {
				try {
					Date date = CurrentTimeUTC.get();
					Date dateOfNextRetry;
					
					ghostList.storeWithoutCommit();
					
					final IdentityStatistics stats = getOrCreateIdentityStatistics(author);
					stats.onMessageListFetched(ghostList);
					stats.storeWithoutCommit();
					
					if(marker == null) {
						dateOfNextRetry = calculateDateOfNextMessageListFetchRetry(reason, date, 0);
						marker = new MessageList.MessageListFetchFailedMarker(ghostList, reason, date, dateOfNextRetry);
						marker.initializeTransient(mFreetalk);
					} else  {
						marker.setReason(reason);
						marker.incrementNumberOfRetries();
						dateOfNextRetry = calculateDateOfNextMessageListFetchRetry(reason, date, marker.getNumberOfRetries());
						marker.setDate(date);
						marker.setDateOfNextRetry(dateOfNextRetry);
					}
				
					// marker.setAllowRetryNow(false); // setDateOfNextRetry does this for us
					marker.storeWithoutCommit();
					
					Logger.normal(this, "Marked MessageList as download failed with reason " + reason + " ("
							+ (marker.isLost() ? "lost, not retried anymore" : "next retry is at " + dateOfNextRetry)
							+ ", number of retries: " + marker.getNumberOfRetries() + "): "
							+  ghostList);
					
					Persistent.checkedCommit(db, this);
				}
				catch(Exception ex) {
					Persistent.checkedRollback(db, this, ex);
				}
			}
			//}
	}
	
	public synchronized void onOwnMessageInserted(String id, FreenetURI freenetURI) throws NoSuchMessageException {
		WoTOwnMessage message = (WoTOwnMessage) getOwnMessage(id);
		synchronized(message) {
		synchronized(Persistent.transactionLock(db)) {
			try {
				message.markAsInserted(freenetURI);
				addMessageToMessageList(message);
				Persistent.checkedCommit(db, this);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(db, this, e);
			}
		}
		}
	}
	
	/**
	 * You have to synchronize on this MessageManager and on Persistent.transactionLock(db) when using this function.
	 */
	private void addMessageToMessageList(WoTOwnMessage message) {
		Query query = db.query();
		query.constrain(WoTOwnMessageList.class);
		query.descend("mAuthor").constrain(message.getAuthor()).identity();
		query.descend("mWasInserted").constrain(false);
		query.descend("mIsBeingInserted").constrain(false);
		
		for(WoTOwnMessageList list : new Persistent.InitializingObjectSet<WoTOwnMessageList>(mFreetalk, query)) {
			try {
				synchronized(list) {
				list.addMessage(message);
				list.storeWithoutCommit();
				}
				if(logDEBUG) Logger.debug(this, "Added own message " + message + " to list " + list);
				return;
			}
			catch(RuntimeException e) {
				/* The list is full. */
				if(logDEBUG) Logger.debug(this, "Not adding message " + message.getID() + " to message list " + list.getID(), e);
			}
		}
		
		WoTOwnIdentity author = (WoTOwnIdentity)message.getAuthor();
		WoTOwnMessageList list = new WoTOwnMessageList(author, getFreeOwnMessageListIndex(author));
		list.initializeTransient(mFreetalk);
		
		// TODO: Optimization: This is debug code which was added on 2011-02-13 for preventing DuplicateMessageListException, it can be removed after some months if they do not happen.
		try {
			final MessageList existingList = mFreetalk.getMessageManager().getOwnMessageList(list.getID());
			throw new RuntimeException("getFreeOwnMessageListIndex reported non-free index, taken by: " + existingList);
		} catch(NoSuchMessageListException e) {}
		
		list.addMessage(message);
		list.storeWithoutCommit();
		if(logDEBUG) Logger.debug(this, "Found no list with free space, created the new list " + list.getID() + " for own message " + message.getID());
	}

	/** @return The {@link WoTOwnMessage}s of all authors which have not been inserted yet. */
	public synchronized ObjectSet<WoTOwnMessage> getNotInsertedOwnMessages() {
		final Query query = db.query();
		query.constrain(WoTOwnMessage.class);
		query.descend("mFreenetURI").constrain(null).identity();
		return new Persistent.InitializingObjectSet<WoTOwnMessage>(mFreetalk, query);
	}

	/** @return The {@link #getNotInsertedOwnMessages()} which do not wait for the insert of attached files. */
	synchronized List<WoTOwnMessage> getMessagesToInsert() {
		final Set<String> waitingMessages = new HashSet<String>();
		for(OutgoingAttachment attachment : getOutgoingAttachments()) {
			final OwnMessage message = attachment.getMessage();
			if(message != null)
				waitingMessages.add(message.getID());
		}
		final List<WoTOwnMessage> result = new ArrayList<WoTOwnMessage>();
		for(WoTOwnMessage message : getNotInsertedOwnMessages()) {
			if(!waitingMessages.contains(message.getID()))
				result.add(message);
		}
		return result;
	}

	/**
	 * @return The {@link WoTOwnMessage}s of the given author which have not been inserted yet.
	 */
	public synchronized ObjectSet<WoTOwnMessage> getNotInsertedOwnMessages(final OwnIdentity author) {
		final Query query = db.query();
		query.constrain(WoTOwnMessage.class);
		query.descend("mFreenetURI").constrain(null).identity();
		query.descend("mAuthor").constrain(author).identity();
		return new Persistent.InitializingObjectSet<WoTOwnMessage>(mFreetalk, query);
	}

	/**
	 * Returns <code>OwnMessageList</code> objects which are marked as not inserted and not being inserted.
	 */
	public synchronized ObjectSet<WoTOwnMessageList> getNotInsertedOwnMessageLists() {
		Query query = db.query();
		query.constrain(WoTOwnMessageList.class);
		query.descend("mWasInserted").constrain(false);
		query.descend("mIsBeingInserted").constrain(false);
		return new Persistent.InitializingObjectSet<WoTOwnMessageList>(mFreetalk, query);
	}
	
	/**
	 * Called by the {@link WoTMessageListInserter} just before it inserts a list of {@link #getNotInsertedOwnMessageLists()}. Checks the
	 * index of the list against the one which WoT has, see {@link WoTIdentityManager#getMessageListIndexInWoT(String)}: If the database
	 * was lost, the list may have been created with a too low index, before WoT told its one. Nobody would see it there, so it is
	 * moved to the next free index.
	 * 
	 * @return False if the list must not be inserted yet, because the index which WoT has is not known.
	 */
	public synchronized boolean updateIndexBeforeInsert(final WoTOwnMessageList list) {
		final WoTOwnIdentity author = list.getAuthor();
		final Long indexInWoT = mFreetalk.getIdentityManager().getMessageListIndexInWoT(author.getID());
		if(indexInWoT == null)
			return false;
		
		// If the database contains the published list, it was not lost: A lower index is the one of a list whose insert was started
		// before and failed, while a later one succeeded. It keeps its index, its insert might have reached the network nevertheless.
		if(list.getIndex() > indexInWoT || getLatestInsertedOwnMessageListIndex(author) >= indexInWoT)
			return true;
		
		synchronized(Persistent.transactionLock(db)) {
			try {
				final long oldIndex = list.getIndex();
				list.incrementInsertIndex();
				Persistent.checkedCommit(db, this);
				Logger.normal(this, "Moved an own message list from index " + oldIndex + " to " + list.getID()
					+ ", the latest one published in WoT is " + indexInWoT);
			}
			catch(RuntimeException e) {
				Persistent.checkedRollbackAndThrow(db, this, e);
			}
		}
		return true;
	}
	
	public synchronized ObjectSet<WoTOwnMessageList> getBeingInsertedOwnMessageLists() {
		Query query = db.query();
		query.constrain(WoTOwnMessageList.class);
		query.descend("mWasInserted").constrain(false);
		query.descend("mIsBeingInserted").constrain(true);
		return new Persistent.InitializingObjectSet<WoTOwnMessageList>(mFreetalk, query);
	}

	/**
	 * Get the highest index of a not fetched message list of the given identity.
	 * 
	 * Notice that this uses a cached number from the IdentityStatistics object and it is possible that there are message lists with
	 * higher index numbers which HAVE been fetched already. This function is for being used in scheduling message list fetches so this is
	 * not a problem.
	 */
	public synchronized long getUnavailableNewMessageListIndex(Identity identity) {
		try {
			return getIdentityStatistics(identity).getIndexOfLatestAvailableMessageList() + 1;
		} catch(NoSuchObjectException e) {
			return 0;
		}
	}
	
	/**
	 * Get a hint for the highest index of a not fetched message list of the given identity.
	 * In the current implementation, this calls {@link getUnavailableNewMessageListIndex}, and for an own identity returns at least the
	 * index of its latest inserted message list and the one which it published in WoT.
	 * 
	 * Notice that this uses a cached number from the IdentityStatistics object and it is possible that there are message lists with
	 * higher index numbers which HAVE been fetched already. This function is for being used in scheduling message list fetches so this is
	 * not a problem.
	 */
	public synchronized long getNewMessageListIndexEditionHint(Identity identity) {
		// TODO: Implement storage of edition hints in message lists.
		final long unavailableIndex = getUnavailableNewMessageListIndex(identity);
		
		// The latest inserted own message list exists, so it is a better hint for an own identity than the index after the latest
		// fetched one: It might not have been fetched back yet. If the database was lost, only WoT knows its index.
		if(identity instanceof WoTOwnIdentity) {
			final Long indexInWoT = mFreetalk.getIdentityManager().getMessageListIndexInWoT(identity.getID());
			return Math.max(Math.max(unavailableIndex, getLatestInsertedOwnMessageListIndex((WoTOwnIdentity)identity)),
				indexInWoT != null ? indexInWoT : -1);
		}
		
		return unavailableIndex;
	}
	
	/**
	 * Returns the index of the latest {@link WoTOwnMessageList} of the given identity which was inserted successfully, or -1.
	 */
	public synchronized long getLatestInsertedOwnMessageListIndex(WoTOwnIdentity identity) {
		final Query q = db.query();
		q.constrain(WoTOwnMessageList.class);
		q.descend("mAuthor").constrain(identity).identity();
		q.descend("mWasInserted").constrain(true);
		q.descend("mIndex").orderDescending();
		final ObjectSet<WoTOwnMessageList> result = new Persistent.InitializingObjectSet<WoTOwnMessageList>(mFreetalk, q);
		
		return result.hasNext() ? result.next().getIndex() : -1;
	}


	/**
	 * Get a hint for the lowest index of a not fetched message list of the given identity.
	 * 
	 * Notice that this uses a cached number from the IdentityStatistics object and it is possible that there are message lists with
	 * lower index numbers which HAVE been fetched already. This function is for being used in scheduling message list fetches so this is
	 * not a problem.
	 * 
	 * The old message lists are the ones below the oldest fetched one. An identity without any fetched message list has none: Its
	 * first lists are new ones, which the {@link WoTNewMessageListFetcher} looks for from index 0. It returned 0 for it before (#117):
	 * The {@link WoTOldMessageListFetcher} fetched list 0 of every wanted identity which had not posted yet, the fetch failed with
	 * DataNotFound and stored a ghost list 0, so the new message lists were looked for from index 1, and the real list 0 was fetched
	 * only when the retry of the ghost list was due, up to {@link #MAXIMAL_MESSAGELIST_FETCH_RETRY_DELAY} later.
	 * 
	 * @throws NoSuchMessageListException If the identity has no old message list which is not fetched.
	 */
	public synchronized long getUnavailableOldMessageListIndex(Identity identity) throws NoSuchMessageListException {
		long unavailableIndex; 
		
		try {
			unavailableIndex = getIdentityStatistics(identity).getIndexOfOldestAvailableMessageList() - 1;
		} catch(NoSuchObjectException e) {
			// No statistics, or no fetched message list
			throw new NoSuchMessageListException("");
		}
		
		if(unavailableIndex < 0)
			throw new NoSuchMessageListException("");
		
		return unavailableIndex;
	}

	/**
	 * Get the next free index for an OwnMessageList. You have to synchronize on this MessageManager while creating an OwnMessageList, this
	 * function does not provide synchronization.
	 * It is always higher than the index which the author published in WoT, if WoT told it already since Freetalk started. If not, it
	 * may be too low: {@link #updateIndexBeforeInsert(WoTOwnMessageList)} checks it again.
	 */
	public long getFreeOwnMessageListIndex(final WoTOwnIdentity messageAuthor)  {
		// WoT still knows the index of our latest list if the database was lost, see case 1 below.
		final Long indexInWoT = mFreetalk.getIdentityManager().getMessageListIndexInWoT(messageAuthor.getID());
		final long minimalIndex = indexInWoT != null ? indexInWoT + 1 : 0;
		
		// We do not use IdentityStatistics since it does not guarantee to return the highest existing list, it just guarantees that
		// the index after the one which it has returned does not exist. We must of course not re-use own message list indices.
		final Query q = db.query();
		// We query for MessageList and not OwnMessageList because the user might have deleted his own messages or lost his database
		q.constrain(MessageList.class);
		q.descend("mAuthor").constrain(messageAuthor).identity();
		q.descend("mIndex").orderDescending(); // TODO: This is inefficient!
		final ObjectSet<MessageList> result = new Persistent.InitializingObjectSet<MessageList>(mFreetalk, q);
		
		// We must look for the latest message list which was not marked as fetch failed and return its index + 1
		// Further, if a list is marked as fetch failed but the reason is NOT data not found, we must return its index + 1; explanation:
		// There are 2 things which could go wrong here:
		// 1) We accidentally return the index of a list which was already inserted
		// 2) We accidentally consider an empty slot as filled already and return its index + 1
		// Case 1 is much worse: We do not ever want to insert a message list into an old slot which has fallen out of the network already
		// because that would result in nobody seeing the list.
		// Therefore, we bias towards case 2 which Freetalk should be able to handle well:
		// It is normal for content to fall out of the network, therefore the USK queue must be able to deal well with empty slots.
		
		for(final MessageList list : result) {
			FetchFailedMarker marker;
			
			if(!(list instanceof OwnMessageList)) {
				// If the list is no OwnMessageList, it might be a ghost list only for a data-not-found slot... we shall ignore
				// those lists in the computation, so we check whether there is a FetchFailedMarker
				try {
					marker = getMessageListFetchFailedMarker(list.getID());
				} catch(NoSuchFetchFailedMarkerException e) {
					marker = null;
				}
			} else {
				// The list is an OwnMessageList, we MUST NOT check for a FetchFailedMarker: We ignore DataNotFound non-own MessageLists when
				// returning a free slot index, so both an OwnMessageList and a MessageList with DNF FetchFailedMarker might exist at once
				// for the same index. If we DID take its FetchFailedMarker into consideration, the index would be returned by this function
				// even though an OwnMessageList exists for that index already.
				marker = null;
			}
			
			if(marker == null || marker.getReason() != FetchFailedMarker.Reason.DataNotFound)
				return Math.max(list.getIndex() + 1, minimalIndex);
		}
		
		// There are no message lists or all are marked as DNF => Slot 0 must be free, unless WoT knows a later list.
		return minimalIndex;
	}
	
	/**
	 * Stores a rating of the message, whose trust change is sent to WoT in the background, see {@link WoTMessageRating} and
	 * {@link #sendPendingTrustChanges(TrustSetter)}: Does not wait for WoT.
	 *
	 * The trust value to set in WoT is the one of the pending trust change of the rater and the author of the message, if any, else
	 * the current one, plus the value of the rating. A pending trust change of the pair is replaced by the new one, which includes it:
	 * So two ratings of the same author by the same rater add up even if the first was not sent yet.
	 * The current trust comes from the snapshot or the cache of the {@link WoTIdentityManager}, see
	 * {@link WoTIdentityManager#getTrustWithoutFCP(WoTOwnIdentity, WoTIdentity)}. If they do not know it, it is fetched in the
	 * background, see {@link #fetchTrustLater(WoTOwnIdentity, WoTIdentity, int)}, and the user must try again.
	 *
	 * @throws IllegalArgumentException If the rater has rated the message already, or if the new trust value would exceed the limit of
	 *     +/- 100.
	 * @throws NotFetchedFromWoTYetException If the current trust is not known yet. Nothing is stored then.
	 */
	public WoTMessageRating rateMessage(final WoTOwnIdentity rater, final WoTMessage message, final byte value) throws Exception {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final WoTIdentity author = (WoTIdentity)message.getAuthor();

		for(int attempt = 1; ; ++attempt) {
			synchronized(identityManager) {
			synchronized(this) {
				// We do not have to re-query the rater/message because MessageRating.storeWithoutCommit throws if they are not stored anymore

				try {
					getMessageRating(rater, message);
					throw new IllegalArgumentException("The message was already rated");
				} catch(NoSuchMessageRatingException e) {}

				final WoTMessageRating pending = getRatingWithPendingTrustChange(rater, author);
				final Byte trust = getTrustAfterPendingChange(rater, author, pending);
				if(trust != null) {
					final int newTrust = trust + value;
					WoTMessageRating.checkTrustValue(newTrust);

					final WoTMessageRating rating = new WoTMessageRating(rater, message, value, (byte)newTrust);
					rating.initializeTransient(mFreetalk);
					synchronized(Persistent.transactionLock(db)) {
						try {
							if(pending != null)
								pending.clearTrustChangeWithoutCommit(); // The new trust change includes it.
							rating.storeWithoutCommit();
							Persistent.checkedCommit(db, this);
						} catch(RuntimeException e) {
							Persistent.checkedRollbackAndThrow(db, this, e);
						}
					}
					if(logDEBUG) Logger.debug(this, "Stored rating " + rating);

					scheduleTrustChangeSending();
					return rating;
				}
			}
			}

			fetchTrustLater(rater, author, attempt);
		}
	}

	/**
	 * Stores a rating again which was lost with the database, see {@link WoTUserData}. Its trust change is only sent to WoT if that was still
	 * pending: It is an absolute value, so it does not matter if WoT got it already. Does nothing if the message has a rating by the rater.
	 *
	 * @param trustToSet The value of the pending trust change. Null if none is pending.
	 * @throws NoSuchMessageException If the message was not downloaded again yet.
	 */
	void restoreRating(final WoTOwnIdentity rater, final String messageID, final byte value, final Byte trustToSet, final boolean isDeleted)
			throws NoSuchMessageException {

		synchronized(mFreetalk.getIdentityManager()) {
		synchronized(this) {
			final Message message = get(messageID);
			for(final MessageRating rating : getAllMessageRatings(message)) {
				if(rating.getRater() == rater)
					return;
			}

			// The user may have rated another message of the author since the database was lost: That trust change is the newer one.
			final boolean isPending = trustToSet != null
				&& getRatingWithPendingTrustChange(rater, (WoTIdentity)message.getAuthor()) == null;
			if(isDeleted && !isPending)
				return;

			final WoTMessageRating rating = new WoTMessageRating(rater, (WoTMessage)message, value, isPending ? trustToSet : 0);
			rating.initializeTransient(mFreetalk);
			synchronized(Persistent.transactionLock(db)) {
				try {
					rating.storeWithoutCommit();
					if(isDeleted)
						rating.markAsDeletedWithoutCommit(trustToSet);
					else if(!isPending)
						rating.clearTrustChangeWithoutCommit();
					Persistent.checkedCommit(db, this);
				} catch(RuntimeException e) {
					Persistent.checkedRollbackAndThrow(db, this, e);
				}
			}
			if(isPending)
				scheduleTrustChangeSending();
		}
		}
	}

	/** Stores a message which was created by {@link WoTOwnMessage#restore}, and which {@link WoTMessageInserter} then sends. */
	synchronized void restoreMessage(final WoTOwnMessage message, final List<OutgoingAttachment> attachments) {
		message.initializeTransient(mFreetalk);
		storeAndCommit(message, attachments);
	}

	/**
	 * After the database was replaced by an older copy: Deletes the messages which were not sent when the copy was made, but which were sent
	 * or deleted by the user since then. Must be called before the {@link WoTMessageInserter} is started.
	 *
	 * @param unsentMessageIDs The messages which must still be sent.
	 */
	synchronized void deleteUnsentMessagesExcept(final Set<String> unsentMessageIDs) {
		for(final WoTOwnMessage message : getNotInsertedOwnMessages()) {
			if(!unsentMessageIDs.contains(message.getID())) {
				Logger.normal(this, "Not sending a message of the copy of the database again: " + message.getID());
				deleteMessage(message);
			}
		}
	}

	/**
	 * This function is not synchronized to allow calls to it when only having locked a {@link Board} and not the whole MessageManager.
	 *
	 * Does not return a rating which the user removed, even if it is still stored because its trust change was not sent to WoT yet,
	 * see {@link WoTMessageRating#isDeleted()}.
	 */
	@Override public WoTMessageRating getMessageRating(
			final OwnIdentity rater, final Message message) throws NoSuchMessageRatingException {

		if(!(rater instanceof WoTOwnIdentity))
			throw new IllegalArgumentException("No WoT identity: " + rater);

		if(!(message instanceof WoTMessage))
			throw new IllegalArgumentException("No WoT message: " + message);

		final Query query = db.query();
		query.constrain(WoTMessageRating.class);
		query.descend("mRater").constrain(rater).identity();
		query.descend("mMessage").constrain(message).identity();

		// Filtered here, not by the query: The ratings stored by 0.1-RC5 and older do not have the field.
		WoTMessageRating result = null;
		for(final WoTMessageRating rating : new Persistent.InitializingObjectSet<WoTMessageRating>(mFreetalk, query)) {
			if(rating.isDeleted())
				continue;
			if(result != null)
				throw new DuplicateElementException("Duplicate rating from " + rater + " of " + message);
			result = rating;
		}

		if(result == null)
			throw new NoSuchMessageRatingException();
		return result;
	}

	/**
	 * Gets all ratings of the message, also those which the user removed but which are still stored because their trust change was not
	 * sent to WoT yet.
	 */
	@Override public ObjectSet<WoTMessageRating> getAllMessageRatings(final Message message) {
		final Query query = db.query();
		query.constrain(WoTMessageRating.class);
		query.descend("mMessage").constrain(message).identity();
		return new Persistent.InitializingObjectSet<WoTMessageRating>(mFreetalk, query);
	}

	/**
	 * Gets all ratings by the rater, also those which the user removed but which are still stored because their trust change was not
	 * sent to WoT yet.
	 */
	@Override public ObjectSet<? extends MessageRating> getAllMessageRatingsBy(OwnIdentity rater) {
		final Query query = db.query();
		query.constrain(WoTMessageRating.class);
		query.descend("mRater").constrain(rater).identity();
		return new Persistent.InitializingObjectSet<WoTMessageRating>(mFreetalk, query);
	}

	/**
	 * Gets the rating by the rater of a message of the author which has a pending trust change, see {@link WoTMessageRating}.
	 * You must synchronize on this message manager when using this function.
	 *
	 * @return The rating, or null if no trust change of the pair is pending.
	 */
	private WoTMessageRating getRatingWithPendingTrustChange(final WoTOwnIdentity rater, final WoTIdentity author) {
		final Query query = db.query();
		query.constrain(WoTMessageRating.class);
		query.descend("mRater").constrain(rater).identity();
		query.descend("mMessageAuthor").constrain(author).identity();

		// Filtered here, not by the query: The ratings stored by 0.1-RC5 and older do not have the field.
		WoTMessageRating result = null;
		for(final WoTMessageRating rating : new Persistent.InitializingObjectSet<WoTMessageRating>(mFreetalk, query)) {
			if(!rating.isTrustChangePending())
				continue;
			if(result != null)
				throw new DuplicateElementException("Two pending trust changes of " + author + " by " + rater);
			result = rating;
		}
		return result;
	}

	/**
	 * Gets the trust value which the rater will have for the author in WoT once the pending trust change of the pair, if any, is sent:
	 * its value, else the current trust from {@link WoTIdentityManager#getTrustWithoutFCP(WoTOwnIdentity, WoTIdentity)}, 0 if the
	 * rater does not trust the author. Sends no FCP message.
	 * You must synchronize on this message manager when using this function.
	 *
	 * @param pending The result of {@link #getRatingWithPendingTrustChange(WoTOwnIdentity, WoTIdentity)}.
	 * @return The trust value, or null if it is not known without asking WoT, see
	 *     {@link #fetchTrustLater(WoTOwnIdentity, WoTIdentity, int)}.
	 */
	private Byte getTrustAfterPendingChange(final WoTOwnIdentity rater, final WoTIdentity author, final WoTMessageRating pending) {
		if(pending != null)
			return pending.getTrustToSet();

		try {
			return mFreetalk.getIdentityManager().getTrustWithoutFCP(rater, author);
		} catch(NotTrustedException e) {
			return 0;
		}
	}

	/**
	 * Makes the {@link WoTIdentityManager} fetch the trust of the author by the rater from WoT in the background, so its cache knows it
	 * at a next attempt of {@link #getTrustAfterPendingChange(WoTOwnIdentity, WoTIdentity, WoTMessageRating)}. Does not wait for WoT.
	 *
	 * @param attempt How many times the caller tried already. The cache may have got the trust meanwhile, so the caller tries again
	 *     if this returns. It may have lost it again, if a trust was set meanwhile.
	 * @throws NotFetchedFromWoTYetException If the trust is being fetched: The user must try again later.
	 * @throws Exception If the caller tried too many times.
	 */
	private void fetchTrustLater(final WoTOwnIdentity rater, final WoTIdentity author, final int attempt) throws Exception {
		if(attempt > 3)
			throw new Exception("Getting the trust of " + author + " by " + rater + " failed " + attempt + " times.");

		try {
			mFreetalk.getIdentityManager().getTrust(rater, author);
		} catch(NotTrustedException e) {
			// Known
		}
	}

	private void deleteMessageRating(final MessageRating rating, boolean undoTrustChange) {
		if(!(rating instanceof WoTMessageRating))
			throw new IllegalArgumentException("No WoT rating: " + rating);

		final WoTMessageRating realRating = (WoTMessageRating)rating;

		if(undoTrustChange) {
			try {
				markRatingAsDeleted(realRating);
			} catch(RuntimeException e) {
				throw e;
			} catch(Exception e) {
				throw new RuntimeException(e);
			}
			return;
		}

		synchronized(this) {
			realRating.initializeTransient(mFreetalk);
			synchronized(Persistent.transactionLock(db)) {
				try {
					if(realRating.isTrustChangePending())
						Logger.warning(this, "Deleting a rating whose trust change was not sent to WoT yet, it is dropped: " + realRating);
					if(logDEBUG) Logger.debug(this, "Deleting rating " + realRating);
					realRating.deleteWithoutCommit();
					Persistent.checkedCommit(db, this);
				} catch(RuntimeException e) {
					Persistent.checkedRollbackAndThrow(db, this, e);
				}
			}
		}
	}

	/**
	 * Marks the rating as removed, with the trust change which reverts it, see {@link WoTMessageRating}: It is deleted once the trust
	 * change was sent to WoT, in the background. Like {@link #rateMessage(WoTOwnIdentity, WoTMessage, byte)}, the new trust value is
	 * computed from the pending trust change of the rater and author, if any, else from the current trust: It throws
	 * {@link NotFetchedFromWoTYetException} if the current trust is not known yet.
	 *
	 * @throws IllegalArgumentException If the new trust value would exceed the limit of +/- 100, which happens if the trust was changed
	 *     in WoT since the rating.
	 */
	private void markRatingAsDeleted(final WoTMessageRating rating) throws Exception {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final WoTOwnIdentity rater;
		final WoTIdentity author;
		synchronized(this) {
			rating.initializeTransient(mFreetalk);
			rater = (WoTOwnIdentity)rating.getRater();
			author = (WoTIdentity)rating.getMessageAuthor();
		}

		for(int attempt = 1; ; ++attempt) {
			synchronized(identityManager) {
			synchronized(this) {
				if(!db.isStored(rating) || rating.isDeleted()) {
					if(logDEBUG) Logger.debug(this, "Rating was removed already: " + rating);
					return;
				}

				final WoTMessageRating pending = getRatingWithPendingTrustChange(rater, author);
				final Byte trust = getTrustAfterPendingChange(rater, author, pending);
				if(trust != null) {
					final int newTrust = trust - rating.getValue();
					WoTMessageRating.checkTrustValue(newTrust);

					synchronized(Persistent.transactionLock(db)) {
						try {
							if(pending != null && pending != rating)
								pending.clearTrustChangeWithoutCommit(); // The new trust change includes it.
							rating.markAsDeletedWithoutCommit((byte)newTrust);
							Persistent.checkedCommit(db, this);
						} catch(RuntimeException e) {
							Persistent.checkedRollbackAndThrow(db, this, e);
						}
					}
					if(logDEBUG) Logger.debug(this, "Marked rating as removed: " + rating);

					scheduleTrustChangeSending();
					return;
				}
			}
			}

			fetchTrustLater(rater, author, attempt);
		}
	}

	/**
	 * Deletes the rating at once. If its trust change was not sent to WoT yet, it is dropped: This is only used when the rater or the
	 * author of the message is deleted, then all ratings of the pair are deleted, including those whose effect the pending trust
	 * change includes.
	 */
	@Override
	public void deleteMessageRatingWithoutRevertingEffect(MessageRating rating) {
		deleteMessageRating(rating, false);
	}

	/**
	 * Marks the rating as removed, see {@link #markRatingAsDeleted(WoTMessageRating)}: Does not wait for WoT.
	 */
	@Override
	public void deleteMessageRatingAndRevertEffect(MessageRating rating) {
		deleteMessageRating(rating, true);
	}

	/**
	 * Sends a trust value to WoT. An interface so unit tests can replace WoT, see
	 * {@link WoTMessageManager#sendPendingTrustChanges(TrustSetter)}.
	 */
	interface TrustSetter {
		/**
		 * Sends the trust value, without waiting for WoT.
		 *
		 * @return Completes when WoT has set it. Fails if WoT failed, see
		 *     {@link WoTIdentityManager#setTrust(OwnIdentity, Identity, byte, String)}.
		 */
		CompletableFuture<Void> setTrust(WoTOwnIdentity truster, WoTIdentity trustee, byte trust);
	}

	/** Sends the trust values of the ratings to WoT, see {@link #sendPendingTrustChanges(TrustSetter)}. */
	private final TrustSetter mWoTTrustSetter = new TrustSetter() {
		@Override public CompletableFuture<Void> setTrust(WoTOwnIdentity truster, WoTIdentity trustee, byte trust) {
			return mFreetalk.getIdentityManager().setTrust(truster, trustee, trust, TRUST_COMMENT);
		}
	};

	/**
	 * Runs the steps of {@link #sendPendingTrustChanges(TrustSetter)} after WoT replied, on the ticker of the message manager, not in
	 * the thread of fred which delivered the reply. Unit tests run them at once.
	 */
	private final Executor mTrustChangeExecutor = new Executor() {
		@Override public void execute(final Runnable command) {
			if(mTicker != null)
				mTicker.queueTimedJob(command, TRUST_CHANGE_SENDER_NAME, 0, false, false);
			else
				command.run();
		}
	};

	/**
	 * Sends the pending trust changes of the ratings to WoT, see {@link WoTMessageRating}, and clears them. One after the other: each
	 * is sent when WoT replied to the previous one. Does not wait for WoT and holds no lock of Freetalk while WoT handles a trust change:
	 * It takes the lock of this message manager and the transaction lock only to read the ratings, and after WoT replied, to clear the
	 * trust change, if it was not replaced meanwhile by the one of a newer rating or removal of a rating of the same pair. That one is
	 * sent next, and since the values are absolute, they are applied in the right order.
	 *
	 * A trust change which failed stays pending: It is sent again later, which does not apply it twice since its value is absolute,
	 * also if WoT applied the first one after it failed. If WoT does not know the rater or the author anymore, the trust change is
	 * dropped.
	 *
	 * The caller must not hold any lock. Must not run twice at a time, see {@link #mTrustChangeSender}: Unit tests call it directly.
	 *
	 * @return Completes with true if all pending trust changes were sent, false if some must be sent again later. At once if the
	 *     {@link TrustSetter} completes at once.
	 */
	CompletableFuture<Boolean> sendPendingTrustChanges(final TrustSetter setter) {
		final ArrayList<WoTMessageRating> pending = new ArrayList<WoTMessageRating>();
		synchronized(this) {
			final Query query = db.query();
			query.constrain(WoTMessageRating.class);
			// Filtered here, not by the query: The ratings stored by 0.1-RC5 and older do not have the field.
			for(final WoTMessageRating rating : new Persistent.InitializingObjectSet<WoTMessageRating>(mFreetalk, query)) {
				if(rating.isTrustChangePending())
					pending.add(rating);
			}
		}

		if(logDEBUG) Logger.debug(this, "Sending " + pending.size() + " pending trust changes to WoT...");

		final AtomicBoolean allSent = new AtomicBoolean(true);
		CompletableFuture<Boolean> chain = CompletableFuture.completedFuture(true);
		for(final WoTMessageRating rating : pending) {
			chain = chain.thenCompose(sendNext -> sendNext ? sendPendingTrustChange(setter, rating, allSent)
				: CompletableFuture.completedFuture(false));
		}
		return chain.thenApply(sendNext -> allSent.get());
	}

	/**
	 * Sends the pending trust change of the rating, see {@link #sendPendingTrustChanges(TrustSetter)}.
	 *
	 * @param allSent Set to false if the trust change must be sent again later.
	 * @return Completes with false if the next trust changes must not be sent now: WoT is busy or not loaded, they would fail too.
	 */
	private CompletableFuture<Boolean> sendPendingTrustChange(final TrustSetter setter, final WoTMessageRating rating,
			final AtomicBoolean allSent) {
		final WoTOwnIdentity rater;
		final WoTIdentity author;
		final byte trust;
		synchronized(this) {
			if(!db.isStored(rating) || !rating.isTrustChangePending())
				return CompletableFuture.completedFuture(true); // Replaced by the trust change of a newer rating or removal of a rating of the pair.
			rater = (WoTOwnIdentity)rating.getRater();
			author = (WoTIdentity)rating.getMessageAuthor();
			trust = rating.getTrustToSet();
		}

		CompletableFuture<Void> sent;
		try {
			sent = setter.setTrust(rater, author, trust);
		} catch(RuntimeException e) {
			sent = new CompletableFuture<Void>();
			sent.completeExceptionally(e);
		}

		return sent.handleAsync((v, failure) -> {
			if(failure != null) {
				final Throwable e = WoTIdentityManager.unwrap(failure);
				if(e instanceof NoSuchIdentityException) {
					Logger.warning(this, "WoT does not know the rater or the author anymore, dropping the trust change of " + rating, e);
				} else if(e instanceof WoTBusyException) {
					// No stack trace: The identity manager logged the request which keeps WoT busy.
					Logger.warning(this, "WoT is busy, sending the trust change again later: " + rating);
					allSent.set(false);
					return false;
				} else if(e instanceof WoTDisconnectedException) {
					Logger.warning(this, "WoT did not reply to the trust change, sending it again later: " + rating, e);
					allSent.set(false);
					return false; // WoT is busy or not loaded: The other trust changes would fail too.
				} else {
					Logger.error(this, "Sending the trust change to WoT failed, sending it again later: " + rating, e);
					allSent.set(false);
					return true;
				}
			}

			synchronized(this) {
			synchronized(Persistent.transactionLock(db)) {
				try {
					// If it was replaced meanwhile, the new trust change is sent next.
					if(db.isStored(rating) && rating.isTrustChangePending() && rating.getTrustToSet() == trust) {
						rating.clearTrustChangeWithoutCommit();
						Persistent.checkedCommit(db, this);
						if(logDEBUG) Logger.debug(this, "Sent trust " + trust + " of " + rating);
					}
				} catch(RuntimeException e) {
					Persistent.checkedRollback(db, this, e);
					allSent.set(false);
				}
			}
			}
			return true;
		}, mTrustChangeExecutor);
	}

	/**
	 * Runs {@link #sendPendingTrustChanges(TrustSetter)} on the ticker of the message manager, see
	 * {@link #scheduleTrustChangeSending()}: When a rating is stored or removed, at startup for the trust changes which a previous
	 * run did not send, and again after a failure, with a delay which doubles from {@link #MINIMAL_TRUST_CHANGE_RETRY_DELAY} to
	 * {@link #MAXIMAL_TRUST_CHANGE_RETRY_DELAY}. Does not wait for WoT: A run is finished when WoT replied to its trust changes, see
	 * {@link #finishTrustChangeSending(boolean)}.
	 */
	private final PrioRunnable mTrustChangeSender = new PrioRunnable() {
		@Override public int getPriority() {
			return NativeThread.NORM_PRIORITY;
		}

		@Override public void run() {
			if(!mTrustChangeSenderGuard.tryStart())
				return; // The running one will run again.

			CompletableFuture<Boolean> sending;
			try {
				sending = sendPendingTrustChanges(mWoTTrustSetter);
			} catch(RuntimeException e) {
				Logger.error(WoTMessageManager.this, "Sending the pending trust changes failed", e);
				sending = CompletableFuture.completedFuture(false);
			}
			sending.whenComplete((allSent, failure) -> {
				if(failure != null)
					Logger.error(WoTMessageManager.this, "Sending the pending trust changes failed", failure);
				finishTrustChangeSending(failure == null && allSent);
			});
		}
	};

	/** Ends a run of {@link #mTrustChangeSender}: Runs it again at once, or later if not all trust changes were sent. */
	private void finishTrustChangeSending(final boolean allSent) {
		if(mTrustChangeSenderGuard.finish()) {
			// A rating was stored or removed meanwhile.
			mTicker.queueTimedJob(mTrustChangeSender, TRUST_CHANGE_SENDER_NAME, 0, false, true);
		} else if(!allSent) {
			final long delay = mTrustChangeRetryDelay;
			mTrustChangeRetryDelay = Math.min(2 * mTrustChangeRetryDelay, MAXIMAL_TRUST_CHANGE_RETRY_DELAY);
			if(logDEBUG) Logger.debug(WoTMessageManager.this, "Sending trust changes again in " + delay/1000 + " seconds.");
			mTicker.queueTimedJob(mTrustChangeSender, TRUST_CHANGE_SENDER_NAME, delay, false, true);
		} else
			mTrustChangeRetryDelay = MINIMAL_TRUST_CHANGE_RETRY_DELAY;
	}

	/**
	 * Makes {@link #mTrustChangeSender} run at once, or again once it is finished if it is running.
	 * Takes no lock of Freetalk, only the one of the ticker for a moment, so it can be called while holding any lock.
	 */
	private void scheduleTrustChangeSending() {
		if(mTicker != null) // Unit tests call sendPendingTrustChanges() directly.
			mTicker.rescheduleTimedJob(mTrustChangeSender, TRUST_CHANGE_SENDER_NAME, 0);
	}

	/**
	 * Sends the pending trust changes at once instead of after the current retry delay: Called when WoT replied to all the requests
	 * which it did not reply to in time. Takes no lock of Freetalk.
	 */
	public void sendTrustChangesSoon() {
		scheduleTrustChangeSending();
	}

	/**
	 * Also sends the trust changes which were not sent before the last shutdown, see {@link #sendPendingTrustChanges(TrustSetter)}.
	 */
	@Override public void start() {
		super.start();
		scheduleTrustChangeSending();
	}

}
