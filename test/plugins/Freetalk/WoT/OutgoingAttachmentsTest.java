/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import freenet.client.InsertException.InsertExceptionMode;
import freenet.keys.FreenetURI;
import plugins.Freetalk.AttachmentFiles;
import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.H2Database;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.util.MimeType;

/** Tests messages with files which are not inserted yet: {@link OutgoingAttachment} and the functions of {@link WoTMessageManager} for it. */
public final class OutgoingAttachmentsTest extends DatabaseBasedTest {

	private static final String CHK = "CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/";

	private WoTMessageManager mMessageManager;
	private AttachmentFiles mFiles;
	private WoTOwnIdentity mAuthor;
	private Set<Board> mBoards;

	@Override protected void setUp() throws Exception {
		super.setUp();
		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		mAuthor = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "author");
		mAuthor.initializeTransient(mFreetalk);
		mAuthor.storeAndCommit();
		mFreetalk.getMessageManager().getOrCreateBoard("eng.test");
		useDatabase();
	}

	private void useDatabase() throws Exception {
		mMessageManager = mFreetalk.getMessageManager();
		mFiles = mFreetalk.getAttachmentFiles();
		mAuthor = (WoTOwnIdentity)mFreetalk.getIdentityManager().getOwnIdentity(mAuthor.getID());
		mBoards = new HashSet<Board>(Collections.singleton(mMessageManager.getBoardByName("eng.test")));
	}

	/** As at the startup of Freetalk. */
	private void restart() throws Exception {
		reopenDatabase();
		useDatabase();
		mMessageManager.checkOutgoingAttachments(Collections.<String>emptySet());
	}

	private OutgoingAttachment newFile(String filename, String content) throws Exception {
		final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
		return new OutgoingAttachment(mFiles.store(new ByteArrayInputStream(bytes), 1000), filename, new MimeType("text/plain"), bytes.length);
	}

	private String post(OutgoingAttachment... attachments) throws Exception {
		return mMessageManager.postMessageWithFiles(null, null, mBoards, null, mAuthor, "title", null, "text", Arrays.asList(attachments)).getID();
	}

	private OwnMessage getMessage(String id) throws Exception {
		return mMessageManager.getOwnMessage(id);
	}

	private Set<String> getStoredFiles() {
		final String[] files = getAttachmentsDirectory().list();
		return new TreeSet<String>(files != null ? Arrays.asList(files) : Collections.<String>emptyList());
	}

	private int countOutgoingAttachments() {
		final Query query = db.query();
		query.constrain(OutgoingAttachment.class);
		return query.execute().size();
	}

	private void assertComplete(String id, String... filenames) throws Exception {
		final OwnMessage message = getMessage(id);
		assertEquals(0, message.getOutgoingAttachments().size());
		assertEquals(filenames.length, message.getAttachments().length);
		for(int i = 0; i < filenames.length; ++i) {
			assertEquals(filenames[i], message.getAttachments()[i].getFilename());
			message.getAttachments()[i].databaseIntegrityTest();
		}
		message.databaseIntegrityTest();
	}

	public void testMessageWaitsForAllFiles() throws Exception {
		final OutgoingAttachment first = newFile("/home/alice/first.txt", "1");
		final OutgoingAttachment second = newFile("second.txt", "22");
		final OutgoingAttachment inFreenet = new OutgoingAttachment(new FreenetURI(CHK + "third.txt"), new MimeType("image/png"), 5);
		final String[] files = { first.getStoredFile(), second.getStoredFile() };
		final String id = post(first, inFreenet, second);

		restart();
		assertEquals(2, getStoredFiles().size());
		final OwnMessage message = getMessage(id);
		assertFalse(message.wasInserted());
		assertNull(message.getAttachments());
		final List<OutgoingAttachment> waiting = message.getOutgoingAttachments();
		assertEquals(3, waiting.size());
		assertEquals("Without the path", "first.txt", waiting.get(0).getFilename());
		assertEquals("third.txt", waiting.get(1).getFilename());
		assertEquals("second.txt", waiting.get(2).getFilename());
		assertEquals(files[1], waiting.get(2).getStoredFile());
		assertEquals("text/plain", waiting.get(2).getMIMEType().toString());
		assertEquals(2, waiting.get(2).getSize());
		assertFalse(waiting.get(0).wasInserted());
		assertTrue(waiting.get(1).wasInserted());
		for(OutgoingAttachment attachment : waiting)
			attachment.databaseIntegrityTest();
		assertEquals(32, waiting.get(0).getCryptoKey().length);
		assertFalse(Arrays.equals(waiting.get(0).getCryptoKey(), waiting.get(2).getCryptoKey()));

		assertNull(mMessageManager.onAttachedFileInserted(files[1], new FreenetURI(CHK + "second.txt")));
		assertEquals("Not needed anymore", Collections.singleton(files[0]), getStoredFiles());
		assertEquals(3, getMessage(id).getOutgoingAttachments().size());
		restart();
		assertEquals(id, mMessageManager.onAttachedFileInserted(files[0], new FreenetURI(CHK + "first.txt")));
		restart();
		assertEquals(0, getStoredFiles().size());
		assertEquals(0, countOutgoingAttachments());
		assertComplete(id, "first.txt", "third.txt", "second.txt");
		final Attachment attachment = getMessage(id).getAttachments()[1];
		assertEquals("image/png", attachment.getMIMEType().toString());
		assertEquals(5, attachment.getSize());
	}

	/** Others get the same as if an FCP client had inserted the files. */
	public void testPublishedMessage() throws Exception {
		final OutgoingAttachment file = newFile("a file.txt", "1");
		final String id = post(file);
		mMessageManager.onAttachedFileInserted(file.getStoredFile(), new FreenetURI(CHK + "a%20file.txt"));
		final ByteArrayOutputStream xml = new ByteArrayOutputStream();
		new WoTMessageXML().encode(getMessage(id), xml);
		final String text = xml.toString("UTF-8");
		assertTrue(text, text.contains("<Attachments><File MIMEType=\"text/plain\" Size=\"1\" URI=\"" + CHK + "a%20file.txt\"/></Attachments>"));
		assertFalse(text, text.contains(file.getStoredFile()));
	}

	/** Nothing changes for messages which do not have to wait. */
	public void testNothingToInsert() throws Exception {
		assertNull(getMessage(post()).getAttachments());
		final String id = post(new OutgoingAttachment(new FreenetURI(CHK + "file.txt"), new MimeType("image/png"), 5));
		assertComplete(id, "file.txt");
		assertEquals(0, countOutgoingAttachments());
		assertFalse(getAttachmentsDirectory().exists());
	}

	public void testDeletedMessage() throws Exception {
		final OutgoingAttachment first = newFile("first.txt", "1"), second = newFile("second.txt", "2"), other = newFile("other.txt", "3");
		post(first, second);
		final String otherID = post(other);
		mMessageManager.onAttachedFileInserted(first.getStoredFile(), new FreenetURI(CHK + "first.txt"));
		mMessageManager.deleteUnsentMessagesExcept(Collections.singleton(otherID));
		assertEquals("The other message keeps its file", Collections.singleton(other.getStoredFile()), getStoredFiles());
		assertEquals(1, countOutgoingAttachments());

		// The insert finished at the same time
		assertNull(mMessageManager.onAttachedFileInserted(second.getStoredFile(), new FreenetURI(CHK + "second.txt")));
	}

	public void testDeletedIdentity() throws Exception {
		post(newFile("file.txt", "1"));
		mMessageManager.beforeIdentityDeletion(mAuthor);
		assertEquals(0, countOutgoingAttachments());
		mMessageManager.checkOutgoingAttachments(Collections.<String>emptySet());
		assertEquals(0, getStoredFiles().size());
	}

	/** The node was killed after the file was stored, but before the message was. */
	public void testFileWithoutMessage() throws Exception {
		final String needed = newFile("file.txt", "1").getStoredFile();
		newFile("file.txt", "1");
		mMessageManager.checkOutgoingAttachments(Collections.singleton(needed));
		assertEquals(Collections.singleton(needed), getStoredFiles());
	}

	/** The node was killed after the URI was stored, but before the file was deleted. */
	public void testFileWhichWasInserted() throws Exception {
		final OutgoingAttachment first = newFile("first.txt", "1"), second = newFile("second.txt", "2");
		final String id = post(first, second);
		mMessageManager.onAttachedFileInserted(first.getStoredFile(), new FreenetURI(CHK + "first.txt"));
		Files.write(mFiles.getFile(first.getStoredFile()).toPath(), new byte[1]);
		restart();
		assertEquals(Collections.singleton(second.getStoredFile()), getStoredFiles());
		assertTrue(getMessage(id).getOutgoingAttachments().get(0).wasInserted());
		assertFalse(getMessage(id).getOutgoingAttachments().get(1).isFileMissing());
	}

	/** The node was killed after the file was inserted, but before the URI was stored: The second insert must result in the same URI. */
	public void testCryptoKeyIsKept() throws Exception {
		final String id = post(newFile("file.txt", "1"));
		final byte[] key = getMessage(id).getOutgoingAttachments().get(0).getCryptoKey();
		restart();
		assertTrue(Arrays.equals(key, getMessage(id).getOutgoingAttachments().get(0).getCryptoKey()));
	}

	/** The message must not be deleted, and not be sent without the file. */
	public void testMissingFile() throws Exception {
		final OutgoingAttachment first = newFile("first.txt", "1"), second = newFile("second.txt", "2");
		final String id = post(first, second);
		mFiles.delete(first.getStoredFile());
		Files.write(mFiles.getFile(second.getStoredFile()).toPath(), new byte[100]);
		restart();
		for(OutgoingAttachment attachment : getMessage(id).getOutgoingAttachments()) {
			assertTrue(attachment.isFileMissing());
			assertNull(attachment.getInsertError());
			attachment.databaseIntegrityTest();
		}

		// The user got the first one from a backup
		Files.write(mFiles.getFile(first.getStoredFile()).toPath(), new byte[1]);
		restart();
		assertFalse(getMessage(id).getOutgoingAttachments().get(0).isFileMissing());
		assertTrue(getMessage(id).getOutgoingAttachments().get(1).isFileMissing());

		mMessageManager.deleteUnsentMessagesExcept(Collections.<String>emptySet());
		assertEquals(0, getStoredFiles().size());
	}

	public void testInsertErrorIsKept() throws Exception {
		final String id = post(newFile("file.txt", "1"));
		final OutgoingAttachment attachment = getMessage(id).getOutgoingAttachments().get(0);
		attachment.setInsertError(InsertExceptionMode.ROUTE_NOT_FOUND);
		attachment.storeWithoutCommit();
		Persistent.checkedCommit(db, this);
		restart();
		assertEquals(InsertExceptionMode.ROUTE_NOT_FOUND, getMessage(id).getOutgoingAttachments().get(0).getInsertError());
		assertFalse(getMessage(id).getOutgoingAttachments().get(0).isFileMissing());
	}

	private void assertRejected(OutgoingAttachment... attachments) throws Exception {
		final int messages = mMessageManager.countOwnMessages();
		final Set<String> files = getStoredFiles();
		try {
			post(attachments);
			fail();
		} catch(InvalidParameterException e) { }
		assertEquals(messages, mMessageManager.countOwnMessages());
		assertEquals("The caller may use them again", files, getStoredFiles());
	}

	public void testLimits() throws Exception {
		final OutgoingAttachment[] tooMany = new OutgoingAttachment[OutgoingAttachment.MAX_ATTACHMENTS + 1];
		for(int i = 0; i < tooMany.length; ++i)
			tooMany[i] = new OutgoingAttachment(new FreenetURI(CHK + i), new MimeType("text/plain"), 1);
		assertRejected(tooMany);
		post(Arrays.copyOf(tooMany, OutgoingAttachment.MAX_ATTACHMENTS));

		final String file = newFile("file.txt", "1").getStoredFile();
		assertRejected(new OutgoingAttachment(file, "too large", new MimeType("text/plain"), OutgoingAttachment.MAX_FILE_SIZE + 1));
		assertRejected(new OutgoingAttachment(file, "wrong size", new MimeType("text/plain"), 2));
		assertRejected(newFile("empty.txt", ""));

		// Without writing 65 MiB
		final OutgoingAttachment[] large = new OutgoingAttachment[3];
		for(int i = 0; i < large.length; ++i) {
			final String name = newFile("large", "").getStoredFile();
			final java.io.RandomAccessFile sparse = new java.io.RandomAccessFile(mFiles.getFile(name), "rw");
			sparse.setLength(OutgoingAttachment.MAX_FILE_SIZE);
			sparse.close();
			large[i] = new OutgoingAttachment(name, "large", new MimeType("text/plain"), OutgoingAttachment.MAX_FILE_SIZE);
		}
		assertRejected(large);
		post(large[0], large[1]);
	}

	/** For example the browser sent the form twice. */
	public void testFileOfAnotherMessage() throws Exception {
		final OutgoingAttachment file = newFile("file.txt", "1");
		final String id = post(file);
		assertRejected(new OutgoingAttachment(file.getStoredFile(), "file.txt", new MimeType("text/plain"), 1));
		final OutgoingAttachment twice = newFile("file.txt", "1");
		assertRejected(twice, new OutgoingAttachment(twice.getStoredFile(), "file.txt", new MimeType("text/plain"), 1));
		assertEquals(1, getMessage(id).getOutgoingAttachments().size());
	}

	private Connection getConnection() throws Exception {
		final Field connection = H2Database.class.getDeclaredField("mConnection");
		connection.setAccessible(true);
		return (Connection)connection.get(db);
	}

	private void execute(String sql) throws Exception {
		final Statement statement = getConnection().createStatement();
		statement.execute(sql);
		statement.close();
	}

	/** Nothing of the message must be stored, otherwise it would be sent without its files. */
	public void testFailedTransactions() throws Exception {
		final OutgoingAttachment file = newFile("file.txt", "1");
		execute("ALTER TABLE \"OUTGOING_ATTACHMENT\" ADD CONSTRAINT \"NO_ROWS\" CHECK(\"SIZE\" < 0)");
		try {
			post(file);
			fail();
		} catch(RuntimeException e) { }
		assertEquals(0, mMessageManager.countOwnMessages());
		assertEquals(0, countOutgoingAttachments());
		assertEquals("The form can be sent again", 1, getStoredFiles().size());
		execute("ALTER TABLE \"OUTGOING_ATTACHMENT\" DROP CONSTRAINT \"NO_ROWS\"");

		final String id = post(file);
		execute("ALTER TABLE \"ATTACHMENT\" ADD CONSTRAINT \"NO_ROWS\" CHECK(\"SIZE\" < 0)");
		try {
			mMessageManager.onAttachedFileInserted(file.getStoredFile(), new FreenetURI(CHK + "file.txt"));
			fail();
		} catch(RuntimeException e) { }
		assertEquals("It must be inserted again", 1, getStoredFiles().size());
		assertFalse(getMessage(id).getOutgoingAttachments().get(0).wasInserted());
		assertNull(getMessage(id).getAttachments());
		execute("ALTER TABLE \"ATTACHMENT\" DROP CONSTRAINT \"NO_ROWS\"");
		assertEquals(id, mMessageManager.onAttachedFileInserted(file.getStoredFile(), new FreenetURI(CHK + "file.txt")));
		assertComplete(id, "file.txt");
	}

	/** Version 0.5 did not have the table. */
	public void testDatabaseOfOlderVersion() throws Exception {
		final String id = mMessageManager.postMessage(null, null, mBoards, null, mAuthor, "title", null, "text",
			Arrays.asList(new Attachment(new FreenetURI(CHK + "file.txt"), new MimeType("text/plain"), 5))).getID();
		execute("DROP TABLE \"OUTGOING_ATTACHMENT\"");
		execute("DELETE FROM \"ROW_COUNTS\" WHERE \"TABLE_NAME\" = 'OUTGOING_ATTACHMENT'");
		getConnection().commit();
		restart();
		((H2Database)db).check();
		assertComplete(id, "file.txt");
		post(newFile("file.txt", "1"));
		restart();
		((H2Database)db).check();
		assertEquals(1, countOutgoingAttachments());
	}

	/** The user went back to version 0.5 for some time, which does not know the attachments: It sent one message, the user deleted the other. */
	public void testMessagesWhichAnOlderVersionSentOrDeleted() throws Exception {
		final String sent = post(newFile("file.txt", "1"));
		final String deleted = post(newFile("file.txt", "1"));
		mMessageManager.onOwnMessageInserted(sent, new FreenetURI(CHK));
		execute("DELETE FROM \"MESSAGE\" WHERE \"ID\" = '" + deleted + "'");
		getConnection().commit();
		restart();
		assertEquals(0, countOutgoingAttachments());
		assertEquals(0, getStoredFiles().size());
		assertTrue(getMessage(sent).wasInserted());
		assertEquals(1, mMessageManager.countOwnMessages());
	}
}
