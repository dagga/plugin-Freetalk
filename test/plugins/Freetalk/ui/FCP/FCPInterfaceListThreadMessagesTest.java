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
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;

/** Tests the FCP message ListThreadMessages of {@link FCPInterface}. */
public final class FCPInterfaceListThreadMessagesTest extends DatabaseBasedTest {

	private static final class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

	private WoTOwnIdentity mReader;
	private WoTOwnIdentity mAuthor;
	private Set<Board> mBoards;
	private int mMessageListIndex = 0;
	private long mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;

	private WoTMessage mThread0;
	private WoTMessage mThread0Reply;
	private WoTMessage mThread1;

	private WoTOwnIdentity createOwnIdentity(String requestSSK, String insertSSK, String nickname) throws Exception {
		final FreenetURI requestURI = new FreenetURI(requestSSK);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI,
			new FreenetURI(insertSSK), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeWithoutCommit();
		return identity;
	}

	/** Creates a message like it was downloaded, and stores it. Same as in WoTMessageManagerTest. */
	private WoTMessage receiveMessage(WoTMessage parent, WoTMessageURI threadURI) throws Exception {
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
		mFreetalk.getMessageManager().onMessageReceived(message);
		return message;
	}

	@Override protected void setUp() throws Exception {
		super.setUp();

		mReader = createOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"reader");
		mAuthor = createOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"author");
		Persistent.checkedCommit(db, this);

		mFreetalk.getMessageManager().getOrCreateBoard("eng.test");
		mFreetalk.getMessageManager().subscribeToBoard(mReader, "eng.test");
		mBoards = new HashSet<Board>();
		mBoards.add(mFreetalk.getMessageManager().getBoardByName("eng.test"));

		mThread0 = receiveMessage(null, null);
		mThread0Reply = receiveMessage(mThread0, mThread0.getURI());
		mThread1 = receiveMessage(null, null);
	}

	private List<String> listThreadMessages(String threadID) throws Exception {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "ListThreadMessages");
		params.putOverwrite("BoardName", "eng.test");
		params.putOverwrite("OwnIdentityID", mReader.getID());
		params.putOverwrite("SortByMessageDateAscending", "true");
		if(threadID != null)
			params.putOverwrite("ThreadID", threadID);
		final ReplyCollector replies = new ReplyCollector();
		new FCPInterface(mFreetalk).handle(replies, params, null, 2);

		final List<String> ids = new ArrayList<String>();
		for(int i = 0; i < replies.replies.size() - 1; ++i) {
			assertEquals("Message", replies.replies.get(i).get("Message"));
			ids.add(replies.replies.get(i).get("ID"));
		}
		assertEquals("EndListMessages", replies.replies.get(replies.replies.size() - 1).get("Message"));
		return ids;
	}

	public void testWithThreadID() throws Exception {
		final List<String> ids = listThreadMessages(mThread0.getID());
		assertEquals(2, ids.size());
		assertEquals(mThread0.getID(), ids.get(0));
		assertEquals(mThread0Reply.getID(), ids.get(1));
	}

	/** ThreadID is documented as optional: without it, all messages of the board are listed. */
	public void testWithoutThreadID() throws Exception {
		final List<String> ids = listThreadMessages(null);
		assertEquals(3, ids.size());
		assertEquals(mThread0.getID(), ids.get(0));
		assertEquals(mThread0Reply.getID(), ids.get(1));
		assertEquals(mThread1.getID(), ids.get(2));
	}
}
