/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.tasks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import freenet.keys.FreenetURI;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.WoT.WoTOwnIdentity;

/** Tests the boards to which a new own identity is subscribed. */
public final class SubscribeToDefaultBoardsTaskTest extends DatabaseBasedTest {

	private WoTOwnIdentity addOwnIdentity(boolean autoSubscribe) throws Exception {
		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "new",
			autoSubscribe, false);
		identity.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			identity.storeWithoutCommit();
			mFreetalk.getMessageManager().onNewOwnIdentityAdded(identity);
			Persistent.checkedCommit(db, this);
		}
		return identity;
	}

	private List<String> getSubscriptions(WoTOwnIdentity identity) {
		final List<String> names = new ArrayList<String>();
		for(SubscribedBoard board : mFreetalk.getMessageManager().subscribedBoardIteratorSortedByName(identity))
			names.add(board.getName());
		return names;
	}

	public void testNewIdentityIsSubscribedOnce() throws Exception {
		mFreetalk.getMessageManager().getOrCreateBoard("eng.other");
		final WoTOwnIdentity identity = addOwnIdentity(false);
		mFreetalk.getTaskManager().run();
		assertEquals(Arrays.asList("eng.freenet", "eng.freenet.freetalk", "mul.test"), getSubscriptions(identity));

		// The user does not want it: It must not come back
		mFreetalk.getMessageManager().unsubscribeFromBoard(identity, "mul.test");
		mFreetalk.getTaskManager().run();
		assertEquals(Arrays.asList("eng.freenet", "eng.freenet.freetalk"), getSubscriptions(identity));
	}

	/** The start page offers to choose languages while there are no messages yet. */
	public void testStartBoards() throws Exception {
		final MessageManager messageManager = mFreetalk.getMessageManager();
		messageManager.createDefaultBoards();
		final WoTOwnIdentity identity = addOwnIdentity(false);
		mFreetalk.getTaskManager().run();
		messageManager.subscribeToStartBoards(identity, "fra");
		messageManager.subscribeToStartBoards(identity, "deu");
		messageManager.subscribeToStartBoards(identity, "deu"); // Again
		assertEquals(Arrays.asList("deu.freenet", "deu.test", "eng.freenet", "eng.freenet.freetalk", "fra.accueil", "fra.test", "mul.test"),
			getSubscriptions(identity));
		assertFalse(messageManager.hasMessagesInSubscribedBoards(identity));
	}

	public void testAutoSubscribe() throws Exception {
		mFreetalk.getMessageManager().createDefaultBoards();
		final WoTOwnIdentity identity = addOwnIdentity(true);
		mFreetalk.getTaskManager().run();
		final List<String> subscriptions = getSubscriptions(identity);
		assertEquals(MessageManager.DEFAULT_BOARDS.length, subscriptions.size());
		assertTrue(subscriptions.containsAll(MessageManager.DEFAULT_SUBSCRIPTIONS));
	}

}
