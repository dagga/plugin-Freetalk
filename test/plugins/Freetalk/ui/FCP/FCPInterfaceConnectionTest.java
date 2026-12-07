/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import freenet.clients.fcp.FCPPluginConnection;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;
import freenet.support.io.ArrayBucket;

/**
 * Tests {@link FCPInterface#handlePluginFCPMessage(FCPPluginConnection, FCPPluginMessage)}: its
 * replies must have the same fields as the ones of the legacy
 * {@link FCPInterface#handle(PluginReplySender, SimpleFieldSet, Bucket, int)}, and carry the
 * Identifier of the request.
 */
public final class FCPInterfaceConnectionTest extends DatabaseBasedTest {

	/** Collects the messages which the server sends to the client. */
	private static final class ClientConnection implements FCPPluginConnection {
		final List<FCPPluginMessage> sent = new ArrayList<FCPPluginMessage>();
		boolean closed = false;

		@Override public void send(SendDirection direction, FCPPluginMessage message)
				throws IOException {
			assertEquals(SendDirection.ToClient, direction);
			send(message);
		}

		@Override public void send(FCPPluginMessage message) throws IOException {
			if(closed)
				throw new IOException("Closed");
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

	private static final class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

	private FCPInterface mFCP;

	private WoTOwnIdentity mOwnIdentity;

	@Override protected void setUp() throws Exception {
		super.setUp();

		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		mOwnIdentity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "nickname");
		mOwnIdentity.initializeTransient(mFreetalk);
		mOwnIdentity.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		mFreetalk.getMessageManager().getOrCreateBoard("eng.test");
		mFreetalk.getMessageManager().getOrCreateBoard("eng.test2");
		mFreetalk.getMessageManager().subscribeToBoard(mOwnIdentity, "eng.test");

		mFCP = new FCPInterface(mFreetalk);
	}

	private static SimpleFieldSet params(String... keysAndValues) {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		for(int i = 0; i < keysAndValues.length; i += 2)
			params.putOverwrite(keysAndValues[i], keysAndValues[i + 1]);
		return params;
	}

	/** @return The messages sent through the connection followed by the returned reply. */
	private List<FCPPluginMessage> handle(FCPPluginMessage request) {
		final ClientConnection connection = new ClientConnection();
		final FCPPluginMessage reply = mFCP.handlePluginFCPMessage(connection, request);
		final List<FCPPluginMessage> result = new ArrayList<FCPPluginMessage>(connection.sent);
		if(reply != null)
			result.add(reply);
		return result;
	}

	/**
	 * Sends the request through both APIs and checks that the replies have the same fields, and
	 * that the replies through the connection API carry the Identifier of the request.
	 *
	 * @return The replies through the connection API.
	 */
	private List<FCPPluginMessage> handleWithBothAPIs(SimpleFieldSet params) {
		final ReplyCollector legacyReplies = new ReplyCollector();
		mFCP.handle(legacyReplies, params, null, 2);

		final FCPPluginMessage request = FCPPluginMessage.construct(params, null);
		final List<FCPPluginMessage> replies = handle(request);

		assertEquals(legacyReplies.replies.size(), replies.size());
		for(int i = 0; i < replies.size(); ++i) {
			final FCPPluginMessage reply = replies.get(i);
			assertEquals(request.identifier, reply.identifier);
			assertTrue(reply.isReplyMessage());
			assertEquals(!"Error".equals(reply.params.get("Message")), (boolean)reply.success);
			assertNull(reply.errorCode);
			assertEquals(legacyReplies.replies.get(i).toOrderedString(), reply.params.toOrderedString());
		}
		return replies;
	}

	public void testListBoards() {
		final List<FCPPluginMessage> replies = handleWithBothAPIs(params("Message", "ListBoards"));
		assertEquals(3, replies.size());
		assertEquals("Board", replies.get(0).params.get("Message"));
		assertEquals("eng.test", replies.get(0).params.get("Name"));
		assertEquals("Board", replies.get(1).params.get("Message"));
		assertEquals("eng.test2", replies.get(1).params.get("Name"));
		assertEquals("EndListBoards", replies.get(2).params.get("Message"));
	}

	public void testListSubscribedBoards() {
		final List<FCPPluginMessage> replies = handleWithBothAPIs(
			params("Message", "ListSubscribedBoards", "OwnIdentityID", mOwnIdentity.getID()));
		assertEquals(2, replies.size());
		assertEquals("SubscribedBoard", replies.get(0).params.get("Message"));
		assertEquals("eng.test", replies.get(0).params.get("Name"));
		assertEquals("EndListSubscribedBoards", replies.get(1).params.get("Message"));
	}

	public void testListOwnIdentities() {
		final List<FCPPluginMessage> replies = handleWithBothAPIs(params("Message", "ListOwnIdentities"));
		assertEquals(2, replies.size());
		assertEquals("OwnIdentity", replies.get(0).params.get("Message"));
		assertEquals(mOwnIdentity.getID(), replies.get(0).params.get("ID"));
		assertEquals("EndListOwnIdentities", replies.get(1).params.get("Message"));
	}

	public void testStatus() {
		final List<FCPPluginMessage> replies = handleWithBothAPIs(params("Message", "Status"));
		assertEquals(1, replies.size());
		assertEquals("StatusReply", replies.get(0).params.get("Message"));
		assertEquals("0", replies.get(0).params.get("UnsentMessageCount"));
	}

	public void testErrors() {
		List<FCPPluginMessage> replies = handleWithBothAPIs(params("Message", "Foo"));
		assertEquals(1, replies.size());
		assertFalse(replies.get(0).success);
		assertEquals("Error", replies.get(0).params.get("Message"));
		assertEquals("Foo", replies.get(0).params.get("OriginalMessage"));
		assertEquals("Unknown message (Foo)", replies.get(0).params.get("Description"));

		replies = handleWithBothAPIs(params("Message", "ListThreads", "BoardName", "eng.test"));
		assertEquals(1, replies.size());
		assertFalse(replies.get(0).success);
		assertEquals("Missing mandatory parameter: OwnIdentityID",
			replies.get(0).params.get("Description"));

		// A failure which the reply reports in its own fields is no Error message.
		replies = handleWithBothAPIs(params("Message", "CreateBoard", "BoardName", "eng.test"));
		assertEquals(1, replies.size());
		assertTrue(replies.get(0).success);
		assertEquals("CreateBoardReply", replies.get(0).params.get("Message"));
		assertEquals("false", replies.get(0).params.get("BoardCreated"));
	}

	public void testPing() {
		final FCPPluginMessage request = FCPPluginMessage.construct(params("Message", "Ping"), null);
		final List<FCPPluginMessage> replies = handle(request);
		assertEquals(1, replies.size());
		assertEquals(request.identifier, replies.get(0).identifier);
		assertTrue(replies.get(0).success);
		assertEquals("Pong", replies.get(0).params.get("Message"));
		assertNotNull(replies.get(0).params.get("CurrentTime"));
	}

	/** A request with data only, which plugins can send, must be replied with an error. */
	public void testRequestWithoutParams() {
		final FCPPluginMessage request = FCPPluginMessage.construct(null, new ArrayBucket(new byte[1]));
		final List<FCPPluginMessage> replies = handle(request);
		assertEquals(1, replies.size());
		assertFalse(replies.get(0).success);
		assertEquals("Error", replies.get(0).params.get("Message"));
		assertEquals("null", replies.get(0).params.get("OriginalMessage"));
		assertEquals("Empty message received", replies.get(0).params.get("Description"));
	}

	/** Freetalk sends no messages which clients could reply to, so a reply must be ignored. */
	public void testReplyMessageIsIgnored() {
		final FCPPluginMessage request = FCPPluginMessage.construct(params("Message", "Ping"), null);
		final FCPPluginMessage reply = FCPPluginMessage.constructSuccessReply(request);
		assertEquals(0, handle(reply).size());
	}

	/** A terminated FCPInterface must reply with an error only, and not process the message. */
	public void testMessageAfterTerminate() {
		mFCP.terminate();
		final List<FCPPluginMessage> replies = handleWithBothAPIs(params("Message", "ListBoards"));
		assertEquals(1, replies.size());
		assertFalse(replies.get(0).success);
		assertEquals("Error", replies.get(0).params.get("Message"));
		assertEquals("ListBoards", replies.get(0).params.get("OriginalMessage"));
		assertEquals("Plugin is terminated", replies.get(0).params.get("Description"));
	}

	/** If the client disconnects, the remaining messages must not be sent. */
	public void testConnectionClosed() {
		final ClientConnection connection = new ClientConnection();
		connection.closed = true;
		final FCPPluginMessage reply = mFCP.handlePluginFCPMessage(connection,
			FCPPluginMessage.construct(params("Message", "ListBoards"), null));
		assertNull(reply);
		assertEquals(0, connection.sent.size());
	}
}
