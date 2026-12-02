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

/** Tests the FCP message PutMessage of {@link FCPInterface} when replying in a thread whose first message
 *  was not downloaded. */
public final class FCPInterfacePutMessageReplyTest extends DatabaseBasedTest {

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
	private int mMessageListIndex = 0;
	private long mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;

	/** Thread which was NOT downloaded. */
	private WoTMessage mMissingThread;
	/** Downloaded reply in {@link #mMissingThread}. */
	private WoTMessage mReply;
	/** Downloaded thread, unrelated to {@link #mMissingThread}. */
	private WoTMessage mOtherThread;

	private WoTOwnIdentity createOwnIdentity(String requestSSK, String insertSSK, String nickname) throws Exception {
		final FreenetURI requestURI = new FreenetURI(requestSSK);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI,
			new FreenetURI(insertSSK), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeWithoutCommit();
		return identity;
	}

	/** Creates a message like WoTMessageManagerTest does. If received is true, it is stored like a downloaded one. */
	private WoTMessage createMessage(WoTMessage parent, WoTMessageURI threadURI, boolean received) throws Exception {
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final UUID uuid = UUID.randomUUID();
		final FreenetURI listURI = WoTMessageList.assembleURI(mAuthor.getRequestURI(), mMessageListIndex++);
		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + uuid);
		uri.initializeTransient(mFreetalk);
		mLastMessageDate += 1000;
		final Date date = new Date(mLastMessageDate);

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(uri.getMessageID()), freenetURI,
			mBoards.iterator().next(), date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mAuthor, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, freenetURI, MessageID.construct(uri.getMessageID()),
			threadURI, parent != null ? parent.getURI() : null, mBoards, mBoards.iterator().next(), mAuthor,
			"title " + uuid, date, "text " + uuid, null);
		message.initializeTransient(mFreetalk);
		if(received)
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

		mMissingThread = createMessage(null, null, false);
		mReply = createMessage(mMissingThread, mMissingThread.getURI(), true);
		mOtherThread = createMessage(null, null, true);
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

	/** Replying to a downloaded message of a thread whose first message is missing works, like on the web interface. */
	public void testReplyInThreadWithMissingRoot() throws Exception {
		final SimpleFieldSet reply = putMessage(mMissingThread.getID(), mReply.getID());
		assertEquals(reply.get("ErrorDescription"), "true", reply.get("MessageEnqueued"));
		assertEquals(1, postedMessages().size());
		assertEquals(mMissingThread.getID(), postedMessages().get(0).getThreadID());
		assertEquals(mReply.getID(), postedMessages().get(0).getParentID());
	}

	/** Without ParentID the URI of the missing thread is unknown. */
	public void testReplyToMissingRootWithoutParentID() throws Exception {
		final SimpleFieldSet reply = putMessage(mMissingThread.getID(), null);
		assertEquals("false", reply.get("MessageEnqueued"));
		assertEquals("Message specified by ParentThreadID was not found.", reply.get("ErrorDescription"));
		assertEquals(0, postedMessages().size());
	}

	/** The parent must be in the missing thread. */
	public void testParentNotInMissingThread() throws Exception {
		final SimpleFieldSet reply = putMessage(mMissingThread.getID(), mOtherThread.getID());
		assertEquals("false", reply.get("MessageEnqueued"));
		assertEquals("Message specified by ParentID is not in the thread specified by ParentThreadID",
			reply.get("ErrorDescription"));
		assertEquals(0, postedMessages().size());
	}
}
