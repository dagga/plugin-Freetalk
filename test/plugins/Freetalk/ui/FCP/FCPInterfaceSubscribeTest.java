/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.util.ArrayList;
import java.util.List;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;

/** Tests the FCP messages SubscribeToBoard and UnsubscribeFromBoard of {@link FCPInterface}. */
public final class FCPInterfaceSubscribeTest extends DatabaseBasedTest {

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

		mFCP = new FCPInterface(mFreetalk);
	}

	private SimpleFieldSet sendSingle(String message) throws Exception {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", message);
		params.putOverwrite("BoardName", "eng.test");
		params.putOverwrite("ID", mOwnIdentity.getID());
		final ReplyCollector replies = new ReplyCollector();
		mFCP.handle(replies, params, null, 2);
		assertEquals(1, replies.replies.size());
		return replies.replies.get(0);
	}

	public void testSubscribeAndUnsubscribe() throws Exception {
		SimpleFieldSet reply = sendSingle("SubscribeToBoard");
		assertEquals("SubscribeToBoardReply", reply.get("Message"));
		assertEquals("eng.test", reply.get("BoardName"));
		assertEquals("true", reply.get("Subscribed"));
		mFreetalk.getMessageManager().getSubscription(mOwnIdentity, "eng.test"); // Throws if not subscribed

		reply = sendSingle("UnsubscribeFromBoard");
		assertEquals("UnsubscribeFromBoardReply", reply.get("Message"));
		assertEquals("eng.test", reply.get("BoardName"));
		assertEquals("true", reply.get("Unsubscribed"));
		try {
			mFreetalk.getMessageManager().getSubscription(mOwnIdentity, "eng.test");
			fail("Still subscribed");
		} catch(NoSuchBoardException e) {}
	}

	/** Failures are still reported by an Error message. */
	public void testUnsubscribeWithoutSubscription() throws Exception {
		final SimpleFieldSet reply = sendSingle("UnsubscribeFromBoard");
		assertEquals("Error", reply.get("Message"));
		assertEquals("UnsubscribeFromBoard", reply.get("OriginalMessage"));
	}
}
