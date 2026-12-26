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
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageList.MessageListFetchFailedMarker;
import plugins.Freetalk.MessageList.MessageListID;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchMessageListException;

import plugins.Freetalk.database.Query;

import freenet.keys.FreenetURI;
import plugins.Freetalk.util.CurrentTimeUTC;

/**
 * A message list or a message whose fetch keeps failing with DataNotFound is lost after
 * {@link MessageManager#DATA_NOT_FOUND_RETRIES_UNTIL_LOST} retries: It is not retried anymore, and it is counted as lost.
 * Failures for other reasons are retried as before.
 */
public class LostFetchesTest extends DatabaseBasedTest {

	private static final long DAY = 24 * 60 * 60 * 1000L;

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity mAuthor;

	private Board mBoard;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();

		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		mAuthor = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "author");
		mAuthor.initializeTransient(mFreetalk);
		mAuthor.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		mBoard = mMessageManager.getOrCreateBoard("eng.test");
	}

	/** Receives a message list of the author with one message reference, as the fetchers do. */
	private void receiveList(final long index) throws Exception {
		receiveList(index, new Date(CurrentTimeUTC.getInMillis() - 60 * 60 * 1000));
	}

	private void receiveList(final long index, final Date messageDate) throws Exception {
		final FreenetURI listURI = WoTMessageList.assembleURI(mAuthor.getRequestURI(), index);
		final WoTMessageURI messageURI = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		messageURI.initializeTransient(mFreetalk);
		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(messageURI.getMessageID()), new FreenetURI("CHK@"),
			mBoard, messageDate));
		mMessageManager.onMessageListReceived(new WoTMessageList(mFreetalk, mAuthor, listURI, references));
	}

	/** Stores the failure of a fetch of a message list of the author, as the old message list fetcher does. */
	private void failListFetch(final long index, final FetchFailedMarker.Reason reason) throws MalformedURLException {
		mMessageManager.onMessageListFetchFailed(mAuthor, WoTMessageList.assembleURI(mAuthor.getRequestURI(), index), reason);
	}

	private MessageListFetchFailedMarker getListMarker(final long index) {
		final Query q = db.query();
		q.constrain(MessageListFetchFailedMarker.class);
		q.descend("mMessageListID").constrain(MessageListID.construct(mAuthor, index).toString());
		final MessageListFetchFailedMarker marker = (MessageListFetchFailedMarker)q.execute().next();
		marker.initializeTransient(mFreetalk);
		return marker;
	}

	private boolean hasList(final long index) {
		try {
			mMessageManager.getMessageList(MessageListID.construct(mAuthor, index).toString());
			return true;
		} catch(NoSuchMessageListException e) {
			return false;
		}
	}

	private MessageList.MessageReference getReference(final long index) throws NoSuchMessageListException {
		return mMessageManager.getMessageList(MessageListID.construct(mAuthor, index).toString()).iterator().next();
	}

	/** Makes the retry of the marker due now, and lets the message manager allow it, as its thread does when the date has come. */
	private void expire(final FetchFailedMarker marker) {
		synchronized(Persistent.transactionLock(db)) {
			marker.setDateOfNextRetry(marker.getDate());
			marker.setAllowRetryNow(false); // Needed for clearExpiredFetchFailedMarkers to process the marker
			marker.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
		mMessageManager.clearExpiredFetchFailedMarkers();
	}

	/**
	 * An old message list which keeps failing with DataNotFound is retried with growing delays, then lost: Its ghost list stays, so the
	 * old message list fetcher goes on with the list below it and does not fetch it again.
	 */
	public void testMessageListIsLostAfterRepeatedDataNotFound() throws Exception {
		receiveList(5);
		long sumOfDelays = 0;

		for(int retry = 0; retry < MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST; ++retry) {
			assertEquals(4, mMessageManager.getUnavailableOldMessageListIndex(mAuthor));
			failListFetch(4, FetchFailedMarker.Reason.DataNotFound);
			final MessageListFetchFailedMarker marker = getListMarker(4);
			assertEquals(retry, marker.getNumberOfRetries());
			assertFalse(marker.isLost());
			sumOfDelays += marker.getDateOfNextRetry().getTime() - marker.getDate().getTime();
			assertEquals(3, mMessageManager.getUnavailableOldMessageListIndex(mAuthor));
			assertEquals(0, mMessageManager.countLostMessageLists());

			expire(marker);
			assertFalse(hasList(4)); // The ghost list is deleted so the list is fetched again
		}

		// The failures before the list is lost are spread over a long enough time, see DATA_NOT_FOUND_RETRIES_UNTIL_LOST
		if(!Freetalk.FAST_DEBUG_MODE)
			assertTrue("Sum of the delays: " + sumOfDelays / DAY + " days", sumOfDelays > 19 * DAY);

		failListFetch(4, FetchFailedMarker.Reason.DataNotFound);
		MessageListFetchFailedMarker marker = getListMarker(4);
		assertTrue(marker.isLost());
		assertEquals(MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST, marker.getNumberOfRetries());
		assertFalse(marker.isRetryAllowedNow());
		assertEquals(1, mMessageManager.countLostMessageLists());
		assertEquals(0, mMessageManager.countLostMessages());

		// Not retried: The ghost list stays, the fetcher goes on below it
		mMessageManager.clearExpiredFetchFailedMarkers();
		assertTrue(hasList(4));
		assertFalse(marker.isRetryAllowedNow());
		assertEquals(3, mMessageManager.getUnavailableOldMessageListIndex(mAuthor));

		// Also after a restart
		final String authorID = mAuthor.getID();
		reopenDatabase();
		mMessageManager = mFreetalk.getMessageManager();
		mAuthor = mFreetalk.getIdentityManager().getOwnIdentity(authorID);
		marker = getListMarker(4);
		assertTrue(marker.isLost());
		assertEquals(1, mMessageManager.countLostMessageLists());
		mMessageManager.clearExpiredFetchFailedMarkers();
		assertTrue(hasList(4));
		assertEquals(3, mMessageManager.getUnavailableOldMessageListIndex(mAuthor));
	}

	/** If the list is fetched after all, for example after the user retried it, it replaces the ghost list and the marker. */
	public void testLostMessageListWhichIsReceivedReplacesItsGhostList() throws Exception {
		receiveList(1);
		failListFetch(0, FetchFailedMarker.Reason.DataNotFound);
		for(int retry = 0; retry < MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST; ++retry) {
			expire(getListMarker(0));
			failListFetch(0, FetchFailedMarker.Reason.DataNotFound);
		}
		assertTrue(getListMarker(0).isLost());

		receiveList(0);

		assertEquals(0, mMessageManager.countLostMessageLists());
		final Query q = db.query();
		q.constrain(MessageListFetchFailedMarker.class);
		assertEquals(0, q.execute().size());
		assertTrue(hasList(0));
		assertFalse(getReference(0).wasMessageDownloaded()); // A real list: Its message is on the fetch queue
	}

	/** A list which could not be parsed exists: It is retried forever, as before, a new version of Freetalk may parse it. */
	public void testParsingFailedIsNeverLost() throws Exception {
		receiveList(5);
		failListFetch(4, FetchFailedMarker.Reason.ParsingFailed);
		for(int retry = 0; retry < MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST + 3; ++retry) {
			expire(getListMarker(4));
			failListFetch(4, FetchFailedMarker.Reason.ParsingFailed);
			assertFalse(getListMarker(4).isLost());
		}
		final MessageListFetchFailedMarker marker = getListMarker(4);
		assertEquals(marker.getDate().getTime() + MessageManager.MAXIMAL_MESSAGELIST_FETCH_RETRY_DELAY, marker.getDateOfNextRetry().getTime());
		assertEquals(0, mMessageManager.countLostMessageLists());

		// The latest failure decides: A DataNotFound after as many retries loses the list
		expire(marker);
		failListFetch(4, FetchFailedMarker.Reason.DataNotFound);
		assertTrue(getListMarker(4).isLost());
		assertEquals(1, mMessageManager.countLostMessageLists());
	}

	/**
	 * The markers of an existing database keep their number of retries: A fetch which has been failing for weeks before the upgrade is
	 * lost at its next DataNotFound.
	 */
	public void testExistingMarkerWithManyRetriesIsLostAtItsNextFailure() throws Exception {
		receiveList(5);
		failListFetch(4, FetchFailedMarker.Reason.DataNotFound);
		MessageListFetchFailedMarker marker = getListMarker(4);
		synchronized(Persistent.transactionLock(db)) {
			for(int i = 0; i < 20; ++i)
				marker.incrementNumberOfRetries();
			marker.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
		assertFalse(marker.isLost()); // Its retry date is the one computed before

		expire(marker);
		failListFetch(4, FetchFailedMarker.Reason.DataNotFound);

		marker = getListMarker(4);
		assertTrue(marker.isLost());
		assertEquals(21, marker.getNumberOfRetries());
	}

	/**
	 * A message which keeps failing with DataNotFound is lost the same way: It stays marked as downloaded, so it does not come back on
	 * the fetch queue, and it is counted as lost.
	 */
	public void testMessageIsLostAfterRepeatedDataNotFound() throws Exception {
		receiveList(0);
		final MessageList.MessageReference ref = getReference(0);

		for(int retry = 0; retry < MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST; ++retry) {
			assertFalse(ref.wasMessageDownloaded());
			mMessageManager.onMessageFetchFailed(ref, FetchFailedMarker.Reason.DataNotFound);
			assertTrue(ref.wasMessageDownloaded());
			final FetchFailedMarker marker = mMessageManager.getMessageFetchFailedMarker(ref);
			assertEquals(retry, marker.getNumberOfRetries());
			assertFalse(marker.isLost());
			assertEquals(0, mMessageManager.countLostMessages());

			expire(marker); // Back on the fetch queue
		}

		mMessageManager.onMessageFetchFailed(ref, FetchFailedMarker.Reason.DataNotFound);
		final FetchFailedMarker marker = mMessageManager.getMessageFetchFailedMarker(ref);
		assertTrue(marker.isLost());
		assertEquals(1, mMessageManager.countLostMessages());
		assertEquals(0, mMessageManager.countLostMessageLists());

		mMessageManager.clearExpiredFetchFailedMarkers();
		assertTrue(ref.wasMessageDownloaded()); // Not back on the fetch queue
		assertFalse(marker.isRetryAllowedNow());
	}

	/** A message which could not be parsed is retried forever, as before. */
	public void testMessageWithParsingFailedIsNeverLost() throws Exception {
		receiveList(0);
		final MessageList.MessageReference ref = getReference(0);

		for(int retry = 0; retry < MessageManager.DATA_NOT_FOUND_RETRIES_UNTIL_LOST + 3; ++retry) {
			mMessageManager.onMessageFetchFailed(ref, FetchFailedMarker.Reason.ParsingFailed);
			final FetchFailedMarker marker = mMessageManager.getMessageFetchFailedMarker(ref);
			assertFalse(marker.isLost());
			expire(marker);
			assertFalse(ref.wasMessageDownloaded());
		}
		assertEquals(0, mMessageManager.countLostMessages());
	}

	private void assertEstimate(int known, int available, Date newest) {
		final MessageManager.BoardEstimate estimate = mMessageManager.estimateMessages(mBoard);
		assertEquals(known, estimate.mKnownCount);
		assertEquals(available, estimate.mAvailableCount);
		assertEquals(newest, estimate.mNewestDate);
	}

	/** The estimate of the messages of a board does not count those which cannot be fetched, but knows them. */
	public void testEstimateDoesNotCountLostMessages() throws Exception {
		assertEstimate(0, 0, null);

		// Older than AGE_OF_LOST_MESSAGES and never tried
		final Date old = new Date(CurrentTimeUTC.getInMillis() - MessageManager.AGE_OF_LOST_MESSAGES - DAY);
		receiveList(1, old);
		assertEstimate(1, 0, old);

		final Date recent = new Date(CurrentTimeUTC.getInMillis() - 3 * DAY);
		final Date newest = new Date(CurrentTimeUTC.getInMillis() - 2 * DAY);
		receiveList(2, recent);
		receiveList(3, newest);
		assertEstimate(3, 2, newest);

		mMessageManager.onMessageFetchFailed(getReference(3), FetchFailedMarker.Reason.DataNotFound);
		assertEstimate(3, 1, newest);

		// The author of a message list can claim any date
		receiveList(4, new Date(CurrentTimeUTC.getInMillis() + 100 * DAY));
		assertEstimate(4, 2, newest);
	}

}
