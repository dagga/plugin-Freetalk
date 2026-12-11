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
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.util.CurrentTimeUTC;

import plugins.Freetalk.ui.FCP.FCPInterface;

import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;
import freenet.pluginmanager.PluginReplySender;
import freenet.support.SimpleFieldSet;
import freenet.support.api.Bucket;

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
		mMessageManager.onMessageListReceived(list); // Also stores the statistics of the identity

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

	static final long HOUR = 60 * 60 * 1000;

	long missingSince(final TestIdentity identity) throws NoSuchIdentityException {
		return mIdentityManager.getIdentity(identity.id).getMissingFromWoTSince();
	}

	/**
	 * An identity missing from one poll is kept, and marked as missing: Freetalk 0.1 deleted it at once. It is deleted once it was
	 * missing during {@link IdentityGarbageCollectionPolicy#MIN_MISSING_TIME}, from at least
	 * {@link IdentityGarbageCollectionPolicy#MIN_MISSING_CHECKS} checks during {@link IdentityGarbageCollectionPolicy#MIN_OBSERVATION_TIME}.
	 */
	public void testIdentityIsDeletedOnceMissingForLongEnough() throws Exception {
		assertEquals(3, IdentityGarbageCollectionPolicy.MIN_MISSING_CHECKS);
		final long t0 = CurrentTimeUTC.getInMillis();
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t0);
		assertTrue(isStored(mB));
		assertEquals(t0, missingSince(mB));
		assertEquals(0, missingSince(mA));

		// Two checks only, though missing for longer than the minimal time
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME);
		assertTrue(isStored(mB));
		assertEquals(t0, missingSince(mB)); // Not changed by the next checks

		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + 1);
		assertFalse(isStored(mB));
		assertTrue(isStored(mA));
		assertTrue(isStoredAsOwnIdentity(mOwn));
	}

	public void testIdentityIsKeptUntilTheMinimalTime() throws Exception {
		final long t0 = CurrentTimeUTC.getInMillis();
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		for(long t = t0; t < t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME; t += 6 * HOUR)
			mIdentityManager.garbageCollectIdentities(t);
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME - 1);
		assertTrue(isStored(mB));
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME);
		assertFalse(isStored(mB));
	}

	/** An identity listed again, like the identities which a WoT which is being restored fetches again, is not missing anymore. */
	public void testIdentityListedAgainIsNotMissingAnymore() throws Exception {
		final long t0 = CurrentTimeUTC.getInMillis();
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t0);
		mIdentityManager.garbageCollectIdentities(t0 + HOUR);
		assertEquals(t0, missingSince(mB));

		poll(mOwn, mA, mB);
		mIdentityManager.garbageCollectIdentities(t0 + 2 * HOUR);
		assertEquals(0, missingSince(mB));

		// Missing again: The delay starts again
		final long t1 = t0 + 3 * HOUR;
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t1);
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + HOUR);
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + 2 * HOUR);
		assertTrue(isStored(mB));
		assertEquals(t1, missingSince(mB));
		mIdentityManager.garbageCollectIdentities(t1 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME);
		assertFalse(isStored(mB));
	}

	/**
	 * Since when an identity is missing is stored: A restart of Freetalk does not restart the delay. But the identity must also be
	 * missing from {@link IdentityGarbageCollectionPolicy#MIN_MISSING_CHECKS} checks during
	 * {@link IdentityGarbageCollectionPolicy#MIN_OBSERVATION_TIME} after the restart, while WoT may still be starting.
	 */
	public void testMissingSinceSurvivesARestart() throws Exception {
		final long t0 = CurrentTimeUTC.getInMillis();
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t0);

		reopenDatabase();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		mIdentityManager.registerIdentityDeletedCallback(mMessageManager, true);
		assertEquals(t0, missingSince(mB));

		final long t1 = t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + 24 * HOUR; // The node was stopped for a day
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t1);
		mIdentityManager.garbageCollectIdentities(t1 + 1);
		mIdentityManager.garbageCollectIdentities(t1 + IdentityGarbageCollectionPolicy.MIN_OBSERVATION_TIME - 1);
		assertTrue(isStored(mB));
		mIdentityManager.garbageCollectIdentities(t1 + IdentityGarbageCollectionPolicy.MIN_OBSERVATION_TIME);
		assertFalse(isStored(mB));
	}

	/** Deletes the identities until MIN_MISSING_TIME passed, from 3 checks. */
	void garbageCollectUntilDeletable(final long t0) {
		mIdentityManager.garbageCollectIdentities(t0);
		mIdentityManager.garbageCollectIdentities(t0 + HOUR);
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + HOUR);
		mIdentityManager.garbageCollectIdentities(t0 + 30 * IdentityGarbageCollectionPolicy.MIN_MISSING_TIME);
	}

	/**
	 * Issue #112: After the poll of a WoT whose database is empty, Freetalk 0.1 deleted all identities, the own identity too, with
	 * its board subscriptions and the messages of the identities. Now nothing is deleted, nor marked as missing, also after many
	 * days, and the own identity is shown as missing from WoT.
	 */
	public void testPollOfAnEmptyWoTDeletesNothing() throws Exception {
		poll(mOwn, mA, mB);
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), board.getName());
		storeMessage(mA, board, 0);
		assertEquals(1, countMessagesBy(mA));
		assertFalse(mIdentityManager.isMissingFromWoT(mIdentityManager.getOwnIdentity(mOwn.id)));

		pollEmptyWoT();
		garbageCollectUntilDeletable(CurrentTimeUTC.getInMillis());
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(mIdentityManager.isMissingFromWoT(mIdentityManager.getOwnIdentity(mOwn.id)));
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
		assertEquals(0, missingSince(mA));
		assertEquals(1, countMessagesBy(mA));
		assertEquals(1, mMessageManager.countMessages());
		assertEquals(1, mMessageManager.subscribedBoardIterator().size());

		// WoT restored the own identity, it lists it again
		poll(mOwn);
		assertFalse(mIdentityManager.isMissingFromWoT(mIdentityManager.getOwnIdentity(mOwn.id)));
	}

	/**
	 * A WoT which is being restored lists the own identity, then the identities of its trust tree gradually, over hours. They are not
	 * deleted meanwhile.
	 */
	public void testWoTBeingRestoredDeletesNothing() throws Exception {
		final TestIdentity c = newIdentity("c");
		poll(mOwn, mA, mB, c);
		final long t0 = CurrentTimeUTC.getInMillis();

		// The own identity was restored, WoT knows no other identity yet
		poll(mOwn);
		mIdentityManager.garbageCollectIdentities(t0); // Not used: WoT lists no identity
		assertEquals(0, missingSince(mA));

		poll(mOwn, mA); // WoT fetched the first identity
		mIdentityManager.garbageCollectIdentities(t0 + HOUR);
		assertEquals(t0 + HOUR, missingSince(mB));
		poll(mOwn, mA, mB);
		mIdentityManager.garbageCollectIdentities(t0 + 2 * HOUR);
		mIdentityManager.garbageCollectIdentities(t0 + 24 * HOUR);
		poll(mOwn, mA, mB, c);
		mIdentityManager.garbageCollectIdentities(t0 + 48 * HOUR);
		mIdentityManager.garbageCollectIdentities(t0 + 30 * IdentityGarbageCollectionPolicy.MIN_MISSING_TIME);
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
		assertTrue(isStored(c));
		assertEquals(0, missingSince(mB));
		assertEquals(0, missingSince(c));
	}

	/** A reply to {@code GetOwnIdentities} whose {@code Amount} does not match: no garbage collection. */
	public void testNoGarbageCollectionAfterAnIncompleteReply() throws Exception {
		poll(mOwn, mA, mB);
		final SimpleFieldSet incomplete = ownIdentitiesReply();
		incomplete.putOverwrite("Amount", "1");
		mIdentityManager.parseOwnIdentities(incomplete, Collections.<String>emptySet());
		mIdentityManager.importIdentities(snapshot(mOwn, mA));
		garbageCollectUntilDeletable(CurrentTimeUTC.getInMillis());
		assertTrue(isStoredAsOwnIdentity(mOwn));
		assertTrue(isStored(mA));
		assertTrue(isStored(mB));
		assertEquals(0, missingSince(mB));
	}

	/**
	 * An own identity which WoT does not list is never garbage collected, and no identity is garbage collected meanwhile: WoT does not
	 * list the identities which only it wants. The user can delete it: Then the garbage collection works again.
	 */
	public void testOwnIdentityMissingFromWoTIsKeptUntilTheUserDeletesIt() throws Exception {
		final TestIdentity own2 = newIdentity("own2");
		poll(new TestIdentity[] { mOwn, own2 }, snapshot(mOwn, mA, mB));
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(own2.id), board.getName());

		try {
			mIdentityManager.deleteOwnIdentity(own2.id);
			fail("WoT lists the own identity, it must not be deleted");
		} catch(IllegalStateException e) {}

		poll(new TestIdentity[] { mOwn }, snapshot(mOwn, mA));
		final long t0 = CurrentTimeUTC.getInMillis();
		garbageCollectUntilDeletable(t0);
		assertTrue(isStoredAsOwnIdentity(own2));
		assertTrue(mIdentityManager.isMissingFromWoT(mIdentityManager.getOwnIdentity(own2.id)));
		assertFalse(mIdentityManager.isMissingFromWoT(mIdentityManager.getOwnIdentity(mOwn.id)));
		assertTrue(isStored(mB));
		assertEquals(1, mMessageManager.subscribedBoardIterator().size());

		mIdentityManager.deleteOwnIdentity(own2.id);
		assertFalse(isStored(own2));
		assertEquals(0, mMessageManager.subscribedBoardIterator().size());

		garbageCollectUntilDeletable(t0);
		assertFalse(isStored(mB));
		assertTrue(isStored(mA));
	}

	/**
	 * Freetalk 0.1 deleted an own identity which WoT lists as a normal identity, e.g. because it was deleted from WoT but another own
	 * identity trusts it, and imported it again as a normal identity: its subscriptions were lost. It is kept now.
	 */
	public void testOwnIdentityListedAsNormalIdentityIsKept() throws Exception {
		final TestIdentity own2 = newIdentity("own2");
		poll(new TestIdentity[] { mOwn, own2 }, snapshot(mOwn));
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(own2.id), board.getName());

		poll(new TestIdentity[] { mOwn }, snapshot(mOwn, own2));
		assertTrue(isStoredAsOwnIdentity(own2));
		assertEquals(1, mMessageManager.subscribedBoardIterator().size());
	}

	/**
	 * Deletes more identities than {@link WoTIdentityManager#GARBAGE_COLLECTION_INITIAL_BATCH_SIZE}, in several batches, with their messages, message lists and
	 * statistics, and keeps the other ones and their messages.
	 */
	public void testGarbageCollectionDeletesInBatches() throws Exception {
		final int count = 3 * WoTIdentityManager.GARBAGE_COLLECTION_INITIAL_BATCH_SIZE + 5;
		final TestIdentity[] identities = new TestIdentity[count];
		for(int i = 0; i < count; ++i)
			identities[i] = newIdentity("i" + i);
		poll(mOwn, identities);
		poll(mOwn, mA); // Imports mA
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(mOwn.id), board.getName());
		for(int i = 0; i < 10; ++i)
			storeMessage(identities[i * 3], board, 0);
		storeMessage(mA, board, 0);
		assertEquals(11, mMessageManager.countMessages());
		assertEquals(11, mMessageManager.getAllIdentityStatistics().size());

		garbageCollectUntilDeletable(CurrentTimeUTC.getInMillis());
		for(TestIdentity identity : identities)
			assertFalse(isStored(identity));
		assertTrue(isStored(mA));
		assertEquals(1, mIdentityManager.countKnownIdentities());
		assertEquals(1, mMessageManager.countMessages());
		assertEquals(1, countMessagesBy(mA));
		assertEquals(1, mMessageManager.getAllIdentityStatistics().size());
		final plugins.Freetalk.db4o.query.Query q = db.query();
		q.constrain(MessageList.class);
		assertEquals(1, q.execute().size());
	}

	/** The garbage collection stops when Freetalk is terminated: The next one, after the restart, does the rest. */
	public void testGarbageCollectionStopsWhenTerminated() throws Exception {
		final long t0 = CurrentTimeUTC.getInMillis();
		poll(mOwn, mA, mB);
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t0);
		mIdentityManager.garbageCollectIdentities(t0 + HOUR);
		mIdentityManager.terminate();
		mIdentityManager.garbageCollectIdentities(t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + HOUR);
		assertTrue(isStored(mB));

		reopenDatabase();
		mIdentityManager = mFreetalk.getIdentityManager();
		final long t1 = t0 + IdentityGarbageCollectionPolicy.MIN_MISSING_TIME + 2 * HOUR;
		poll(mOwn, mA);
		mIdentityManager.garbageCollectIdentities(t1);
		mIdentityManager.garbageCollectIdentities(t1 + 1);
		mIdentityManager.garbageCollectIdentities(t1 + IdentityGarbageCollectionPolicy.MIN_OBSERVATION_TIME);
		assertFalse(isStored(mB));
	}

	/** FCP {@code ListOwnIdentities}: The field {@code MissingFromWoT} tells whether WoT lists the own identity. */
	public void testFCPListOwnIdentitiesTellsWhetherMissingFromWoT() throws Exception {
		poll(mOwn);
		assertEquals("false", listOwnIdentities().get(0).get("MissingFromWoT"));
		pollEmptyWoT();
		final List<SimpleFieldSet> replies = listOwnIdentities();
		assertEquals(2, replies.size());
		assertEquals("OwnIdentity", replies.get(0).get("Message"));
		assertEquals(mOwn.id, replies.get(0).get("ID"));
		assertEquals("true", replies.get(0).get("MissingFromWoT"));
		assertEquals("EndListOwnIdentities", replies.get(1).get("Message"));
	}

	private List<SimpleFieldSet> listOwnIdentities() {
		final List<SimpleFieldSet> replies = new ArrayList<SimpleFieldSet>();
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "ListOwnIdentities");
		new FCPInterface(mFreetalk).handle(new PluginReplySender("plugins.Freetalk.Freetalk", "test", "test") {
			@Override public void send(SimpleFieldSet reply, Bucket bucket) {
				replies.add(reply);
			}
		}, params, null, 2);
		return replies;
	}
}
