/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import freenet.keys.FreenetURI;
import freenet.support.SimpleFieldSet;
import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.UserDataFile;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageRatingException;
import plugins.Freetalk.util.CurrentTimeUTC;
import plugins.Freetalk.util.MimeType;

/** Tests {@link WoTUserData} and {@link UserDataFile}: The database is lost and replaced by an empty one, or by an older copy. */
public final class WoTUserDataTest extends DatabaseBasedTest {

	private static final String[] REQUEST_KEYS = {
		"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
		"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT" };

	private static final String[] INSERT_KEYS = {
		"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
		"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT" };

	private static final String ATTACHMENT = "CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/a%20file.txt";

	private static final String TITLE = "A title = with \"special\" characters; é ☺";

	private static final String TEXT = "First line\n\nEnd\n.Quote=1\n# Heading é ☺\n\tTab";

	private File mDirectory;
	private WoTMessageManager mMessageManager;
	private WoTOwnIdentity mUser;
	/** An own identity because those can be stored without WoT. */
	private WoTOwnIdentity mOther;
	private WoTUserData mUserData;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("WoTUserDataTest").toFile();
		useDatabase();
		storeIdentities();
	}

	@Override protected void tearDown() throws Exception {
		for(File file : mDirectory.listFiles())
			assertTrue(file.delete());
		assertTrue(mDirectory.delete());
		super.tearDown();
	}

	/** Also reads the file again. */
	private void useDatabase() throws Exception {
		mMessageManager = mFreetalk.getMessageManager();
		mUserData = new WoTUserData(mFreetalk, new UserDataFile(mDirectory), null);
	}

	/** What WoT does some time after the startup. */
	private void storeIdentities() throws Exception {
		mUser = storeIdentity(0);
		mOther = storeIdentity(1);
	}

	private WoTOwnIdentity storeIdentity(int index) throws Exception {
		final FreenetURI requestURI = new FreenetURI(REQUEST_KEYS[index]);
		final WoTOwnIdentity result = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, new FreenetURI(INSERT_KEYS[index]), "nickname" + index);
		result.initializeTransient(mFreetalk);
		result.storeAndCommit();
		return result;
	}

	/** The database is replaced by an empty one. */
	private void loseDatabase() throws Exception {
		db.close();
		assertTrue(new File(getDatabaseFilename()).delete());
		new UserDataFile(mDirectory).prepareRestore(CurrentTimeUTC.getInMillis());
		reopenDatabase();
		useDatabase();
	}

	private List<SimpleFieldSet> getPartsToRestore() throws Exception {
		return new UserDataFile(mDirectory).getPartsToRestore();
	}

	private WoTMessage storeDownloadedMessage(UUID uuid, int listIndex) throws Exception {
		final FreenetURI messageURI = new FreenetURI("CHK@");
		final FreenetURI listURI = WoTMessageList.assembleURI(mOther.getRequestURI(), listIndex);
		final MessageID id = MessageID.construct(uuid, listURI);
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		final Date date = new Date(CurrentTimeUTC.getInMillis() - 1000000);

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>();
		references.add(new MessageList.MessageReference(id, messageURI, board, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mOther, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, messageURI, id, null, null, new HashSet<Board>(Collections.singleton(board)), board,
			mOther, "title", date, "text", null);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message);
		return (WoTMessage)mMessageManager.get(id.toString());
	}

	private WoTOwnMessage post(WoTMessage parent, String title, String text, List<Attachment> attachments) throws Exception {
		return (WoTOwnMessage)mMessageManager.postMessage(parent != null ? parent.getURI() : null, parent,
			new HashSet<String>(Arrays.asList("eng.test", "mul.test")), "eng.test", mUser, title, null, text, attachments);
	}

	private Set<String> getUnsentMessages() {
		final Set<String> result = new HashSet<String>();
		for(OwnMessage message : mMessageManager.getNotInsertedOwnMessages())
			result.add(message.getID());
		return result;
	}

	private List<String> getSubscriptions() {
		final List<String> result = new ArrayList<String>();
		for(SubscribedBoard board : mMessageManager.subscribedBoardIteratorSortedByName(mUser))
			result.add(board.getName());
		return result;
	}

	public void testSettingsAndSubscriptions() throws Exception {
		mFreetalk.getConfig().set(Configuration.NNTP_SERVER_ALLOWED_HOSTS, "127.0.0.1,\n::1");
		mFreetalk.getConfig().set(Configuration.NNTP_SERVER_ENABLED, true);
		mFreetalk.getConfig().set(Configuration.NNTP_SERVER_PORT, 4321);
		mFreetalk.getConfig().storeAndCommit();
		for(String board : new String[] { "eng.test", "jpn.データ" }) {
			mMessageManager.getOrCreateBoard(board);
			mMessageManager.subscribeToBoard(mUser, board);
		}
		mUser.setWantsImageDisplay(true);
		mUser.setNntpAutoSubscribeBoards(true);
		mUser.storeAndCommit();
		mUserData.update();

		loseDatabase();
		mUserData.restoreAtStartup();
		assertEquals("127.0.0.1,\n::1", mFreetalk.getConfig().getString(Configuration.NNTP_SERVER_ALLOWED_HOSTS));
		assertTrue(mFreetalk.getConfig().getBoolean(Configuration.NNTP_SERVER_ENABLED));
		assertEquals(4321, mFreetalk.getConfig().getInt(Configuration.NNTP_SERVER_PORT));
		assertEquals("WoT did not tell the identities yet", 1, getPartsToRestore().size());

		// The file must keep the rest, also if Freetalk is restarted
		reopenDatabase();
		useDatabase();
		mUserData.update();
		assertEquals(1, getPartsToRestore().size());

		storeIdentities();
		mUserData.update();
		assertEquals(Arrays.asList("eng.test", "jpn.データ"), getSubscriptions());
		assertTrue(mUser.wantsImageDisplay());
		assertTrue(mUser.nntpAutoSubscribeBoards());
		assertFalse(mUser.wantsAutoSubscribeToNewBoards());
		assertFalse(mOther.wantsImageDisplay());
		assertEquals(0, getPartsToRestore().size());
	}

	/** What was restored once must not be restored again: The user may have changed it since then. */
	public void testRestoredOnlyOnce() throws Exception {
		mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mUser, "eng.test");
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(UUID.randomUUID(), 0), (byte)10); // Keeps the restoring pending
		mUserData.update();

		loseDatabase();
		storeIdentities();
		mUserData.update();
		assertEquals(Arrays.asList("eng.test"), getSubscriptions());
		assertEquals(1, getPartsToRestore().size());

		mMessageManager.unsubscribeFromBoard(mUser, "eng.test");
		mFreetalk.getConfig().set(Configuration.NNTP_SERVER_PORT, 1);
		reopenDatabase();
		useDatabase();
		mUser = mFreetalk.getIdentityManager().getOwnIdentity(mUser.getID());
		mUserData.update();
		assertEquals(Collections.emptyList(), getSubscriptions());
	}

	public void testUnpublishedMessages() throws Exception {
		final WoTMessage parent = storeDownloadedMessage(UUID.randomUUID(), 0);
		final WoTOwnMessage thread = post(null, TITLE, TEXT, Arrays.asList(new Attachment(new FreenetURI(ATTACHMENT), new MimeType("text/plain"), 5)));
		final WoTOwnMessage reply = post(parent, "Reply", "Text", null);
		final WoTOwnMessage withoutList = post(null, "Its message list was not sent", "Text", null);
		mMessageManager.onOwnMessageInserted(withoutList.getID(), new FreenetURI(ATTACHMENT));
		final String threadID = thread.getID();
		final String replyID = reply.getID();
		final String withoutListID = withoutList.getID();
		final String parentURI = parent.getURI().toString();
		final Date date = thread.getDate();
		mUserData.update();

		loseDatabase();
		mUserData.restoreAtStartup();
		assertEquals("There is no author yet", Collections.emptySet(), getUnsentMessages());
		storeIdentities();
		mUserData.update();
		mUserData.update();
		assertEquals(0, getPartsToRestore().size());
		assertEquals(new HashSet<String>(Arrays.asList(threadID, replyID, withoutListID)), getUnsentMessages());

		reopenDatabase();
		useDatabase();
		final OwnMessage restoredThread = mMessageManager.getOwnMessage(threadID);
		assertEquals(TITLE, restoredThread.getTitle());
		assertEquals(TEXT, restoredThread.getText());
		assertEquals(date, restoredThread.getDate());
		assertTrue(restoredThread.isThread());
		assertEquals(2, restoredThread.getBoards().length);
		assertEquals("eng.test", restoredThread.getReplyToBoard().getName());
		assertEquals(1, restoredThread.getAttachments().length);
		assertEquals(ATTACHMENT, restoredThread.getAttachments()[0].getURI().toString());
		assertEquals("text/plain", restoredThread.getAttachments()[0].getMIMEType().toString());
		assertEquals(5, restoredThread.getAttachments()[0].getSize());
		restoredThread.databaseIntegrityTest();

		final OwnMessage restoredReply = mMessageManager.getOwnMessage(replyID);
		assertEquals(parentURI, restoredReply.getThreadURI().toString());
		assertEquals(parentURI, restoredReply.getParentURI().toString());
		restoredReply.databaseIntegrityTest();

		// It can be sent
		mMessageManager.onOwnMessageInserted(threadID, new FreenetURI(ATTACHMENT));
		assertEquals(new HashSet<String>(Arrays.asList(replyID, withoutListID)), getUnsentMessages());
	}

	private OutgoingAttachment newFile(String filename) throws Exception {
		return new OutgoingAttachment(mFreetalk.getAttachmentFiles().store(new ByteArrayInputStream(new byte[] { 1 }), 1), filename,
			new MimeType("text/plain"), 1);
	}

	private String postWithFiles(OutgoingAttachment... files) throws Exception {
		return mMessageManager.postMessageWithFiles(null, null, new HashSet<Board>(Collections.singleton(mMessageManager.getOrCreateBoard("eng.test"))),
			null, mUser, TITLE, null, TEXT, Arrays.asList(files)).getID();
	}

	/** As at the startup of Freetalk. */
	private void restoreAtStartup() throws Exception {
		mUserData.restoreAtStartup();
		mMessageManager.checkOutgoingAttachments(mUserData.getAttachedFiles());
	}

	/** The files are not in the database, so the message can still be sent with them. */
	public void testMessageWithFiles() throws Exception {
		final OutgoingAttachment first = newFile("first = é ☺.txt"), second = newFile("second.txt");
		final String id = postWithFiles(first, second);
		mMessageManager.onAttachedFileInserted(second.getStoredFile(), new FreenetURI(ATTACHMENT));
		final byte[] key = first.getCryptoKey();
		mUserData.update();

		loseDatabase();
		restoreAtStartup();
		assertEquals("Its author is not known yet, but it is needed later", 1, mFreetalk.getAttachmentFiles().getSize(first.getStoredFile()));
		storeIdentities();
		mUserData.update();
		reopenDatabase();
		useDatabase();
		restoreAtStartup();

		final OwnMessage message = mMessageManager.getOwnMessage(id);
		assertEquals(TEXT, message.getText());
		assertNull(message.getAttachments());
		final List<OutgoingAttachment> files = message.getOutgoingAttachments();
		assertEquals(2, files.size());
		assertEquals(first.getStoredFile(), files.get(0).getStoredFile());
		assertEquals("first = é ☺.txt", files.get(0).getFilename());
		assertEquals("text/plain", files.get(0).getMIMEType().toString());
		assertEquals(1, files.get(0).getSize());
		assertTrue(Arrays.equals(key, files.get(0).getCryptoKey()));
		assertFalse(files.get(0).wasInserted());
		assertFalse(files.get(0).isFileMissing());
		assertEquals(ATTACHMENT, files.get(1).getURI().toString());
		for(OutgoingAttachment file : files)
			file.databaseIntegrityTest();
		assertEquals(id, mMessageManager.onAttachedFileInserted(first.getStoredFile(), new FreenetURI(ATTACHMENT)));
		assertEquals(2, mMessageManager.getOwnMessage(id).getAttachments().length);
	}

	/** The copy of the database does not know that files were inserted since then, whose content does not exist anymore. */
	public void testOldCopyWithFilesWhichWereInsertedSinceThen() throws Exception {
		final OutgoingAttachment first = newFile("first.txt"), second = newFile("second.txt"), third = newFile("third.txt");
		final String partly = postWithFiles(first, second);
		final String complete = postWithFiles(third);
		db.close();
		final File file = new File(getDatabaseFilename()), copy = new File(mDirectory, "copy");
		Files.copy(file.toPath(), copy.toPath());
		reopenDatabase();
		useDatabase();
		mMessageManager.onAttachedFileInserted(first.getStoredFile(), new FreenetURI(ATTACHMENT));
		mMessageManager.onAttachedFileInserted(third.getStoredFile(), new FreenetURI(ATTACHMENT));
		mUserData.update();

		db.close();
		Files.move(copy.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
		new UserDataFile(mDirectory).prepareRestore(CurrentTimeUTC.getInMillis());
		reopenDatabase();
		useDatabase();
		assertEquals(2, mMessageManager.getOwnMessage(partly).getOutgoingAttachments().size());
		restoreAtStartup();
		assertTrue(mMessageManager.getOwnMessage(partly).getOutgoingAttachments().get(0).wasInserted());
		assertFalse(mMessageManager.getOwnMessage(partly).getOutgoingAttachments().get(1).isFileMissing());
		assertEquals(0, mMessageManager.getOwnMessage(complete).getOutgoingAttachments().size());
		assertEquals(ATTACHMENT, mMessageManager.getOwnMessage(complete).getAttachments()[0].getURI().toString());
	}

	public void testPublishedMessagesAreNotWritten() throws Exception {
		final WoTOwnMessage message = post(null, "Title", "Text", null);
		mMessageManager.onOwnMessageInserted(message.getID(), new FreenetURI(ATTACHMENT));
		assertNotNull(mUserData.collect().subset("UnpublishedMessages"));
		final WoTOwnMessageList list = mMessageManager.getNotInsertedOwnMessageLists().next();
		mMessageManager.onMessageListInsertStarted(list);
		mMessageManager.onMessageListInsertSucceeded(list.getURI());
		assertNull(mUserData.collect().subset("UnpublishedMessages"));
	}

	/** The copy contains a message which was sent, or deleted by the user, after the copy was made. */
	public void testOldCopyDoesNotSendMessagesAgain() throws Exception {
		final String unsentID = post(null, "Still not sent", "Text", null).getID();
		mUserData.update(); // Newer than the copy
		post(null, "Sent since then", "Text", null); // Only in the copy
		assertEquals(2, getUnsentMessages().size());

		new UserDataFile(mDirectory).prepareRestore(CurrentTimeUTC.getInMillis());
		reopenDatabase();
		useDatabase();
		mUserData.restoreAtStartup();
		assertEquals(Collections.singleton(unsentID), getUnsentMessages());

		// A new message is not deleted at the next start
		mUser = mFreetalk.getIdentityManager().getOwnIdentity(mUser.getID());
		final String newID = post(null, "New", "Text", null).getID();
		reopenDatabase();
		useDatabase();
		mUserData.restoreAtStartup();
		mUserData.update();
		assertEquals(new HashSet<String>(Arrays.asList(unsentID, newID)), getUnsentMessages());
	}

	/** Without a file nothing tells what was sent. */
	public void testOldCopyWithoutFile() throws Exception {
		final String id = post(null, "Title", "Text", null).getID();
		mUserData.restoreAtStartup();
		assertEquals(Collections.singleton(id), getUnsentMessages());
	}

	public void testRatings() throws Exception {
		final UUID[] ids = { UUID.randomUUID(), UUID.randomUUID() };
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(ids[0], 0), (byte)10);
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(ids[1], 1), (byte)-5); // Its trust change includes the first one
		mUserData.update();

		loseDatabase();
		storeIdentities();
		mUserData.update();
		assertEquals("The messages were not downloaded again yet", 1, getPartsToRestore().size());

		final WoTMessage first = storeDownloadedMessage(ids[0], 0);
		mUserData.update();
		WoTMessageRating rating = mMessageManager.getMessageRating(mUser, first);
		assertEquals(10, rating.getValue());
		assertFalse("WoT knows it already", rating.isTrustChangePending());
		assertEquals(1, getPartsToRestore().size());

		final WoTMessage second = storeDownloadedMessage(ids[1], 1);
		mUserData.update();
		rating = mMessageManager.getMessageRating(mUser, second);
		assertEquals(-5, rating.getValue());
		assertTrue(rating.isTrustChangePending());
		assertEquals(5, rating.getTrustToSet());
		assertEquals(0, getPartsToRestore().size());
		mUserData.update();
		assertEquals(1, mMessageManager.getAllMessageRatings(first).size());
	}

	/** The user removed the rating, but WoT did not get that yet. */
	public void testRemovedRating() throws Exception {
		final UUID id = UUID.randomUUID();
		final WoTMessageRating rating = mMessageManager.rateMessage(mUser, storeDownloadedMessage(id, 0), (byte)10);
		rating.markAsDeletedWithoutCommit((byte)0);
		Persistent.checkedCommit(db, this);
		mUserData.update();

		loseDatabase();
		storeIdentities();
		final WoTMessage message = storeDownloadedMessage(id, 0);
		mUserData.update();
		try {
			mMessageManager.getMessageRating(mUser, message);
			fail("Was removed");
		} catch(NoSuchMessageRatingException e) { }
		final WoTMessageRating restored = mMessageManager.getAllMessageRatings(message).next();
		assertTrue(restored.isDeleted());
		assertEquals(0, restored.getTrustToSet());
	}

	/** The database is lost again before everything was restored. */
	public void testLostTwice() throws Exception {
		final UUID[] ids = { UUID.randomUUID(), UUID.randomUUID() };
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(ids[0], 0), (byte)10);
		mUserData.update();
		loseDatabase();
		storeIdentities();
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(ids[1], 1), (byte)20);
		mUserData.update();
		loseDatabase();
		assertEquals(2, getPartsToRestore().size());
		new UserDataFile(mDirectory).prepareRestore(CurrentTimeUTC.getInMillis()); // The node was killed after it, so it is repeated
		assertEquals(2, getPartsToRestore().size());

		useDatabase();
		storeIdentities();
		final WoTMessage[] messages = { storeDownloadedMessage(ids[0], 0), storeDownloadedMessage(ids[1], 1) };
		mUserData.update();
		assertEquals(10, mMessageManager.getMessageRating(mUser, messages[0]).getValue());
		assertEquals(20, mMessageManager.getMessageRating(mUser, messages[1]).getValue());
		assertEquals(0, getPartsToRestore().size());
	}

	public void testGivesUp() throws Exception {
		mMessageManager.rateMessage(mUser, storeDownloadedMessage(UUID.randomUUID(), 0), (byte)10);
		mUserData.update();
		loseDatabase();
		storeIdentities();
		mUserData.update();
		assertEquals(1, getPartsToRestore().size());

		final UserDataFile file = new UserDataFile(mDirectory);
		final SimpleFieldSet part = file.getPartsToRestore().get(0);
		part.putOverwrite(UserDataFile.RESTORE_SINCE, Long.toString(CurrentTimeUTC.getInMillis() - WoTUserData.GIVE_UP_AFTER - 1));
		file.write(new SimpleFieldSet(false), Arrays.asList(part));
		useDatabase();
		mUserData.update();
		assertEquals(0, getPartsToRestore().size());
	}

	public void testNoPrivateKeysAndPrivateFile() throws Exception {
		mUserData.update();
		final File[] files = mDirectory.listFiles();
		assertEquals(1, files.length);
		final String content = new String(Files.readAllBytes(files[0].toPath()), StandardCharsets.UTF_8);
		assertTrue(content, content.contains(mUser.getID()));
		for(String key : INSERT_KEYS)
			assertFalse(content.contains(key.substring(4, 40)));
		if(files[0].toPath().getFileSystem().supportedFileAttributeViews().contains("posix"))
			assertEquals(2, Files.getPosixFilePermissions(files[0].toPath()).size());
	}

	/** It may be the only copy of the data, so it is not overwritten. */
	public void testUnreadableFileIsKept() throws Exception {
		mUserData.update();
		final File file = mDirectory.listFiles()[0];
		Files.write(file.toPath(), "Format=2\nEnd\n".getBytes(StandardCharsets.UTF_8));
		useDatabase();
		assertEquals(0, getPartsToRestore().size());
		mUserData.update();
		assertEquals(2, mDirectory.listFiles().length);
	}

	public void testInvalidPartsAreLeftOut() throws Exception {
		mUserData.update();
		final SimpleFieldSet part = new SimpleFieldSet(false);
		part.putSingle("Configuration.Integers." + Configuration.NNTP_SERVER_PORT, "x");
		part.putSingle("OwnIdentities." + mUser.getID() + ".Boards.0", "not Base64!");
		part.putSingle("OwnIdentities." + mUser.getID() + ".Ratings.0.Value", "5");
		part.putSingle("UnpublishedMessages.0.ID", "invalid");
		final SimpleFieldSet remaining = mUserData.restore(part);
		assertTrue(remaining.toOrderedString(), remaining.isEmpty());
	}

}
