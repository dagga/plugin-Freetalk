/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageList;
import plugins.Freetalk.WoT.WoTMessageURI;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;
import freenet.support.io.ArrayBucket;

/** Tests the parameters ParentThreadID and ParentID of the FCP message PutMessage of {@link FCPInterface}. */
public final class FCPInterfacePutMessageTest extends DatabaseBasedTest {

	private static final class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

	private WoTOwnIdentity mPoster;
	private WoTOwnIdentity mAuthor;
	private Set<Board> mBoards;

	private WoTMessage mThread;
	private WoTMessage mReply;

	private WoTOwnIdentity createOwnIdentity(String requestSSK, String insertSSK, String nickname) throws Exception {
		final FreenetURI requestURI = new FreenetURI(requestSSK);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI,
			new FreenetURI(insertSSK), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeWithoutCommit();
		return identity;
	}

	/** Creates a message like it was downloaded, and stores it. Same as in WoTMessageManagerTest. */
	private WoTMessage receiveMessage(WoTMessage parent, WoTMessageURI threadURI, int listIndex, long date) throws Exception {
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final UUID uuid = UUID.randomUUID();
		final FreenetURI listURI = WoTMessageList.assembleURI(mAuthor.getRequestURI(), listIndex);
		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + uuid);
		uri.initializeTransient(mFreetalk);

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(uri.getMessageID()), freenetURI,
			mBoards.iterator().next(), new Date(date)));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mAuthor, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, freenetURI, MessageID.construct(uri.getMessageID()),
			threadURI, parent != null ? parent.getURI() : null, mBoards, mBoards.iterator().next(), mAuthor,
			"title " + uuid, new Date(date), "text " + uuid, null);
		message.initializeTransient(mFreetalk);
		mFreetalk.getMessageManager().onMessageReceived(message);
		return message;
	}

	@Override protected void setUp() throws Exception {
		super.setUp();

		mPoster = createOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"poster");
		mAuthor = createOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"author");
		Persistent.checkedCommit(db, this);

		mFreetalk.getMessageManager().getOrCreateBoard("eng.test");
		mFreetalk.getMessageManager().subscribeToBoard(mPoster, "eng.test");
		mBoards = new HashSet<Board>();
		mBoards.add(mFreetalk.getMessageManager().getBoardByName("eng.test"));

		final long yesterday = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;
		mThread = receiveMessage(null, null, 0, yesterday);
		mReply = receiveMessage(mThread, mThread.getURI(), 1, yesterday + 1000);
	}

	private SimpleFieldSet putMessage(String parentThreadID, String parentID) throws Exception {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "PutMessage");
		params.putOverwrite("TargetBoards", "eng.test");
		params.putOverwrite("AuthorIdentityID", mPoster.getID());
		params.putOverwrite("Title", "test");
		if(parentThreadID != null)
			params.putOverwrite("ParentThreadID", parentThreadID);
		if(parentID != null)
			params.putOverwrite("ParentID", parentID);
		final ReplyCollector replies = new ReplyCollector();
		new FCPInterface(mFreetalk).handle(replies, params, new ArrayBucket("text".getBytes("UTF-8")), 2);
		assertEquals(1, replies.replies.size());
		assertEquals("PutMessageReply", replies.replies.get(0).get("Message"));
		return replies.replies.get(0);
	}

	private List<WoTOwnMessage> postedMessages() {
		return new ArrayList<WoTOwnMessage>(mFreetalk.getMessageManager().getNotInsertedOwnMessages());
	}

	public void testNewThread() throws Exception {
		assertEquals("true", putMessage(null, null).get("MessageEnqueued"));
		assertEquals(1, postedMessages().size());
		assertTrue(postedMessages().get(0).isThread());
	}

	public void testReplyToThread() throws Exception {
		assertEquals("true", putMessage(mThread.getID(), null).get("MessageEnqueued"));
		assertEquals(1, postedMessages().size());
		assertEquals(mThread.getID(), postedMessages().get(0).getThreadID());
		assertEquals(mThread.getID(), postedMessages().get(0).getParentID());
	}

	public void testReplyToMessageInThread() throws Exception {
		assertEquals("true", putMessage(mThread.getID(), mReply.getID()).get("MessageEnqueued"));
		assertEquals(1, postedMessages().size());
		assertEquals(mThread.getID(), postedMessages().get(0).getThreadID());
		assertEquals(mReply.getID(), postedMessages().get(0).getParentID());
	}

	/** ParentID without ParentThreadID is invalid: the thread of the reply would be unknown. It must be refused, not
	 *  turned into a new thread. */
	public void testParentIDWithoutParentThreadID() throws Exception {
		final SimpleFieldSet reply = putMessage(null, mReply.getID());
		assertEquals("false", reply.get("MessageEnqueued"));
		assertEquals("ParentID requires ParentThreadID", reply.get("ErrorDescription"));
		assertEquals(0, postedMessages().size());
	}
}
