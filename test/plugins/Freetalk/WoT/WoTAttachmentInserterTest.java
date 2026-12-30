/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import freenet.client.InsertException;
import freenet.client.InsertException.InsertExceptionMode;
import freenet.client.async.BaseClientPutter;
import freenet.client.async.ClientPutCallback;
import freenet.client.async.ClientPutter;
import freenet.keys.FreenetURI;
import freenet.node.RequestClient;
import freenet.node.RequestClientBuilder;
import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.util.MimeType;

/** Tests {@link WoTAttachmentInserter} with a client which does not insert anything. */
public final class WoTAttachmentInserterTest extends DatabaseBasedTest {

	private static final String CHK = "CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/";

	private WoTMessageManager mMessageManager;
	private WoTOwnIdentity mAuthor;
	private Set<Board> mBoards;

	/** Key = name of the file. */
	private final Map<String, BaseClientPutter> mRunning = new HashMap<String, BaseClientPutter>();
	/** The names of the files whose insert was started, in this order. */
	private final List<String> mStarted = new ArrayList<String>();
	private final List<String> mCancelled = new ArrayList<String>();
	private final List<String> mCompleteMessages = new ArrayList<String>();
	private byte[] mLastCryptoKey;
	private InsertException mFailureAtStart;

	private WoTAttachmentInserter mInserter;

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
		start();
	}

	private void start() throws Exception {
		mMessageManager = mFreetalk.getMessageManager();
		mAuthor = (WoTOwnIdentity)mFreetalk.getIdentityManager().getOwnIdentity(mAuthor.getID());
		mBoards = new HashSet<Board>(Collections.singleton(mMessageManager.getBoardByName("eng.test")));
		mMessageManager.checkOutgoingAttachments(Collections.<String>emptySet());
		mRunning.clear();
		mStarted.clear();
		mInserter = new WoTAttachmentInserter(mFreetalk, new FakeClient(), mCompleteMessages::add, null, new Random());
	}

	private final class FakeClient implements WoTAttachmentInserter.Client {
		@Override public BaseClientPutter create(File content, OutgoingAttachment attachment, ClientPutCallback callback) {
			assertEquals(attachment.getSize(), content.length());
			mLastCryptoKey = attachment.getCryptoKey();
			final String name = attachment.getFilename();
			// The one of the message manager is null in unit tests
			final RequestClient requestClient = new RequestClientBuilder().build();
			final ClientPutCallback unused = (ClientPutCallback)Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ClientPutCallback.class }, (proxy, method, arguments) -> requestClient);
			return new ClientPutter(unused, null, FreenetURI.EMPTY_CHK_URI, null, null, (short)0, false, name, false, null, mLastCryptoKey, -1) {
				@Override public FreenetURI getURI() {
					try {
						return new FreenetURI(CHK + name);
					} catch(MalformedURLException e) {
						throw new RuntimeException(e);
					}
				}

				@Override public String toString() {
					return name;
				}
			};
		}

		@Override public void start(BaseClientPutter insert) throws InsertException {
			mStarted.add(insert.toString());
			if(mFailureAtStart != null)
				throw mFailureAtStart;
			mRunning.put(insert.toString(), insert);
		}

		/** As the node: Calls onFailure() before it returns. */
		@Override public void cancel(BaseClientPutter insert) {
			mCancelled.add(insert.toString());
			mRunning.remove(insert.toString());
			mInserter.onFailure(new InsertException(InsertExceptionMode.CANCELLED), insert);
		}
	}

	private String post(String... filenames) throws Exception {
		final List<OutgoingAttachment> attachments = new ArrayList<OutgoingAttachment>();
		for(String filename : filenames) {
			attachments.add(new OutgoingAttachment(mFreetalk.getAttachmentFiles().store(new ByteArrayInputStream(new byte[5]), 5), filename,
				new MimeType("text/plain"), 5));
		}
		return mMessageManager.postMessageWithFiles(null, null, mBoards, null, mAuthor, "title", null, "text", attachments).getID();
	}

	private OwnMessage getMessage(String id) throws Exception {
		return mMessageManager.getOwnMessage(id);
	}

	private void succeed(String filename) {
		mInserter.onSuccess(mRunning.remove(filename));
	}

	private void fail(String filename, InsertExceptionMode mode) {
		mInserter.onFailure(new InsertException(mode), mRunning.remove(filename));
	}

	private void assertRunning(String... filenames) {
		assertEquals(new HashSet<String>(Arrays.asList(filenames)), mRunning.keySet());
	}

	private Set<String> getMessagesToInsert() {
		final Set<String> result = new HashSet<String>();
		for(OwnMessage message : mMessageManager.getMessagesToInsert())
			result.add(message.getID());
		return result;
	}

	public void testMessageIsSentAfterItsFiles() throws Exception {
		final String id = post("1", "2");
		final String other = post();
		assertEquals("It does not delay others", Collections.singleton(other), getMessagesToInsert());

		mInserter.insertFiles();
		mInserter.insertFiles(); // Not twice
		assertEquals(Arrays.asList("1", "2"), mStarted);
		succeed("2");
		assertTrue(mCompleteMessages.isEmpty());
		assertEquals(Collections.singleton(other), getMessagesToInsert());
		succeed("1");
		assertEquals(Collections.singletonList(id), mCompleteMessages);
		assertEquals(new HashSet<String>(Arrays.asList(id, other)), getMessagesToInsert());
		assertEquals("1", getMessage(id).getAttachments()[0].getFilename());

		mInserter.insertFiles();
		assertRunning();
	}

	public void testNumberOfInsertsIsLimited() throws Exception {
		post("1", "2");
		post("3", "4");
		mInserter.insertFiles();
		assertRunning("1", "2", "3");
		succeed("1");
		mInserter.insertFiles();
		assertRunning("2", "3", "4");
	}

	/** A file which is tried again and again does not prevent the insert of the others. */
	public void testFailure() throws Exception {
		final String id = post("1", "2", "3", "4");
		mInserter.insertFiles();
		fail("1", InsertExceptionMode.ROUTE_NOT_FOUND);
		assertEquals(InsertExceptionMode.ROUTE_NOT_FOUND, getMessage(id).getOutgoingAttachments().get(0).getInsertError());
		mInserter.insertFiles();
		assertRunning("2", "3", "4");
		fail("2", InsertExceptionMode.CANCELLED); // The node is shutting down, not an error
		assertNull(getMessage(id).getOutgoingAttachments().get(1).getInsertError());
		mInserter.insertFiles();
		assertRunning("3", "4");

		final byte[] key = getMessage(id).getOutgoingAttachments().get(0).getCryptoKey();
		reopenDatabase();
		start();
		mInserter.insertFiles();
		assertRunning("1", "2", "3");
		assertEquals("Still shown until it succeeds", InsertExceptionMode.ROUTE_NOT_FOUND, getMessage(id).getOutgoingAttachments().get(0).getInsertError());
		succeed("1");
		assertNull(getMessage(id).getOutgoingAttachments().get(0).getInsertError());
		assertTrue(Arrays.equals(key, getMessage(id).getOutgoingAttachments().get(0).getCryptoKey()));
	}

	public void testRetryDelay() {
		assertEquals(5 * 60 * 1000, WoTAttachmentInserter.getRetryDelay(0));
		assertEquals(10 * 60 * 1000, WoTAttachmentInserter.getRetryDelay(1));
		assertEquals(60 * 60 * 1000, WoTAttachmentInserter.getRetryDelay(4));
		assertEquals(60 * 60 * 1000, WoTAttachmentInserter.getRetryDelay(Integer.MAX_VALUE));
	}

	public void testFailureAtStart() throws Exception {
		final String id = post("1");
		mFailureAtStart = new InsertException(InsertExceptionMode.BUCKET_ERROR);
		mInserter.insertFiles();
		mInserter.insertFiles();
		assertEquals(Arrays.asList("1"), mStarted);
		assertEquals(InsertExceptionMode.BUCKET_ERROR, getMessage(id).getOutgoingAttachments().get(0).getInsertError());
		assertFalse(getMessagesToInsert().contains(id));
	}

	/** After a restart the file is inserted from the beginning, with the same key and therefore the same URI. */
	public void testRestart() throws Exception {
		post("1");
		mInserter.insertFiles();
		final byte[] key = mLastCryptoKey;
		assertEquals(32, key.length);
		final BaseClientPutter old = mRunning.get("1");
		mInserter.terminateInserts();
		assertEquals(Arrays.asList("1"), mCancelled);
		mInserter.insertFiles();
		assertRunning();
		mInserter.onSuccess(old); // Too late, the database may be closed already
		assertTrue(mCompleteMessages.isEmpty());

		reopenDatabase();
		start();
		mInserter.insertFiles();
		assertRunning("1");
		assertTrue(Arrays.equals(key, mLastCryptoKey));
	}

	public void testDeletedMessage() throws Exception {
		final String id = post("1", "2"), other = post("3");
		mInserter.insertFiles();
		final BaseClientPutter deleted = mRunning.get("1");
		mInserter.abortInserts(getMessage(id));
		assertRunning("3");
		mMessageManager.deleteUnsentMessagesExcept(Collections.singleton(other));
		mInserter.onSuccess(deleted); // It finished at the same time
		mInserter.insertFiles();
		assertRunning("3");
		assertTrue(mCompleteMessages.isEmpty());
	}

	/** The messages are deleted without calling abortInserts() then. */
	public void testDeletedIdentity() throws Exception {
		post("1");
		mInserter.insertFiles();
		mMessageManager.beforeIdentityDeletion(mAuthor);
		mInserter.insertFiles();
		assertEquals(Arrays.asList("1"), mCancelled);
		assertRunning();
	}

	/** The other files of the message would be useless, but other messages are not affected. */
	public void testMissingFile() throws Exception {
		final String id = post("1", "2");
		post("3");
		mFreetalk.getAttachmentFiles().delete(getMessage(id).getOutgoingAttachments().get(0).getStoredFile());
		mInserter.insertFiles();
		assertTrue(getMessage(id).getOutgoingAttachments().get(0).isFileMissing());
		assertFalse(mStarted.contains("1"));
		assertTrue(mStarted.contains("3"));
		assertFalse(getMessagesToInsert().contains(id));

		reopenDatabase();
		start();
		mInserter.insertFiles();
		assertRunning("3");
	}

	/** Messages without files must not wake up the inserter. */
	public void testListener() throws Exception {
		final int[] calls = new int[1];
		mMessageManager.setFilesToInsertListener(() -> {
			assertFalse(Thread.holdsLock(mMessageManager));
			++calls[0];
		});
		post();
		assertEquals(0, calls[0]);
		post("1", "2");
		assertEquals(1, calls[0]);
	}
}
