/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import freenet.keys.FreenetURI;
import freenet.node.FSParseException;
import freenet.node.PrioRunnable;
import freenet.support.Base64;
import freenet.support.Executor;
import freenet.support.HexUtil;
import freenet.support.IllegalBase64Exception;
import freenet.support.Logger;
import freenet.support.SimpleFieldSet;
import freenet.support.TrivialTicker;
import freenet.support.io.NativeThread;
import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageRating;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.OwnMessageList;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.UserDataFile;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageListException;
import plugins.Freetalk.util.CurrentTimeUTC;
import plugins.Freetalk.util.MimeType;

/**
 * Writes what cannot be downloaded again to the {@link UserDataFile}, and restores it after the database was lost:
 * <ul>
 * <li>the settings of Freetalk and of the own identities</li>
 * <li>the boards to which the own identities are subscribed</li>
 * <li>the own messages which were not published yet. The content of attached files stays in the {@link plugins.Freetalk.AttachmentFiles}.</li>
 * <li>the ratings of messages</li>
 * </ul>
 * Everything else comes from the network, or from WoT. WoT tells Freetalk the own identities some time after the startup, and the rated messages
 * must be downloaded first. So {@link #restore(SimpleFieldSet)} returns what it could not restore yet, and is repeated.
 */
public final class WoTUserData implements PrioRunnable {

	private static final long STARTUP_DELAY = 60 * 1000;

	private static final long PERIOD = 5 * 60 * 1000;

	/** After this time the messages which were rated are probably not available anymore. */
	static final long GIVE_UP_AFTER = 90L * 24 * 60 * 60 * 1000;

	private static final String CONFIGURATION_STRINGS = "Configuration.Strings";
	private static final String CONFIGURATION_INTEGERS = "Configuration.Integers";
	private static final String IDENTITIES = "OwnIdentities";
	private static final String MESSAGES = "UnpublishedMessages";
	private static final String RATINGS = "Ratings";
	private static final String BOARDS = "Boards";
	private static final String ATTACHMENTS = "Attachments";

	/**
	 * See {@link OutgoingAttachment}. Not in {@link #ATTACHMENTS}: Version 0.5 and older need an URI there, without it they would not restore the
	 * message at all. So they restore it without its files.
	 */
	private static final String OUTGOING_ATTACHMENTS = "OutgoingAttachments";

	private final Freetalk mFreetalk;

	private final WoTIdentityManager mIdentityManager;

	private final WoTMessageManager mMessageManager;

	private final UserDataFile mFile;

	/** Null in unit tests. */
	private final TrivialTicker mTicker;

	public WoTUserData(Freetalk freetalk, UserDataFile file, Executor executor) {
		mFreetalk = freetalk;
		mIdentityManager = freetalk.getIdentityManager();
		mMessageManager = freetalk.getMessageManager();
		mFile = file;
		mTicker = executor != null ? new TrivialTicker(executor) : null;
	}

	public void start() {
		mTicker.queueTimedJob(this, "Freetalk WoTUserData", STARTUP_DELAY, false, true);
	}

	public void terminate() {
		if(mTicker != null)
			mTicker.shutdown();
	}

	@Override public int getPriority() {
		return NativeThread.LOW_PRIORITY;
	}

	@Override public void run() {
		try {
			update();
		} catch(IOException e) {
			Logger.error(this, "Cannot write the file, trying again later", e);
		} catch(RuntimeException e) {
			if(!mFreetalk.isDatabaseClosed()) // Freetalk was terminated meanwhile
				Logger.error(this, "Failed, trying again later", e);
		} finally {
			mTicker.queueTimedJob(this, "Freetalk WoTUserData", PERIOD, false, true);
		}
	}

	/** Restores what is possible now, and then writes the current state. */
	synchronized void update() throws IOException {
		final List<SimpleFieldSet> remaining = new ArrayList<SimpleFieldSet>();
		for(SimpleFieldSet part : mFile.getPartsToRestore()) {
			if(CurrentTimeUTC.getInMillis() - part.getLong(UserDataFile.RESTORE_SINCE, 0) > GIVE_UP_AFTER)
				Logger.normal(this, "Not trying to restore the rest anymore: " + part.toOrderedString());
			else
				remaining.add(restore(part));
		}
		mFile.write(collect(), remaining);
	}

	/**
	 * Must be called at each startup, before the {@link WoTMessageInserter} is started. If the database was lost this is the first call of
	 * {@link #update()}. If it was replaced by an older copy, this deletes the unsent messages of it which were sent since then.
	 */
	public synchronized void restoreAtStartup() throws IOException {
		final Set<String> unsentMessages = new HashSet<String>();
		boolean checkUnsentMessages = false;
		for(SimpleFieldSet part : mFile.getPartsToRestore()) {
			checkUnsentMessages |= part.getBoolean(UserDataFile.CHECK_UNSENT_MESSAGES, false);
			for(SimpleFieldSet message : getList(part, MESSAGES))
				unsentMessages.add(message.get("ID"));
		}
		if(!checkUnsentMessages)
			return;

		mMessageManager.deleteUnsentMessagesExcept(unsentMessages);
		update(); // Also removes the mark
	}

	/** @return The current state. */
	SimpleFieldSet collect() {
		final SimpleFieldSet result = new SimpleFieldSet(false);
		synchronized(mIdentityManager) {
		synchronized(mMessageManager) {
			final Configuration config = mFreetalk.getConfig();
			for(String key : config.getAllStringKeys()) {
				final String value = config.getString(key);
				if(value != null)
					putText(result, CONFIGURATION_STRINGS + "." + key, value);
			}
			for(String key : config.getAllIntKeys())
				result.put(CONFIGURATION_INTEGERS + "." + key, config.getInt(key));

			int messages = 0;
			for(WoTOwnIdentity identity : mIdentityManager.ownIdentityIterator()) {
				UserDataFile.put(result, IDENTITIES + "." + identity.getID(), collectIdentity(identity));

				for(OwnMessage message : mMessageManager.getOwnMessagesBy(identity)) {
					if(!isPublished(message))
						UserDataFile.put(result, MESSAGES + "." + messages++, collectMessage(message));
				}
			}
		}
		}
		return result;
	}

	private SimpleFieldSet collectIdentity(WoTOwnIdentity identity) {
		final SimpleFieldSet result = new SimpleFieldSet(false);
		result.put("AutoSubscribeToNewBoards", identity.wantsAutoSubscribeToNewBoards());
		result.put("NNTPAutoSubscribeBoards", identity.nntpAutoSubscribeBoards());
		result.put("DisplayImages", identity.wantsImageDisplay());

		int boards = 0;
		for(SubscribedBoard board : mMessageManager.subscribedBoardIteratorSortedByName(identity))
			putText(result, BOARDS + "." + boards++, board.getName());

		int ratings = 0;
		for(MessageRating messageRating : mMessageManager.getAllMessageRatingsBy(identity)) {
			final WoTMessageRating rating = (WoTMessageRating)messageRating;
			final SimpleFieldSet fields = new SimpleFieldSet(false);
			fields.putSingle("MessageID", rating.getMessage().getID());
			fields.put("Value", rating.getValue());
			if(rating.isTrustChangePending())
				fields.put("TrustToSet", rating.getTrustToSet());
			if(rating.isDeleted())
				fields.put("Deleted", true);
			UserDataFile.put(result, RATINGS + "." + ratings++, fields);
		}
		return result;
	}

	/** @return False if nobody can see the message yet, because it or the message list which contains it was not inserted. */
	private static boolean isPublished(OwnMessage message) {
		try {
			return message.wasInserted() && ((OwnMessageList)message.getMessageList()).wasInserted();
		} catch(NoSuchMessageListException e) {
			return false;
		}
	}

	private static SimpleFieldSet collectMessage(OwnMessage message) {
		final SimpleFieldSet result = new SimpleFieldSet(false);
		result.putSingle("ID", message.getID());
		result.putSingle("AuthorID", message.getAuthor().getID());
		result.put("Date", message.getDate().getTime());
		putText(result, "Title", message.getTitle());
		putText(result, "Text", message.getText());
		try {
			result.putSingle("ThreadURI", message.getThreadURI().toString());
			result.putSingle("ParentURI", message.getParentURI().toString());
		} catch(NoSuchMessageException e) { } // It is a thread

		int boards = 0;
		for(Board board : message.getBoards())
			putText(result, BOARDS + "." + boards++, board.getName());
		try {
			putText(result, "ReplyToBoard", message.getReplyToBoard().getName());
		} catch(NoSuchBoardException e) { }

		final Attachment[] attachments = message.getAttachments();
		for(int i = 0; attachments != null && i < attachments.length; ++i) {
			final SimpleFieldSet fields = new SimpleFieldSet(false);
			fields.putSingle("URI", attachments[i].getURI().toString());
			fields.putSingle("MIMEType", attachments[i].getMIMEType().toString());
			fields.put("Size", attachments[i].getSize());
			UserDataFile.put(result, ATTACHMENTS + "." + i, fields);
		}

		for(OutgoingAttachment attachment : message.getOutgoingAttachments())
			UserDataFile.put(result, OUTGOING_ATTACHMENTS + "." + attachment.getPosition(), collectOutgoingAttachment(attachment));
		return result;
	}

	private static SimpleFieldSet collectOutgoingAttachment(OutgoingAttachment attachment) {
		final SimpleFieldSet result = new SimpleFieldSet(false);
		if(attachment.getStoredFile() != null)
			result.putSingle("StoredFile", attachment.getStoredFile());
		putText(result, "Filename", attachment.getFilename());
		result.putSingle("MIMEType", attachment.getMIMEType().toString());
		result.put("Size", attachment.getSize());
		if(attachment.getCryptoKey() != null)
			result.putSingle("CryptoKey", HexUtil.bytesToHex(attachment.getCryptoKey()));
		if(attachment.wasInserted())
			result.putSingle("URI", attachment.getURI().toString());
		return result;
	}

	private static OutgoingAttachment createOutgoingAttachment(SimpleFieldSet data) throws Exception {
		return new OutgoingAttachment(data.get("StoredFile"), getText(data, "Filename"), new MimeType(data.get("MIMEType")), data.getLong("Size"),
			data.get("CryptoKey") != null ? HexUtil.hexToBytes(data.get("CryptoKey")) : null,
			data.get("URI") != null ? new FreenetURI(data.get("URI")) : null);
	}

	/** @return The files of the messages which are not restored yet: They must not be deleted, although no message in the database has them. */
	public Set<String> getAttachedFiles() {
		final Set<String> result = new HashSet<String>();
		for(SimpleFieldSet part : mFile.getPartsToRestore()) {
			for(SimpleFieldSet message : getList(part, MESSAGES)) {
				for(SimpleFieldSet attachment : getList(message, OUTGOING_ATTACHMENTS)) {
					if(attachment.get("StoredFile") != null)
						result.add(attachment.get("StoredFile"));
				}
			}
		}
		return result;
	}

	/**
	 * Adds what the parameter contains to the database, does not remove anything from it.
	 *
	 * @param data Similar to the result of {@link #collect()}.
	 * @return The rest, which cannot be restored yet. Empty if everything was restored. What is invalid is logged and left out.
	 */
	SimpleFieldSet restore(SimpleFieldSet data) {
		final SimpleFieldSet remaining = new SimpleFieldSet(false);
		restoreConfiguration(data);

		final SimpleFieldSet identities = data.subset(IDENTITIES);
		if(identities != null) {
			for(String id : identities.namesOfDirectSubsets()) {
				final SimpleFieldSet remainingOfIdentity = restoreIdentity(id, identities.subset(id));
				UserDataFile.put(remaining, IDENTITIES + "." + id, remainingOfIdentity);
			}
		}

		int messages = 0;
		for(SimpleFieldSet message : getList(data, MESSAGES)) {
			try {
				restoreMessage(message);
			} catch(NoSuchIdentityException e) {
				UserDataFile.put(remaining, MESSAGES + "." + messages++, message);
			} catch(Exception e) {
				Logger.error(this, "Cannot restore the unpublished message: " + message.toOrderedString(), e);
			}
		}

		if(!remaining.isEmpty() && data.get(UserDataFile.RESTORE_SINCE) != null)
			remaining.putSingle(UserDataFile.RESTORE_SINCE, data.get(UserDataFile.RESTORE_SINCE));
		return remaining;
	}

	private void restoreConfiguration(SimpleFieldSet data) {
		final SimpleFieldSet strings = data.subset(CONFIGURATION_STRINGS);
		final SimpleFieldSet integers = data.subset(CONFIGURATION_INTEGERS);
		if(strings == null && integers == null)
			return;

		final Configuration config = mFreetalk.getConfig();
		if(strings != null) {
			for(Iterator<String> keys = strings.keyIterator(); keys.hasNext(); ) {
				final String key = keys.next();
				try {
					config.set(key, getText(strings, key));
				} catch(FSParseException e) {
					Logger.error(this, "Cannot restore the setting " + key, e);
				}
			}
		}
		if(integers != null) {
			for(Iterator<String> keys = integers.keyIterator(); keys.hasNext(); ) {
				final String key = keys.next();
				try {
					config.set(key, integers.getInt(key));
				} catch(FSParseException e) {
					Logger.error(this, "Cannot restore the setting " + key, e);
				}
			}
		}
		config.storeAndCommit();
	}

	/** @return What cannot be restored yet. */
	private SimpleFieldSet restoreIdentity(String id, SimpleFieldSet data) {
		final WoTOwnIdentity identity;
		try {
			identity = mIdentityManager.getOwnIdentity(id);
		} catch(NoSuchIdentityException e) {
			return data; // WoT did not tell it yet
		}

		if(data.get("DisplayImages") != null) {
			synchronized(mIdentityManager) {
				identity.setAutoSubscribeToNewboards(data.getBoolean("AutoSubscribeToNewBoards", false));
				identity.setNntpAutoSubscribeBoards(data.getBoolean("NNTPAutoSubscribeBoards", false));
				identity.setWantsImageDisplay(data.getBoolean("DisplayImages", false));
				identity.storeAndCommit();
			}
		}

		final SimpleFieldSet remaining = new SimpleFieldSet(false);
		for(int i = 0; data.get(BOARDS + "." + i) != null; ++i) {
			try {
				final String board = getText(data, BOARDS + "." + i);
				mMessageManager.getOrCreateBoard(board);
				mMessageManager.subscribeToBoard(identity, board); // Does nothing if it is subscribed
			} catch(Exception e) {
				Logger.error(this, "Cannot restore a subscription of " + identity, e);
			}
		}

		int ratings = 0;
		for(SimpleFieldSet rating : getList(data, RATINGS)) {
			try {
				mMessageManager.restoreRating(identity, MessageID.construct(rating.get("MessageID")).toString(), rating.getByte("Value"),
					rating.get("TrustToSet") != null ? rating.getByte("TrustToSet") : null, rating.getBoolean("Deleted", false));
			} catch(NoSuchMessageException e) {
				UserDataFile.put(remaining, RATINGS + "." + ratings++, rating);
			} catch(Exception e) {
				Logger.error(this, "Cannot restore the rating: " + rating.toOrderedString(), e);
			}
		}
		return remaining;
	}

	/** If the message exists it is not changed, except that its files are not inserted again. */
	private void restoreMessage(SimpleFieldSet data) throws Exception {
		final MessageID id = MessageID.construct(data.get("ID"));
		final WoTOwnIdentity author = mIdentityManager.getOwnIdentity(data.get("AuthorID"));

		synchronized(mMessageManager) {
			try {
				restoreInsertedFiles(mMessageManager.getOwnMessage(id.toString()), data);
				return;
			} catch(NoSuchMessageException e) { }
			try {
				mMessageManager.get(id.toString());
				return; // It was published after the file was written, and downloaded again
			} catch(NoSuchMessageException e) { }

			final Set<Board> boards = new HashSet<Board>();
			for(int i = 0; data.get(BOARDS + "." + i) != null; ++i)
				boards.add(mMessageManager.getOrCreateBoard(getText(data, BOARDS + "." + i)));

			final List<Attachment> attachments = new ArrayList<Attachment>();
			for(SimpleFieldSet attachment : getList(data, ATTACHMENTS)) {
				attachments.add(new Attachment(new FreenetURI(attachment.get("URI")), new MimeType(attachment.get("MIMEType")),
					attachment.getLong("Size")));
			}

			final List<OutgoingAttachment> outgoingAttachments = new ArrayList<OutgoingAttachment>();
			for(SimpleFieldSet attachment : getList(data, OUTGOING_ATTACHMENTS))
				outgoingAttachments.add(createOutgoingAttachment(attachment));

			mMessageManager.restoreMessage(WoTOwnMessage.restore(mFreetalk, id,
				data.get("ThreadURI") != null ? new WoTMessageURI(data.get("ThreadURI")) : null,
				data.get("ParentURI") != null ? new WoTMessageURI(data.get("ParentURI")) : null,
				boards, data.get("ReplyToBoard") != null ? mMessageManager.getOrCreateBoard(getText(data, "ReplyToBoard")) : null, author,
				getText(data, "Title"), new Date(data.getLong("Date")), getText(data, "Text"), attachments.isEmpty() ? null : attachments),
				outgoingAttachments);
		}
		Logger.normal(this, "Restored the unpublished message " + id);
	}

	/**
	 * The database was replaced by an older copy, which contains the message: Files of it which were inserted since then do not exist anymore, but
	 * their URIs are known.
	 */
	private void restoreInsertedFiles(OwnMessage message, SimpleFieldSet data) throws Exception {
		for(OutgoingAttachment attachment : message.getOutgoingAttachments()) {
			if(attachment.wasInserted())
				continue;
			String uri = data.get(OUTGOING_ATTACHMENTS + "." + attachment.getPosition() + ".URI");
			if(uri == null) // Not there anymore if all files were inserted
				uri = data.get(ATTACHMENTS + "." + attachment.getPosition() + ".URI");
			if(uri != null)
				mMessageManager.onAttachedFileInserted(attachment.getStoredFile(), new FreenetURI(uri));
		}
	}

	/** @return The subsets "name.0", "name.1" and so on. */
	private static List<SimpleFieldSet> getList(SimpleFieldSet data, String name) {
		final List<SimpleFieldSet> result = new ArrayList<SimpleFieldSet>();
		SimpleFieldSet element;
		while((element = data.subset(name + "." + result.size())) != null)
			result.add(element);
		return result;
	}

	/** A text can contain line breaks and other characters which a {@link SimpleFieldSet} cannot. */
	private static void putText(SimpleFieldSet target, String key, String text) {
		target.putSingle(key, Base64.encodeUTF8(text));
	}

	private static String getText(SimpleFieldSet source, String key) throws FSParseException {
		try {
			return Base64.decodeUTF8(source.get(key));
		} catch(IllegalBase64Exception e) {
			throw new FSParseException(e);
		}
	}

}
