/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageList.MessageListFetchFailedMarker;
import plugins.Freetalk.MessageList.MessageListID;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchMessageListException;

import plugins.Freetalk.db4o.query.Query;

import freenet.keys.FreenetURI;
import plugins.Freetalk.util.CurrentTimeUTC;

/**
 * The ghost message lists, which mark a failed message list fetch, must not hide the first message lists of an identity (#117).
 *
 * The old message list fetcher fetched list 0 of every wanted identity which had no fetched message list. For an identity which had
 * not posted yet, the fetch failed with DataNotFound and stored a ghost list 0 for it. The new message list fetcher then looked for
 * new lists from index 1, so the real list 0 was found only when the retry of the ghost list was due: up to 7 days later.
 */
public class MessageListGhostsTest extends DatabaseBasedTest {

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity[] mIdentities;

	private Board mBoard;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();

		final String[] requestSSKs = new String[] {
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@OHIaAMNpKIgdbkWPCOb9phCQoa015NAoiA0ud-9a4TM,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQACAAE/WoT",
			"SSK@VMFi2tyuli54KgLNmMHz4k-XHKlNhlDVGOCFdLL5VRU,00v-jVRVF8P5xrd3kuiAWXHN7RPDxb5kJP9Z8XUqe~A,AQACAAE/WoT"
		};
		final String[] insertSSKs = new String[] {
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"SSK@RGNZ2LrmnS3DjX5DfpUfDpaqWnMmaLBVH9X8uB9CgRc,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQECAAE/WoT",
			"SSK@XjHet73nz3vIKRHc-Km8GtWCEMuzo6AEMIw16Pft6HA,00v-jVRVF8P5xrd3kuiAWXHN7RPDxb5kJP9Z8XUqe~A,AQECAAE/WoT"
		};
		mIdentities = new WoTOwnIdentity[requestSSKs.length];
		for(int i = 0; i < requestSSKs.length; ++i) {
			final FreenetURI requestURI = new FreenetURI(requestSSKs[i]);
			mIdentities[i] = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, new FreenetURI(insertSSKs[i]),
				"nickname" + i);
			mIdentities[i].initializeTransient(mFreetalk);
			mIdentities[i].storeWithoutCommit();
		}
		Persistent.checkedCommit(db, this);

		mBoard = mMessageManager.getOrCreateBoard("eng.test");
	}

	/** Receives a message list of the author with one message reference, as the fetchers do. */
	private void receiveList(final WoTOwnIdentity author, final long index) throws Exception {
		final FreenetURI listURI = WoTMessageList.assembleURI(author.getRequestURI(), index);
		final WoTMessageURI messageURI = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		messageURI.initializeTransient(mFreetalk);
		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(messageURI.getMessageID()), new FreenetURI("CHK@"),
			mBoard, new Date(CurrentTimeUTC.getInMillis() - 60 * 60 * 1000)));
		mMessageManager.onMessageListReceived(new WoTMessageList(mFreetalk, author, listURI, references));
	}

	/** Stores the failure of a fetch of a message list of the author, as the fetchers do. */
	private void failFetch(final WoTOwnIdentity author, final long index, final FetchFailedMarker.Reason reason)
			throws MalformedURLException {
		mMessageManager.onMessageListFetchFailed(author, WoTMessageList.assembleURI(author.getRequestURI(), index), reason);
	}

	private boolean hasList(final WoTOwnIdentity author, final long index) {
		try {
			mMessageManager.getMessageList(MessageListID.construct(author, index).toString());
			return true;
		} catch(NoSuchMessageListException e) {
			return false;
		}
	}

	private int countReferences(final WoTOwnIdentity author, final long index) throws NoSuchMessageListException {
		int count = 0;
		for(@SuppressWarnings("unused") MessageList.MessageReference ref
				: mMessageManager.getMessageList(MessageListID.construct(author, index).toString()))
			++count;
		return count;
	}

	private int countMarkers(final WoTOwnIdentity author, final long index) {
		final Query q = db.query();
		q.constrain(MessageListFetchFailedMarker.class);
		q.descend("mMessageListID").constrain(MessageListID.construct(author, index).toString());
		return q.execute().size();
	}

	private boolean hasUnavailableOldList(final WoTOwnIdentity author) {
		try {
			mMessageManager.getUnavailableOldMessageListIndex(author);
			return true;
		} catch(NoSuchMessageListException e) {
			return false;
		}
	}

	/** An identity without any fetched message list has no old list to fetch: Its first lists are new ones. */
	public void testIdentityWithoutMessageListsHasNoOldMessageList() throws Exception {
		assertFalse(hasUnavailableOldList(mIdentities[0]));
		assertEquals(0, mMessageManager.getUnavailableNewMessageListIndex(mIdentities[0]));
	}

	/**
	 * Its statistics exist but are empty when the only list of an identity was deleted, for example the ghost list of an expired
	 * fetch failure: It has no old list to fetch either, and the new message lists are looked for from index 0.
	 */
	public void testIdentityWhoseListsWereDeletedHasNoOldMessageList() throws Exception {
		final WoTOwnIdentity author = mIdentities[0];
		failFetch(author, 0, FetchFailedMarker.Reason.DataNotFound);
		synchronized(Persistent.transactionLock(db)) {
			final Query q = db.query();
			q.constrain(MessageListFetchFailedMarker.class);
			final MessageListFetchFailedMarker marker = (MessageListFetchFailedMarker)q.execute().next();
			marker.initializeTransient(mFreetalk);
			marker.setDateOfNextRetry(marker.getDate());
			marker.setAllowRetryNow(false); // Needed for clearExpiredFetchFailedMarkers to process the marker
			marker.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
		mMessageManager.clearExpiredFetchFailedMarkers();
		assertFalse(hasList(author, 0));

		assertFalse(hasUnavailableOldList(author));
		assertEquals(0, mMessageManager.getUnavailableNewMessageListIndex(author));
	}

	/** The old message lists are the ones below the oldest fetched list, down to index 0. */
	public void testOldMessageListsAreBelowTheOldestFetchedList() throws Exception {
		final WoTOwnIdentity author = mIdentities[0];
		receiveList(author, 5);
		assertEquals(4, mMessageManager.getUnavailableOldMessageListIndex(author));
		assertEquals(6, mMessageManager.getUnavailableNewMessageListIndex(author));

		failFetch(author, 4, FetchFailedMarker.Reason.DataNotFound);
		assertEquals(3, mMessageManager.getUnavailableOldMessageListIndex(author));

		receiveList(author, 3);
		receiveList(author, 2);
		receiveList(author, 1);
		receiveList(author, 0);
		assertFalse(hasUnavailableOldList(author));
		assertEquals(6, mMessageManager.getUnavailableNewMessageListIndex(author));
	}

	/**
	 * The ghost lists of DataNotFound failures above the newest real list of an identity are deleted, with their marker. The ones
	 * below a real list stay: They mark old lists which fell out of the network. The ghost lists of other failures stay.
	 */
	public void testDeleteNewestDataNotFoundGhostLists() throws Exception {
		// Never posted: The ghost list 0 which the old message list fetcher stored before #117.
		final WoTOwnIdentity neverPosted = mIdentities[0];
		failFetch(neverPosted, 0, FetchFailedMarker.Reason.DataNotFound);
		// Lists 0 and 1 fell out of the network, 2 was fetched, ghosts 3 and 4 above it.
		final WoTOwnIdentity posted = mIdentities[1];
		receiveList(posted, 2);
		failFetch(posted, 1, FetchFailedMarker.Reason.DataNotFound);
		failFetch(posted, 0, FetchFailedMarker.Reason.DataNotFound);
		failFetch(posted, 3, FetchFailedMarker.Reason.DataNotFound);
		failFetch(posted, 4, FetchFailedMarker.Reason.DataNotFound);
		// A list which exists but which could not be parsed.
		final WoTOwnIdentity broken = mIdentities[2];
		failFetch(broken, 0, FetchFailedMarker.Reason.ParsingFailed);
		// Only real lists.
		final WoTOwnIdentity fetched = mIdentities[3];
		receiveList(fetched, 0);
		receiveList(fetched, 1);
		assertEquals(1, mMessageManager.getUnavailableNewMessageListIndex(neverPosted));
		assertEquals(5, mMessageManager.getUnavailableNewMessageListIndex(posted));

		assertEquals(3, mMessageManager.deleteNewestDataNotFoundGhostLists());

		assertFalse(hasList(neverPosted, 0));
		assertEquals(0, countMarkers(neverPosted, 0));
		assertEquals(0, mMessageManager.getUnavailableNewMessageListIndex(neverPosted));
		assertFalse(hasUnavailableOldList(neverPosted));

		assertTrue(hasList(posted, 0));
		assertTrue(hasList(posted, 1));
		assertTrue(hasList(posted, 2));
		assertFalse(hasList(posted, 3));
		assertFalse(hasList(posted, 4));
		assertEquals(1, countMarkers(posted, 0));
		assertEquals(1, countMarkers(posted, 1));
		assertEquals(0, countMarkers(posted, 3));
		assertEquals(0, countMarkers(posted, 4));
		assertEquals(3, mMessageManager.getUnavailableNewMessageListIndex(posted));
		assertFalse(hasUnavailableOldList(posted));

		assertTrue(hasList(broken, 0));
		assertEquals(1, countMarkers(broken, 0));
		assertEquals(1, mMessageManager.getUnavailableNewMessageListIndex(broken));

		assertTrue(hasList(fetched, 0));
		assertTrue(hasList(fetched, 1));
		assertEquals(2, mMessageManager.getUnavailableNewMessageListIndex(fetched));

		// Nothing left to delete, also after a restart.
		assertEquals(0, mMessageManager.deleteNewestDataNotFoundGhostLists());
		final String postedID = posted.getID();
		reopenDatabase();
		mMessageManager = mFreetalk.getMessageManager();
		assertEquals(0, mMessageManager.deleteNewestDataNotFoundGhostLists());
		assertEquals(3, mMessageManager.getUnavailableNewMessageListIndex(mFreetalk.getIdentityManager().getIdentity(postedID)));
	}

	/**
	 * A ghost list above a gap: Its statistics only cover the ghost list, the fragment of the real lists below it is not counted.
	 * Deleting the ghost list must count that fragment again, from its first index.
	 */
	public void testDeleteGhostListAboveAGap() throws Exception {
		final WoTOwnIdentity author = mIdentities[0];
		receiveList(author, 0);
		receiveList(author, 1);
		failFetch(author, 3, FetchFailedMarker.Reason.DataNotFound);
		assertEquals(2, mMessageManager.getUnavailableOldMessageListIndex(author));
		assertEquals(4, mMessageManager.getUnavailableNewMessageListIndex(author));

		assertEquals(1, mMessageManager.deleteNewestDataNotFoundGhostLists());

		assertFalse(hasList(author, 3));
		assertFalse(hasUnavailableOldList(author));
		assertEquals(2, mMessageManager.getUnavailableNewMessageListIndex(author));
	}

	/**
	 * The case of #117: The ghost list 0 of an identity which had not posted yet is deleted, so the first list which it posts is looked
	 * for at index 0, and replaces nothing when it is received.
	 */
	public void testFirstListOfAnIdentityWithAGhostList() throws Exception {
		final WoTOwnIdentity author = mIdentities[0];
		failFetch(author, 0, FetchFailedMarker.Reason.DataNotFound);
		mMessageManager.deleteNewestDataNotFoundGhostLists();
		assertEquals(0, mMessageManager.getUnavailableNewMessageListIndex(author));

		receiveList(author, 0);

		assertTrue(hasList(author, 0));
		assertEquals(1, countReferences(author, 0));
		assertEquals(0, countMarkers(author, 0));
		assertEquals(1, mMessageManager.getUnavailableNewMessageListIndex(author));
		assertFalse(hasUnavailableOldList(author));
	}

	/** Received while a ghost list still exists for it, the real list replaces the ghost list and its marker. */
	public void testReceivedListReplacesItsGhostList() throws Exception {
		final WoTOwnIdentity author = mIdentities[0];
		failFetch(author, 0, FetchFailedMarker.Reason.DataNotFound);

		receiveList(author, 0);

		assertEquals(1, countReferences(author, 0));
		assertEquals(0, countMarkers(author, 0));
		assertEquals(1, mMessageManager.getUnavailableNewMessageListIndex(author));
	}
}
