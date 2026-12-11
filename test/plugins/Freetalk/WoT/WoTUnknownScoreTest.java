/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.identitiesReply;
import static plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.ownIdentitiesReply;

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
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardThreadLink;
import plugins.Freetalk.SubscribedBoardChecks;
import plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.TestIdentity;
import plugins.Freetalk.exceptions.MessageNotFetchedException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.util.CurrentTimeUTC;

import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;

/**
 * Tests which messages a subscription shows while WoT has no score for their author, in the view of the subscriber.
 *
 * WoT has no score for an identity which is not in the trust tree of the own identity, for example because the identity which
 * introduced it was distrusted: Its messages are not shown, as in Freetalk 0.1. But WoT also has no score yet for the identities
 * which it does not know yet: After its database was restored or emptied, WoT fetches the identities of the trust tree again, over
 * hours. The messages which were shown must not be hidden meanwhile, and the ones which were hidden must be shown again soon once
 * WoT lists their author again, not after the delay of their next retry, which grows up to a day: The identity manager collects
 * the identities which became wanted at each poll, and has their hidden messages retried in one batch at most every
 * {@link WoTIdentityManager#RETRY_NEWLY_WANTED_PERIOD}, see {@link WoTIdentityManager#retryNewlyWantedIdentitiesIfDue(long)}.
 *
 * A poll of WoT is simulated by passing a reply to {@code GetOwnIdentities} to
 * {@link WoTIdentityManager#parseOwnIdentities(freenet.support.SimpleFieldSet)} and a {@link WoTScoreSnapshot} to
 * {@link WoTIdentityManager#updateFetchedIdentities(WoTScoreSnapshot, int, long, boolean)}, as the end of a poll does. Whether WoT
 * knows an identity is told with {@link WoTIdentityManager#setKnownToWoTForUnitTest(String, boolean)}.
 */
public final class WoTUnknownScoreTest extends DatabaseBasedTest {

	private static final String BOARD = "eng.test";

	private static final long DAY = 24 * 60 * 60 * 1000;

	private WoTIdentityManager mIdentityManager;
	private WoTMessageManager mMessageManager;

	private TestIdentity mOwn;
	private TestIdentity mA;
	private TestIdentity mB;

	private int mMessageListIndex = 0;

	/** The time of the next check of the wanted-state of the messages, see {@link #checkWantedMessages()}. */
	private long mNextCheck;

	/** The time of the last batch of {@link #retryNewlyWantedIdentities()}, or before the identity manager was created. */
	private long mLastRetryOfNewlyWanted;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		mOwn = newIdentity("own");
		mA = newIdentity("a");
		mB = newIdentity("b");
		mNextCheck = CurrentTimeUTC.getInMillis();
		mLastRetryOfNewlyWanted = mNextCheck;
	}

	/**
	 * Runs the batch which retries the hidden messages of the identities which became wanted, see
	 * {@link WoTIdentityManager#retryNewlyWantedIdentitiesIfDue(long)}, once its period elapsed since the previous one.
	 */
	private void retryNewlyWantedIdentities() {
		mLastRetryOfNewlyWanted += WoTIdentityManager.RETRY_NEWLY_WANTED_PERIOD;
		mIdentityManager.retryNewlyWantedIdentitiesIfDue(mLastRetryOfNewlyWanted);
	}

	/** Hides the thread of B: WoT knows B but does not list it. */
	private void hideB(final WoTMessage[] ab) throws Exception {
		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		checkWantedMessages();
		assertEquals(ids(ab[0]), shownThreads());
	}

	private TestIdentity newIdentity(final String nickname) {
		return new TestIdentity(InsertableClientSSK.createRandom(mRandom, "WoT"), nickname);
	}

	/** A snapshot in which the own identity gives the score 100 to the first identities, and -100 to the second ones. */
	private WoTScoreSnapshot snapshot(final TestIdentity[] wanted, final TestIdentity... distrusted) throws Exception {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply(mOwn.id, identitiesReply(100, wanted));
		snapshot.addReply(mOwn.id, identitiesReply(-100, distrusted));
		return snapshot;
	}

	/** Simulates a poll of WoT which lists the own identity, in whose view the given identities have the score 100. */
	private void poll(final TestIdentity... wanted) throws Exception {
		poll(snapshot(wanted));
	}

	private void poll(final WoTScoreSnapshot snapshot) {
		mIdentityManager.parseOwnIdentities(ownIdentitiesReply(mOwn));
		assertFalse(mIdentityManager.updateFetchedIdentities(snapshot, 0, CurrentTimeUTC.getInMillis(), true));
	}

	private static TestIdentity[] identities(final TestIdentity... identities) {
		return identities;
	}

	/** Stores a message list of the identity with one thread, and the thread, as if they were fetched. */
	private WoTMessage storeThread(final TestIdentity author) throws Exception {
		final Board board = mMessageManager.getOrCreateBoard(BOARD);
		final WoTIdentity identity = mIdentityManager.getIdentity(author.id);
		final int listIndex = mMessageListIndex++;
		final FreenetURI listURI = WoTMessageList.assembleURI(identity.getRequestURI(), listIndex);
		final WoTMessageURI messageURI = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		messageURI.initializeTransient(mFreetalk);
		final Date date = new Date(CurrentTimeUTC.getInMillis() - 60 * 60 * 1000 + listIndex);
		final MessageID messageID = MessageID.construct(messageURI.getMessageID());
		final FreenetURI messageFreenetURI = new FreenetURI("CHK@");

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(messageID, messageFreenetURI, board, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, identity, listURI, references);
		mMessageManager.onMessageListReceived(list);

		final Set<Board> boards = new HashSet<Board>();
		boards.add(board);
		final WoTMessage message = WoTMessage.construct(mFreetalk, list, messageFreenetURI, messageID, null, null, boards, board,
			identity, "title " + listIndex, date, "text " + listIndex, null);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message); // Also adds it to the subscription, in the unit tests at once
		return message;
	}

	private SubscribedBoard subscription() throws Exception {
		return mMessageManager.getSubscription(mIdentityManager.getOwnIdentity(mOwn.id), BOARD);
	}

	/** The IDs of the threads which the subscription shows. */
	private Set<String> shownThreads() throws Exception {
		final SubscribedBoard subscription = subscription();
		final HashSet<String> result = new HashSet<String>();
		synchronized(subscription) {
			for(BoardThreadLink thread : subscription.getThreads()) {
				try {
					thread.getMessage();
					result.add(thread.getThreadID());
				} catch(MessageNotFetchedException e) {
					// A ghost: The thread is not shown, only its replies
				}
			}
		}
		return result;
	}

	private static Set<String> ids(final WoTMessage... messages) {
		final HashSet<String> result = new HashSet<String>();
		for(WoTMessage message : messages)
			result.add(message.getID());
		return result;
	}

	/**
	 * Checks the wanted-state of the shown messages, as the main loop of the message manager does once they are due: Each call
	 * happens a day after the previous one, so all checks are due.
	 */
	private void checkWantedMessages() throws Exception {
		mNextCheck += DAY + 1;
		SubscribedBoardChecks.validateAllWantedMessages(mMessageManager, subscription(), new Date(mNextCheck));
	}

	/** WoT lists A and B, the subscription of the own identity shows a thread of each. */
	private WoTMessage[] subscribeAndShowThreadsOfAAndB() throws Exception {
		poll(mA, mB);
		mMessageManager.getOrCreateBoard(BOARD);
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), BOARD);
		final WoTMessage a = storeThread(mA);
		final WoTMessage b = storeThread(mB);
		assertEquals(ids(a, b), shownThreads());
		checkWantedMessages();
		assertEquals(ids(a, b), shownThreads());
		return new WoTMessage[] { a, b };
	}

	/**
	 * WoT was restored or emptied: It fetches the identities again, and does not know B yet. Its messages are not hidden. Freetalk 0.1
	 * and the previous versions hid them, as if B was not in the trust tree.
	 */
	public void testMessagesStayShownWhileWoTDoesNotKnowTheAuthor() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, false);
		checkWantedMessages();
		assertEquals(ids(ab), shownThreads());
		checkWantedMessages();
		assertEquals(ids(ab), shownThreads());

		// WoT fetched B again
		poll(mA, mB);
		checkWantedMessages();
		assertEquals(ids(ab), shownThreads());
	}

	/** Until WoT was asked whether it knows the author, the check of the wanted-state is done again later: nothing is hidden. */
	public void testMessagesStayShownUntilWoTWasAskedWhetherItKnowsTheAuthor() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		poll(mA);
		checkWantedMessages();
		assertEquals(ids(ab), shownThreads());

		// WoT knows B: B is not in the trust tree of the own identity anymore
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		checkWantedMessages();
		assertEquals(ids(ab[0]), shownThreads());
	}

	/**
	 * B left the trust tree of the own identity, for example because the identity which introduced B was distrusted: WoT knows B but
	 * has no score for B. Its messages are hidden, as in Freetalk 0.1.
	 */
	public void testMessagesOfAnAuthorWhichLeftTheTrustTreeAreHidden() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		checkWantedMessages();
		assertEquals(ids(ab[0]), shownThreads());
	}

	/** The messages of a distrusted author are hidden, also if WoT tells that it does not know the author. */
	public void testMessagesOfADistrustedAuthorAreHidden() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		poll(snapshot(identities(mA), mB));
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, false);
		checkWantedMessages();
		assertEquals(ids(ab[0]), shownThreads());
	}

	/**
	 * The hidden messages of an author are shown again at the batch which follows the poll which lists the author again, at most
	 * {@link WoTIdentityManager#RETRY_NEWLY_WANTED_PERIOD} later, not at their next retry, which is 10 to 40 minutes later, and up to
	 * a day later after some retries.
	 */
	public void testHiddenMessagesAreShownAgainWhenWoTListsTheAuthorAgain() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();
		hideB(ab);

		poll(mA, mB);
		assertEquals("Not before the period elapsed", ids(ab[0]), shownThreads());
		retryNewlyWantedIdentities();
		assertEquals(ids(ab), shownThreads());
	}

	/** The identities which became wanted at several polls are retried in one batch. */
	public void testIdentitiesWantedAtSeveralPollsAreRetriedInOneBatch() throws Exception {
		final TestIdentity c = newIdentity("c");
		poll(mA, mB, c);
		mMessageManager.getOrCreateBoard(BOARD);
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), BOARD);
		final WoTMessage a = storeThread(mA);
		final WoTMessage b = storeThread(mB);
		final WoTMessage cThread = storeThread(c);
		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		mIdentityManager.setKnownToWoTForUnitTest(c.id, true);
		checkWantedMessages();
		assertEquals(ids(a), shownThreads());

		poll(mA, mB);
		poll(mA, mB, c);
		assertEquals(ids(a), shownThreads());
		retryNewlyWantedIdentities();
		assertEquals(ids(a, b, cThread), shownThreads());
	}

	/** At most one batch runs per {@link WoTIdentityManager#RETRY_NEWLY_WANTED_PERIOD}. */
	public void testAtMostOneBatchPerPeriod() throws Exception {
		final TestIdentity c = newIdentity("c");
		poll(mA, mB, c);
		mMessageManager.getOrCreateBoard(BOARD);
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), BOARD);
		final WoTMessage a = storeThread(mA);
		final WoTMessage b = storeThread(mB);
		final WoTMessage cThread = storeThread(c);
		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		mIdentityManager.setKnownToWoTForUnitTest(c.id, true);
		checkWantedMessages();
		assertEquals(ids(a), shownThreads());

		poll(mA, mB);
		retryNewlyWantedIdentities();
		assertEquals(ids(a, b), shownThreads());

		poll(mA, mB, c);
		mIdentityManager.retryNewlyWantedIdentitiesIfDue(mLastRetryOfNewlyWanted + WoTIdentityManager.RETRY_NEWLY_WANTED_PERIOD - 1);
		assertEquals(ids(a, b), shownThreads());
		retryNewlyWantedIdentities();
		assertEquals(ids(a, b, cThread), shownThreads());
	}

	/** A new message of an author whom WoT does not know is not shown, as in Freetalk 0.1, until WoT lists the author. */
	public void testNewMessageOfAnAuthorWhichWoTDoesNotKnowIsShownWhenWoTListsTheAuthor() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		poll(mA);
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, false);
		final WoTMessage b2 = storeThread(mB);
		assertEquals(ids(ab), shownThreads());

		poll(mA, mB);
		assertEquals(ids(ab), shownThreads());
		retryNewlyWantedIdentities();
		assertEquals(ids(ab[0], ab[1], b2), shownThreads());
	}

	/**
	 * Messages hidden before a restart, for example by a previous version of Freetalk while WoT was restored, are shown again at the
	 * first batch after the restart: All the identities which the first poll lists as wanted count as newly wanted. The first batch
	 * runs once the period elapsed since the start, not at once.
	 */
	public void testHiddenMessagesAreShownAgainAtTheFirstBatchAfterARestart() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();
		hideB(ab);
		final Set<String> expected = ids(ab);
		final Set<String> onlyA = ids(ab[0]);

		reopenDatabase();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		mLastRetryOfNewlyWanted = CurrentTimeUTC.getInMillis();
		poll(mA, mB);
		assertEquals(onlyA, shownThreads());
		retryNewlyWantedIdentities();
		assertEquals(expected, shownThreads());
	}

	/** A poll which lists a new identity does not show the messages of an author who is still not wanted. */
	public void testHiddenMessagesStayHiddenWhenWoTListsAnotherIdentity() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();
		hideB(ab);

		poll(mA, newIdentity("c"));
		retryNewlyWantedIdentities();
		assertEquals(ids(ab[0]), shownThreads());
	}

	/** {@link WoTIdentityManager#isScoreUnknown(WoTOwnIdentity, WoTIdentity)} for each kind of identity. */
	public void testIsScoreUnknown() throws Exception {
		final TestIdentity c = newIdentity("c");
		poll(snapshot(identities(mA, mB, c)));
		final WoTOwnIdentity own = mIdentityManager.getOwnIdentity(mOwn.id);
		final WoTIdentity a = mIdentityManager.getIdentity(mA.id);
		final WoTIdentity b = mIdentityManager.getIdentity(mB.id);
		final WoTIdentity cIdentity = mIdentityManager.getIdentity(c.id);
		poll(snapshot(identities(), mA));

		assertFalse(mIdentityManager.isScoreUnknown(own, own));
		assertFalse("Distrusted", mIdentityManager.isScoreUnknown(own, a));
		mIdentityManager.setKnownToWoTForUnitTest(mA.id, false);
		assertFalse("Distrusted, the score is known", mIdentityManager.isScoreUnknown(own, a));

		try {
			mIdentityManager.isScoreUnknown(own, b);
			fail("WoT was not asked whether it knows B");
		} catch(NotFetchedFromWoTYetException e) {}

		mIdentityManager.setKnownToWoTForUnitTest(mB.id, false);
		assertTrue(mIdentityManager.isScoreUnknown(own, b));
		assertTrue(own.isWantedStateUnknown(b));
		mIdentityManager.setKnownToWoTForUnitTest(mB.id, true);
		assertFalse(mIdentityManager.isScoreUnknown(own, b));
		assertFalse(own.isWantedStateUnknown(b));

		mIdentityManager.setKnownToWoTForUnitTest(c.id, true);
		assertFalse(mIdentityManager.isScoreUnknown(own, cIdentity));
		mIdentityManager.setKnownToWoTForUnitTest(c.id, false);
		assertTrue(mIdentityManager.isScoreUnknown(own, cIdentity));

		// Listed again
		poll(mB, c);
		assertFalse(mIdentityManager.isScoreUnknown(own, b));
		assertFalse(mIdentityManager.isScoreUnknown(own, cIdentity));
	}

	/**
	 * WoT does not list the own identity, for example because its database was emptied: Freetalk cannot tell the scores in its view,
	 * nothing is hidden.
	 */
	public void testMessagesStayShownWhileWoTDoesNotListTheOwnIdentity() throws Exception {
		final WoTMessage[] ab = subscribeAndShowThreadsOfAAndB();

		mIdentityManager.parseOwnIdentities(ownIdentitiesReply());
		assertFalse(mIdentityManager.updateFetchedIdentities(new WoTScoreSnapshot(), 0, CurrentTimeUTC.getInMillis(), true));
		checkWantedMessages();
		assertEquals(ids(ab), shownThreads());
	}
}
