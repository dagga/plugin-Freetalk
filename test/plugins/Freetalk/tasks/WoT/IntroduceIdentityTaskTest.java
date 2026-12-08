/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.tasks.WoT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import freenet.keys.FreenetURI;
import freenet.support.Logger;
import freenet.support.Logger.LogLevel;
import freenet.support.LoggerHook;

/**
 * Tests {@link IntroduceIdentityTask#process()} when the amount of trusters of the owner was not fetched from WoT, because WoT is not
 * loaded or did not reply yet: It must try again later without logging an error.
 */
public final class IntroduceIdentityTaskTest extends DatabaseBasedTest {

	/** Collects the messages which the {@link IntroduceIdentityTask}s log. */
	private static final class MessageCollector extends LoggerHook {
		final List<String> messages = new ArrayList<String>();
		final List<String> errors = new ArrayList<String>();

		MessageCollector() {
			super(LogLevel.NORMAL);
		}

		@Override public synchronized void log(Object o, Class<?> source, String message,
				Throwable e, LogLevel priority) {
			if(priority == LogLevel.ERROR)
				errors.add(message + (e != null ? ": " + e : ""));
			else if(o instanceof IntroduceIdentityTask)
				messages.add(message);
		}
	}

	public void testUnknownTrusterCount() throws Exception {
		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		final WoTOwnIdentity owner = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "owner");
		owner.initializeTransient(mFreetalk);
		owner.storeWithoutCommit();
		mFreetalk.getTaskManager().storeTaskWithoutCommit(new IntroduceIdentityTask(owner));
		Persistent.checkedCommit(db, this);

		final WoTMessageManager messageManager = mFreetalk.getMessageManager();
		final Board board = messageManager.getOrCreateBoard("eng.test");
		final Set<Board> boards = new HashSet<Board>(Collections.singleton(board));

		final MessageCollector collector = new MessageCollector();
		Logger.globalAddHook(collector);
		try {
			// The identity manager of the unit tests has no truster counts. In unit tests, posting processes the tasks of the author at
			// once, and the task needs to know the amount of trusters only if the owner posted a message.
			messageManager.postMessage(null, null, boards, board, owner, "title", null, "text", null);
		} finally {
			Logger.globalRemoveHook(collector);
			Logger.destroyChainIfEmpty();
		}

		assertEquals(new ArrayList<String>(), collector.errors);
		assertEquals(1, collector.messages.size());
		assertTrue(collector.messages.get(0), collector.messages.get(0).contains("was not fetched from WoT yet, trying again in 10 minutes"));
	}
}
