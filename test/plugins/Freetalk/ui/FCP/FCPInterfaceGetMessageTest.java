/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.util.ArrayList;
import java.util.List;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import freenet.keys.FreenetURI;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;

/** Tests the FCP message GetMessage of {@link FCPInterface}. */
public final class FCPInterfaceGetMessageTest extends DatabaseBasedTest {

	private static final class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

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
		mFreetalk.getMessageManager().subscribeToBoard(mOwnIdentity, "eng.test");
	}

	/** An unknown MessageIndex must be reported with a description which names it. */
	public void testUnknownMessageIndex() throws Exception {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "GetMessage");
		params.putOverwrite("BoardName", "eng.test");
		params.putOverwrite("OwnIdentityID", mOwnIdentity.getID());
		params.put("MessageIndex", 5);
		final ReplyCollector replies = new ReplyCollector();
		new FCPInterface(mFreetalk).handle(replies, params, null, 2);

		assertEquals(1, replies.replies.size());
		final SimpleFieldSet reply = replies.replies.get(0);
		assertEquals("Error", reply.get("Message"));
		assertEquals("GetMessage", reply.get("OriginalMessage"));
		assertEquals("Unknown MessageIndex 5", reply.get("Description"));
	}
}
