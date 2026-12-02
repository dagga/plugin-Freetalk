/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.FCP;

import java.util.ArrayList;
import java.util.List;

import plugins.Freetalk.DatabaseBasedTest;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;

/** Tests {@link FCPInterface#handle(PluginReplySender, SimpleFieldSet, Bucket, int)} after
 *  {@link FCPInterface#terminate()}. */
public final class FCPInterfaceTerminateTest extends DatabaseBasedTest {

	private static final class ReplyCollector extends PluginReplySender {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();

		ReplyCollector() {
			super("plugins.Freetalk.Freetalk", "test", "test");
		}

		@Override public void send(SimpleFieldSet params, Bucket bucket) {
			replies.add(params);
		}
	}

	/** A terminated FCPInterface must reply with an error only, and not process the message. */
	public void testMessageAfterTerminate() throws Exception {
		final FCPInterface fcp = new FCPInterface(mFreetalk);
		fcp.terminate();

		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "Ping");
		final ReplyCollector replies = new ReplyCollector();
		fcp.handle(replies, params, null, 2);

		assertEquals(1, replies.replies.size());
		assertEquals("Error", replies.replies.get(0).get("Message"));
		assertEquals("Ping", replies.replies.get(0).get("OriginalMessage"));
		assertEquals("Plugin is terminated", replies.replies.get(0).get("Description"));
	}
}
