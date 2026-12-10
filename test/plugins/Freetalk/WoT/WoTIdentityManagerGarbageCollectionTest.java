/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.util.CurrentTimeUTC;

import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;
import freenet.support.SimpleFieldSet;

/**
 * Tests the import of the identities received from WoT and their garbage collection by {@link WoTIdentityManager}: Which identities
 * are deleted after which polls of WoT, and what is deleted with them.
 *
 * A poll of WoT is simulated by passing a reply to {@code GetOwnIdentities} to
 * {@link WoTIdentityManager#parseOwnIdentities(SimpleFieldSet, Set)} and a {@link WoTScoreSnapshot} to
 * {@link WoTIdentityManager#importIdentities(WoTScoreSnapshot)}, as {@link WoTIdentityManager#startPoll()} does with the replies of WoT.
 */
public final class WoTIdentityManagerGarbageCollectionTest extends DatabaseBasedTest {

	/** An identity as WoT knows it. */
	static final class TestIdentity {
		final String id;
		final FreenetURI requestURI;
		final FreenetURI insertURI;
		final String nickname;

		TestIdentity(final InsertableClientSSK key, final String nickname) {
			requestURI = key.getURI();
			insertURI = key.getInsertURI();
			id = WoTIdentity.getIDFromURI(requestURI);
			this.nickname = nickname;
		}
	}

	private WoTIdentityManager mIdentityManager;
	private WoTMessageManager mMessageManager;

	private TestIdentity mOwn;
	private TestIdentity mA;
	private TestIdentity mB;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		// The message manager of a node registers itself, the one of the unit tests does not.
		mIdentityManager.registerIdentityDeletedCallback(mMessageManager, true);

		mOwn = newIdentity("own");
		mA = newIdentity("a");
		mB = newIdentity("b");
	}

	TestIdentity newIdentity(final String nickname) {
		return new TestIdentity(InsertableClientSSK.createRandom(mRandom, "WoT"), nickname);
	}

	/** The reply of WoT to {@code GetOwnIdentities}. */
	static SimpleFieldSet ownIdentitiesReply(final TestIdentity... ownIdentities) {
		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "OwnIdentities");
		for(int i = 0; i < ownIdentities.length; ++i) {
			sfs.putOverwrite("Identity" + i, ownIdentities[i].id);
			sfs.putOverwrite("RequestURI" + i, ownIdentities[i].requestURI.toString());
			sfs.putOverwrite("InsertURI" + i, ownIdentities[i].insertURI.toString());
			sfs.putOverwrite("Nickname" + i, ownIdentities[i].nickname);
			sfs.putOverwrite("Contexts" + i + ".Context0", Freetalk.WOT_CONTEXT);
		}
		sfs.put("Amount", ownIdentities.length);
		return sfs;
	}

	/** The reply of WoT to {@code GetIdentitiesByScore} with {@code WantTrustValues=true}: the identities with the given score. */
	static SimpleFieldSet identitiesReply(final int score, final TestIdentity... identities) {
		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "Identities");
		for(int i = 0; i < identities.length; ++i) {
			sfs.putOverwrite("Identity" + i, identities[i].id);
			sfs.putOverwrite("RequestURI" + i, identities[i].requestURI.toString());
			sfs.putOverwrite("Nickname" + i, identities[i].nickname);
			sfs.put("Score" + i, score);
			sfs.putOverwrite("Trust" + i, "null");
		}
		sfs.put("Amount", identities.length);
		return sfs;
	}

	/** A snapshot in which the given own identity gives a positive score to the given identities. */
	static WoTScoreSnapshot snapshot(final TestIdentity ownIdentity, final TestIdentity... identities) throws Exception {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		if(ownIdentity != null) {
			snapshot.addReply(ownIdentity.id, identitiesReply(100, identities));
			snapshot.addReply(ownIdentity.id, identitiesReply(-100));
		}
		return snapshot;
	}

	/** Simulates a complete poll of WoT: the own identities, then the snapshot. */
	void poll(final TestIdentity[] ownIdentities, final WoTScoreSnapshot snapshot) {
		mIdentityManager.parseOwnIdentities(ownIdentitiesReply(ownIdentities), Collections.<String>emptySet());
		mIdentityManager.importIdentities(snapshot);
	}

	void poll(final TestIdentity ownIdentity, final TestIdentity... identities) throws Exception {
		poll(new TestIdentity[] { ownIdentity }, snapshot(ownIdentity, identities));
	}

	/** Simulates the poll of a WoT whose database is empty: no own identity, so no identity either. */
	void pollEmptyWoT() throws Exception {
		poll(new TestIdentity[0], snapshot(null));
	}

	boolean isStored(final TestIdentity identity) {
		try {
			mIdentityManager.getIdentity(identity.id);
			return true;
		} catch(NoSuchIdentityException e) {
			return false;
		}
	}

	boolean isStoredAsOwnIdentity(final TestIdentity identity) {
		try {
			mIdentityManager.getOwnIdentity(identity.id);
			return true;
		} catch(NoSuchIdentityException e) {
			return false;
		}
	}

	int countMessagesBy(final TestIdentity identity) throws NoSuchIdentityException {
		synchronized(mMessageManager) {
			return mMessageManager.getMessagesBy(mIdentityManager.getIdentity(identity.id)).size();
		}
	}

	/** Stores a message list of the identity with one message, and the message, as if they were fetched. */
	void storeMessage(final TestIdentity author, final Board board, final int listIndex) throws Exception {
		final WoTIdentity identity = mIdentityManager.getIdentity(author.id);
		final FreenetURI listURI = WoTMessageList.assembleURI(identity.getRequestURI(), listIndex);
		final WoTMessageURI messageURI = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		messageURI.initializeTransient(mFreetalk);
		final Date date = new Date(CurrentTimeUTC.getInMillis() - 60 * 60 * 1000 + listIndex);
		final MessageID messageID = MessageID.construct(messageURI.getMessageID());
		final FreenetURI messageFreenetURI = new FreenetURI("CHK@");

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(messageID, messageFreenetURI, board, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, identity, listURI, references);
		list.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			list.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}

		final Set<Board> boards = new HashSet<Board>();
		boards.add(board);
		final WoTMessage message = WoTMessage.construct(mFreetalk, list, messageFreenetURI, messageID, null, null, boards, board,
			identity, "title " + listIndex, date, "text " + listIndex, null);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message);
	}

	public void testPollImportsIdentities() throws Exception {
		poll(mOwn, mA, mB);
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
		assertFalse(isStoredAsOwnIdentity(mA));
	}

	public void testNoGarbageCollectionBeforeTheFirstPoll() throws Exception {
		poll(mOwn, mA, mB);
		reopenDatabase(); // Like a restart: the identity manager has not polled WoT yet
		mIdentityManager = mFreetalk.getIdentityManager();

		mIdentityManager.garbageCollectIdentities();
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
	}

	public void testGarbageCollectionKeepsTheIdentitiesOfTheLastPoll() throws Exception {
		poll(mOwn, mA, mB);
		mIdentityManager.garbageCollectIdentities();
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
	}

	/** Pins the behaviour of Freetalk 0.1: an identity which is not in the last poll is deleted at once. */
	public void testGarbageCollectionDeletesAnIdentityMissingFromTheLastPoll() throws Exception {
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities();
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertFalse(isStored(mB));
	}

	/**
	 * Pins the behaviour of Freetalk 0.1, see issue #112: After a poll of a WoT whose database is empty, the garbage collection
	 * deletes all identities, the own identity too, with its board subscriptions and the messages of the identities.
	 */
	public void testGarbageCollectionAfterThePollOfAnEmptyWoTDeletesEverything() throws Exception {
		poll(mOwn, mA, mB);
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), board.getName());
		storeMessage(mA, board, 0);
		assertEquals(1, countMessagesBy(mA));
		assertEquals(1, mMessageManager.countMessages());
		assertEquals(1, mMessageManager.subscribedBoardIterator().size());

		pollEmptyWoT();
		mIdentityManager.garbageCollectIdentities();
		assertFalse(isStored(mOwn));
		assertFalse(isStored(mA));
		assertFalse(isStored(mB));
		assertEquals(0, mMessageManager.countMessages());
		assertEquals(0, mMessageManager.subscribedBoardIterator().size());
	}

	/** A reply to {@code GetOwnIdentities} whose {@code Amount} does not match: the own identities are not garbage collected. */
	public void testNoGarbageCollectionOfOwnIdentitiesAfterAnIncompleteReply() throws Exception {
		poll(mOwn, mA, mB);
		final SimpleFieldSet incomplete = ownIdentitiesReply();
		incomplete.putOverwrite("Amount", "1");
		mIdentityManager.parseOwnIdentities(incomplete, Collections.<String>emptySet());
		mIdentityManager.importIdentities(snapshot(mOwn, mA));
		mIdentityManager.garbageCollectIdentities();
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertFalse(isStored(mB)); // The identities of the snapshot are still garbage collected
	}

	/**
	 * Pins the behaviour of Freetalk 0.1: An own identity which WoT lists as a normal identity, e.g. because it was deleted from WoT but
	 * another own identity trusts it, is deleted and imported again as a normal identity: its subscriptions are lost.
	 */
	public void testOwnIdentityListedAsNormalIdentityIsReplaced() throws Exception {
		final TestIdentity own2 = newIdentity("own2");
		poll(new TestIdentity[] { mOwn, own2 }, snapshot(mOwn));
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(own2.id), board.getName());

		poll(new TestIdentity[] { mOwn }, snapshot(mOwn, own2));
		assertTrue(isStored(own2));
		assertFalse(isStoredAsOwnIdentity(own2));
		assertEquals(0, mMessageManager.subscribedBoardIterator().size());
	}
}
