/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageRatingException;
import plugins.Freetalk.exceptions.WoTBusyException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;
import plugins.Freetalk.util.CurrentTimeUTC;

import freenet.keys.FreenetURI;

/**
 * Tests the pending trust changes of {@link WoTMessageRating}: {@link WoTMessageManager#rateMessage(WoTOwnIdentity, WoTMessage, byte)}
 * and {@link WoTMessageManager#deleteMessageRatingAndRevertEffect(plugins.Freetalk.MessageRating)} only store them, and
 * {@link WoTMessageManager#sendPendingTrustChanges(WoTMessageManager.TrustSetter)} sends them to a fake WoT.
 *
 * In unit tests, the {@link WoTIdentityManager} says that the current trust is 0.
 */
public class WoTMessageRatingTest extends DatabaseBasedTest {

	/** Records the trust values which {@link WoTMessageManager#sendPendingTrustChanges(WoTMessageManager.TrustSetter)} sets. */
	private final class FakeWoT implements WoTMessageManager.TrustSetter {
		/** The calls which succeeded, see {@link WoTMessageRatingTest#call(WoTIdentity, int)}. */
		final List<String> mCalls = new ArrayList<String>();

		/** If not null, thrown by the next calls. */
		Exception mFailure = null;

		/** If not null, run by the next call before it returns, as if the user did something while WoT handles the call. */
		Runnable mDuringCall = null;

		/** If not null, the next call returns it instead of completing at once: The test completes it, as if WoT replied later. */
		CompletableFuture<Void> mReply = null;

		@Override public CompletableFuture<Void> setTrust(WoTOwnIdentity truster, WoTIdentity trustee, byte trust) {
			assertSame(mRater, truster);

			if(mReply != null) {
				final CompletableFuture<Void> reply = mReply;
				mReply = null;
				return reply.thenRun(() -> mCalls.add(call(trustee, trust)));
			}

			if(mDuringCall != null) {
				final Runnable duringCall = mDuringCall;
				mDuringCall = null;
				duringCall.run();
			}

			final CompletableFuture<Void> result = new CompletableFuture<Void>();
			if(mFailure != null)
				result.completeExceptionally(mFailure);
			else {
				mCalls.add(call(trustee, trust));
				result.complete(null);
			}
			return result;
		}
	}

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity mRater;
	private WoTOwnIdentity mAuthor;
	private WoTOwnIdentity mOtherAuthor;

	private Set<Board> mBoards;

	private int mMessageListIndex = 0;

	private long mLastMessageDate;

	private FakeWoT mWoT;

	@Override protected void setUp() throws Exception {
		super.setUp();

		mMessageManager = mFreetalk.getMessageManager();
		mWoT = new FakeWoT();

		final String[] requestSSKs = new String[] {
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@OHIaAMNpKIgdbkWPCOb9phCQoa015NAoiA0ud-9a4TM,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQACAAE/WoT"
		};
		final String[] insertSSKs = new String[] {
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"SSK@RGNZ2LrmnS3DjX5DfpUfDpaqWnMmaLBVH9X8uB9CgRc,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQECAAE/WoT"
		};
		final WoTOwnIdentity[] identities = new WoTOwnIdentity[requestSSKs.length];
		for(int i = 0; i < requestSSKs.length; ++i) {
			final FreenetURI requestURI = new FreenetURI(requestSSKs[i]);
			final FreenetURI insertURI = new FreenetURI(insertSSKs[i]);
			identities[i] = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "nickname" + i);
			identities[i].initializeTransient(mFreetalk);
			identities[i].storeWithoutCommit();
		}
		Persistent.checkedCommit(db, this);
		mRater = identities[0];
		mAuthor = identities[1];
		mOtherAuthor = identities[2];

		mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.subscribeToBoard(mRater, "eng.test");
		mBoards = new HashSet<Board>();
		mBoards.add(mMessageManager.getBoardByName("eng.test"));

		// Start in the past because class Message replaces dates which are in the future.
		mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;
	}

	/** Stores a thread by the author, like a downloaded one. */
	private WoTMessage storeMessage(WoTOwnIdentity author) throws Exception {
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final FreenetURI listURI = WoTMessageList.assembleURI(author.getRequestURI(), mMessageListIndex++);
		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		uri.initializeTransient(mFreetalk);
		final MessageID id = MessageID.construct(uri.getMessageID());
		final Date date = new Date(mLastMessageDate += 1000);
		final Board board = mBoards.iterator().next();

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(id, freenetURI, board, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, author, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, freenetURI, id, null, null, mBoards, board, author,
			"title", date, "text", null);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message);
		return (WoTMessage)mMessageManager.get(message.getID());
	}

	private static String call(WoTIdentity trustee, int trust) {
		return trustee.getNickname() + "=" + trust;
	}

	private void assertPending(WoTMessageRating rating, int trustToSet, boolean deleted) {
		assertTrue(db.isStored(rating));
		assertTrue(rating.isTrustChangePending());
		assertEquals(trustToSet, rating.getTrustToSet());
		assertEquals(deleted, rating.isDeleted());
	}

	private void assertApplied(WoTMessageRating rating) {
		assertTrue(db.isStored(rating));
		assertFalse(rating.isTrustChangePending());
		assertFalse(rating.isDeleted());
	}

	private void assertNotRated(WoTMessage message) {
		try {
			mMessageManager.getMessageRating(mRater, message);
			fail("Rated: " + message);
		} catch(NoSuchMessageRatingException e) {}
	}

	public void testRatingIsSentInTheBackground() throws Exception {
		final WoTMessage message = storeMessage(mAuthor);
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, message, (byte)10);

		assertPending(rating, 10, false);
		assertSame(rating, mMessageManager.getMessageRating(mRater, message));
		assertTrue(mWoT.mCalls.isEmpty());

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 10)), mWoT.mCalls);
		assertApplied(rating);

		// Nothing to send anymore.
		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(1, mWoT.mCalls.size());
	}

	public void testRatingTwiceFails() throws Exception {
		final WoTMessage message = storeMessage(mAuthor);
		mMessageManager.rateMessage(mRater, message, (byte)10);
		try {
			mMessageManager.rateMessage(mRater, message, (byte)10);
			fail();
		} catch(IllegalArgumentException e) {}
		assertEquals(1, mMessageManager.getAllMessageRatings(message).size());
	}

	/** Two ratings of the same author before the first was sent: The second includes the first, only it is sent. */
	public void testPendingRatingsOfTheSameAuthorAddUp() throws Exception {
		final WoTMessageRating rating1 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		final WoTMessageRating rating2 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		final WoTMessageRating other = mMessageManager.rateMessage(mRater, storeMessage(mOtherAuthor), (byte)-10);

		assertApplied(rating1);
		assertPending(rating2, 20, false);
		assertPending(other, -10, false);

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(2, mWoT.mCalls.size());
		assertTrue(mWoT.mCalls.contains(call(mAuthor, 20)));
		assertTrue(mWoT.mCalls.contains(call(mOtherAuthor, -10)));
		assertApplied(rating2);
		assertApplied(other);
	}

	public void testRatingCannotExceedTheTrustLimit() throws Exception {
		for(int i = 0; i < 10; ++i)
			mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		final WoTMessage message = storeMessage(mAuthor);
		try {
			mMessageManager.rateMessage(mRater, message, (byte)10);
			fail();
		} catch(IllegalArgumentException e) {}
		assertNotRated(message);

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 100)), mWoT.mCalls);
	}

	/** A removed rating stays stored, hidden, until the trust change which reverts it was sent. */
	public void testRemovalIsSentInTheBackground() throws Exception {
		final WoTMessage message = storeMessage(mAuthor);
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, message, (byte)-10);
		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertApplied(rating);

		mMessageManager.deleteMessageRatingAndRevertEffect(rating);
		assertPending(rating, 10, true); // The current trust is 0 in unit tests, see WoTIdentityManager.getTrustWithoutFCP().
		assertNotRated(message);

		// Removing it again does nothing.
		mMessageManager.deleteMessageRatingAndRevertEffect(rating);
		assertPending(rating, 10, true);

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, -10), call(mAuthor, 10)), mWoT.mCalls);
		assertFalse(db.isStored(rating));
		assertEquals(0, mMessageManager.getAllMessageRatings(message).size());
	}

	/** Removing a rating which was not sent yet reverts it from its pending trust value, which may include other ratings. */
	public void testRemovalOfAPendingRating() throws Exception {
		final WoTMessageRating rating1 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		final WoTMessageRating rating2 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		mMessageManager.deleteMessageRatingAndRevertEffect(rating2);
		assertPending(rating2, 10, true);
		assertApplied(rating1);

		mMessageManager.deleteMessageRatingAndRevertEffect(rating1);
		assertPending(rating1, 0, true);
		assertFalse(db.isStored(rating2)); // Its trust change was included in the one of rating1.

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 0)), mWoT.mCalls);
		assertFalse(db.isStored(rating1));
	}

	/** Rating a message again while the removal of its previous rating is pending. */
	public void testRatingAgainWhileTheRemovalIsPending() throws Exception {
		final WoTMessage message = storeMessage(mAuthor);
		final WoTMessageRating rating1 = mMessageManager.rateMessage(mRater, message, (byte)10);
		mMessageManager.deleteMessageRatingAndRevertEffect(rating1);

		final WoTMessageRating rating2 = mMessageManager.rateMessage(mRater, message, (byte)-10);
		assertFalse(db.isStored(rating1));
		assertPending(rating2, -10, false);
		assertSame(rating2, mMessageManager.getMessageRating(mRater, message));
		assertEquals(1, mMessageManager.getAllMessageRatings(message).size());

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, -10)), mWoT.mCalls);
	}

	/** A trust change which failed stays pending and is sent again with the same absolute value. */
	public void testFailedTrustChangeIsSentAgain() throws Exception {
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		mWoT.mFailure = new WoTDisconnectedException();
		assertFalse(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertPending(rating, 10, false);

		mWoT.mFailure = new Exception("WoT replied with an error");
		assertFalse(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertPending(rating, 10, false);

		// A timeout does not apply the rating twice: The next rating adds to the pending value, not to the trust in WoT.
		final WoTMessageRating rating2 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		assertPending(rating2, 20, false);

		mWoT.mFailure = null;
		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 20)), mWoT.mCalls);
		assertApplied(rating);
		assertApplied(rating2);
	}

	/** If WoT does not know the identities anymore, the trust change is dropped instead of being sent forever. */
	public void testTrustChangeOfUnknownIdentityIsDropped() throws Exception {
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		mWoT.mFailure = new NoSuchIdentityException("UnknownIdentityException");
		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertApplied(rating);
	}

	/**
	 * The trust changes are sent without waiting for WoT: The result completes when WoT replied, and the trust change stays pending
	 * until then.
	 */
	public void testTrustChangeIsAppliedWhenWoTReplies() throws Exception {
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		final CompletableFuture<Void> reply = new CompletableFuture<Void>();
		mWoT.mReply = reply;
		final CompletableFuture<Boolean> result = mMessageManager.sendPendingTrustChanges(mWoT);
		assertFalse(result.isDone());
		assertPending(rating, 10, false);

		reply.complete(null);
		assertTrue(result.get());
		assertEquals(Arrays.asList(call(mAuthor, 10)), mWoT.mCalls);
		assertApplied(rating);
	}

	/** While WoT is busy, the trust changes stay pending and the next ones are not sent: they would fail too. */
	public void testTrustChangesAreNotSentWhileWoTIsBusy() throws Exception {
		final WoTMessageRating rating1 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		final WoTMessageRating rating2 = mMessageManager.rateMessage(mRater, storeMessage(mOtherAuthor), (byte)-10);

		mWoT.mFailure = new WoTBusyException();
		assertFalse(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertPending(rating1, 10, false);
		assertPending(rating2, -10, false);

		mWoT.mFailure = null;
		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(2, mWoT.mCalls.size());
		assertApplied(rating1);
		assertApplied(rating2);
	}

	/**
	 * A rating stored while WoT handles the trust change of a previous rating of the same author: The sent value is not marked as
	 * applied for the new rating, whose value is sent next.
	 */
	public void testRatingWhileTheTrustChangeIsSent() throws Exception {
		final WoTMessageRating rating1 = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);
		final WoTMessage message2 = storeMessage(mAuthor);
		final WoTMessageRating[] rating2 = new WoTMessageRating[1];
		mWoT.mDuringCall = new Runnable() {
			@Override public void run() {
				try {
					rating2[0] = mMessageManager.rateMessage(mRater, message2, (byte)10);
				} catch(Exception e) {
					throw new RuntimeException(e);
				}
			}
		};

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 10)), mWoT.mCalls);
		assertApplied(rating1);
		assertPending(rating2[0], 20, false);

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 10), call(mAuthor, 20)), mWoT.mCalls);
		assertApplied(rating2[0]);
	}

	/** Deleting a rating automatically, e.g. because its author was deleted, drops its pending trust change. */
	public void testDeletionWithoutRevertingDropsTheTrustChange() throws Exception {
		final WoTMessageRating rating = mMessageManager.rateMessage(mRater, storeMessage(mAuthor), (byte)10);

		mMessageManager.deleteMessageRatingWithoutRevertingEffect(rating);
		assertFalse(db.isStored(rating));

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertTrue(mWoT.mCalls.isEmpty());
	}

	/** The pending trust changes are stored in the database, so they are sent after a restart. */
	public void testPendingTrustChangeSurvivesRestart() throws Exception {
		final WoTMessage message = storeMessage(mAuthor);
		mMessageManager.rateMessage(mRater, message, (byte)10);
		final String messageID = message.getID();
		final String raterID = mRater.getID();
		final String authorID = mAuthor.getID();

		reopenDatabase();
		mMessageManager = mFreetalk.getMessageManager();
		mRater = mFreetalk.getIdentityManager().getOwnIdentity(raterID);
		mAuthor = mFreetalk.getIdentityManager().getOwnIdentity(authorID);

		final WoTMessageRating rating = mMessageManager.getMessageRating(mRater, mMessageManager.get(messageID));
		assertPending(rating, 10, false);

		assertTrue(mMessageManager.sendPendingTrustChanges(mWoT).get());
		assertEquals(Arrays.asList(call(mAuthor, 10)), mWoT.mCalls);
	}
}
