/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import freenet.clients.fcp.FCPPluginConnection;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;
import freenet.support.io.ArrayBucket;

/**
 * Tests that {@link FCPInterface} frees the data Bucket of a request once it has handled it, with
 * both APIs and also if handling the request fails: nobody else frees it, and fred logs
 * "TempBucket not freed" for each TempBucket which is garbage collected without being freed.
 */
public final class FCPInterfaceFreeDataTest extends DatabaseBasedTest {

	/** Records how often it is freed, and refuses to be read once it is freed. */
	private static class RecordingBucket extends ArrayBucket {
		int freeCount = 0;

		RecordingBucket(String text) throws IOException {
			super(text.getBytes("UTF-8"));
		}

		@Override public InputStream getInputStream() throws IOException {
			assertEquals("The data must not be read after it is freed", 0, freeCount);
			return super.getInputStream();
		}

		@Override public void free() {
			++freeCount;
			super.free();
		}
	}

	/** Fails when the message text is read. */
	private static final class UnreadableBucket extends RecordingBucket {
		UnreadableBucket() throws IOException {
			super("text");
		}

		@Override public InputStream getInputStream() throws IOException {
			throw new IOException("Test: reading fails");
		}
	}

	private static class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

	/** Collects the messages which the server sends to the client. */
	private static final class ClientConnection implements FCPPluginConnection {
		final List<FCPPluginMessage> sent = new ArrayList<FCPPluginMessage>();

		@Override public void send(SendDirection direction, FCPPluginMessage message) {
			send(message);
		}

		@Override public void send(FCPPluginMessage message) {
			sent.add(message);
		}

		@Override public FCPPluginMessage sendSynchronous(SendDirection direction,
				FCPPluginMessage message, long timeoutNanoSeconds) {
			throw new UnsupportedOperationException();
		}

		@Override public FCPPluginMessage sendSynchronous(FCPPluginMessage message,
				long timeoutNanoSeconds) {
			throw new UnsupportedOperationException();
		}

		@Override public UUID getID() {
			return null;
		}
	}

	private FCPInterface mFCP;

	private WoTOwnIdentity mPoster;

	@Override protected void setUp() throws Exception {
		super.setUp();

		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		mPoster = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "poster");
		mPoster.initializeTransient(mFreetalk);
		mPoster.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		mFreetalk.getMessageManager().getOrCreateBoard("eng.test");
		mFreetalk.getMessageManager().subscribeToBoard(mPoster, "eng.test");

		mFCP = new FCPInterface(mFreetalk);
	}

	private SimpleFieldSet putMessageParams(String authorID) {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "PutMessage");
		params.putOverwrite("TargetBoards", "eng.test");
		params.putOverwrite("AuthorIdentityID", authorID);
		params.putOverwrite("Title", "test");
		return params;
	}

	private static SimpleFieldSet params(String... keysAndValues) {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		for(int i = 0; i < keysAndValues.length; i += 2)
			params.putOverwrite(keysAndValues[i], keysAndValues[i + 1]);
		return params;
	}

	/** Sends the request through the legacy API. @return The replies. */
	private List<SimpleFieldSet> handleLegacy(SimpleFieldSet params, Bucket data) {
		final ReplyCollector replies = new ReplyCollector();
		mFCP.handle(replies, params, data, 2);
		return replies.replies;
	}

	/** Sends the request through the FCPPluginConnection API. @return The replies. */
	private List<FCPPluginMessage> handleConnection(SimpleFieldSet params, Bucket data) {
		final ClientConnection connection = new ClientConnection();
		final FCPPluginMessage reply =
			mFCP.handlePluginFCPMessage(connection, FCPPluginMessage.construct(params, data));
		final List<FCPPluginMessage> result = new ArrayList<FCPPluginMessage>(connection.sent);
		if(reply != null)
			result.add(reply);
		return result;
	}

	private List<WoTOwnMessage> postedMessages() {
		return new ArrayList<WoTOwnMessage>(mFreetalk.getMessageManager().getNotInsertedOwnMessages());
	}

	public void testPutMessageFreesDataLegacy() throws Exception {
		final RecordingBucket data = new RecordingBucket("hello");
		final List<SimpleFieldSet> replies = handleLegacy(putMessageParams(mPoster.getID()), data);
		assertEquals(1, replies.size());
		assertEquals("true", replies.get(0).get("MessageEnqueued"));
		assertEquals(1, data.freeCount);
		// The text was read before the data was freed.
		assertEquals(1, postedMessages().size());
		assertEquals("hello", postedMessages().get(0).getText());
	}

	public void testPutMessageFreesDataConnection() throws Exception {
		final RecordingBucket data = new RecordingBucket("hello");
		final List<FCPPluginMessage> replies = handleConnection(putMessageParams(mPoster.getID()), data);
		assertEquals(1, replies.size());
		assertEquals("true", replies.get(0).params.get("MessageEnqueued"));
		assertEquals(1, data.freeCount);
		assertEquals(1, postedMessages().size());
		assertEquals("hello", postedMessages().get(0).getText());
	}

	/** A PutMessage which is refused must free its data too. */
	public void testRefusedPutMessageFreesData() throws Exception {
		RecordingBucket data = new RecordingBucket("hello");
		final List<SimpleFieldSet> legacyReplies = handleLegacy(putMessageParams("unknown"), data);
		assertEquals("false", legacyReplies.get(0).get("MessageEnqueued"));
		assertEquals(1, data.freeCount);

		data = new RecordingBucket("hello");
		final List<FCPPluginMessage> replies = handleConnection(putMessageParams("unknown"), data);
		assertEquals("false", replies.get(0).params.get("MessageEnqueued"));
		assertEquals(1, data.freeCount);

		assertEquals(0, postedMessages().size());
	}

	/** The data must be freed if reading it fails. */
	public void testUnreadableDataIsFreed() throws Exception {
		RecordingBucket data = new UnreadableBucket();
		final List<SimpleFieldSet> legacyReplies = handleLegacy(putMessageParams(mPoster.getID()), data);
		assertEquals("false", legacyReplies.get(0).get("MessageEnqueued"));
		assertEquals(1, data.freeCount);

		data = new UnreadableBucket();
		final List<FCPPluginMessage> replies = handleConnection(putMessageParams(mPoster.getID()), data);
		assertEquals("false", replies.get(0).params.get("MessageEnqueued"));
		assertEquals(1, data.freeCount);

		assertEquals(0, postedMessages().size());
	}

	/** The data must be freed if handling the request throws an unexpected exception. */
	public void testDataIsFreedIfHandlingThrows() throws Exception {
		final RecordingBucket data = new RecordingBucket("hello");
		final ReplyCollector throwingReplySender = new ReplyCollector() {
			@Override public void send(SimpleFieldSet params, Bucket bucket) {
				throw new IllegalStateException("Test: sending the reply fails");
			}
		};
		try {
			mFCP.handle(throwingReplySender, putMessageParams(mPoster.getID()), data, 2);
			fail("The exception of the reply sender should be thrown");
		} catch(final IllegalStateException e) {
			assertEquals("Test: sending the reply fails", e.getMessage());
		}
		assertEquals(1, data.freeCount);
	}

	/** Data sent with a request which does not use it, or which is refused, is freed too. */
	public void testDataOfOtherRequestsIsFreed() throws Exception {
		RecordingBucket data = new RecordingBucket("hello");
		assertEquals("Pong", handleLegacy(params("Message", "Ping"), data).get(0).get("Message"));
		assertEquals(1, data.freeCount);

		data = new RecordingBucket("hello");
		assertEquals("Pong", handleConnection(params("Message", "Ping"), data).get(0).params.get("Message"));
		assertEquals(1, data.freeCount);

		data = new RecordingBucket("hello");
		assertEquals("Error", handleConnection(params("Message", "Foo"), data).get(0).params.get("Message"));
		assertEquals(1, data.freeCount);

		data = new RecordingBucket("hello");
		assertEquals("Error", handleConnection(null, data).get(0).params.get("Message"));
		assertEquals(1, data.freeCount);
	}

	public void testDataIsFreedAfterTerminate() throws Exception {
		mFCP.terminate();
		RecordingBucket data = new RecordingBucket("hello");
		assertEquals("Error", handleLegacy(putMessageParams(mPoster.getID()), data).get(0).get("Message"));
		assertEquals(1, data.freeCount);

		data = new RecordingBucket("hello");
		assertEquals("Error",
			handleConnection(putMessageParams(mPoster.getID()), data).get(0).params.get("Message"));
		assertEquals(1, data.freeCount);
	}

	/** The data of a reply message, which Freetalk ignores, is freed too. */
	public void testDataOfIgnoredReplyMessageIsFreed() throws Exception {
		final RecordingBucket data = new RecordingBucket("hello");
		final FCPPluginMessage request = FCPPluginMessage.construct(params("Message", "Ping"), null);
		final FCPPluginMessage reply = FCPPluginMessage.constructReplyMessage(request, null, data, true,
			null, null);
		assertNull(mFCP.handlePluginFCPMessage(new ClientConnection(), reply));
		assertEquals(1, data.freeCount);
	}
}
