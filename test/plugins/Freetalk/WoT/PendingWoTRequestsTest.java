/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.util.concurrent.ExecutionException;

import org.junit.Before;
import org.junit.Test;

import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;

import freenet.clients.fcp.FCPPluginMessage;
import freenet.support.SimpleFieldSet;

public final class PendingWoTRequestsTest {

	private static final long BUSY_DELAY = 3000;
	private static final long LOST_DELAY = 60000;

	private int mAvailableCount;
	private PendingWoTRequests mRequests;

	@Before public void setUp() {
		mAvailableCount = 0;
		mRequests = new PendingWoTRequests(BUSY_DELAY, LOST_DELAY, new PendingWoTRequests.Listener() {
			@Override public void onWoTAvailable() {
				++mAvailableCount;
			}
		});
	}

	private static FCPPluginMessage request(String message) {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", message);
		return FCPPluginMessage.construct(params, null);
	}

	private static FCPPluginMessage reply(FCPPluginMessage request, String message) {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", message);
		return FCPPluginMessage.constructReplyMessage(request, params, null, true, null, null);
	}

	private static Throwable failure(PendingWoTRequests.Request request) throws InterruptedException {
		assertTrue(request.getResult().isDone());
		try {
			request.getResult().get();
			fail("Did not fail");
			return null;
		} catch(ExecutionException e) {
			return e.getCause();
		}
	}

	@Test public void testRepliesAreMatchedByIdentifier() throws Exception {
		final FCPPluginMessage m1 = request("GetOwnIdentities");
		final FCPPluginMessage m2 = request("GetIdentity");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "OwnIdentities", 0);
		final PendingWoTRequests.Request r2 = mRequests.add(m2, "Identity", 10);
		assertEquals(2, mRequests.size());
		assertSame(r1, mRequests.getOldest());

		// In another order than sent
		assertSame(r2, mRequests.onReply(reply(m2, "Identity"), 20));
		assertFalse(r1.getResult().isDone());
		assertEquals("Identity", r2.getResult().get().get("Message"));
		assertNull(mRequests.get(m2.identifier));

		assertNull(mRequests.onReply(reply(m2, "Identity"), 30)); // Only once
		assertNull(mRequests.onReply(reply(request("GetIdentity"), "Identity"), 30)); // Unknown
		assertNull(mRequests.onReply(m1, 30)); // Not a reply
		assertFalse(r1.getResult().isDone());

		assertSame(r1, mRequests.onReply(reply(m1, "OwnIdentities"), 40));
		assertEquals("OwnIdentities", r1.getResult().get().get("Message"));
		assertEquals(0, mRequests.size());
		assertNull(mRequests.getOldest());
		assertEquals(0, mAvailableCount);
	}

	@Test public void testFailedReplies() throws Exception {
		final FCPPluginMessage m1 = request("GetIdentity");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "Identity", 0);
		final SimpleFieldSet error = new SimpleFieldSet(true);
		error.putOverwrite("Message", "Error");
		error.putOverwrite("OriginalMessage", "GetIdentity");
		error.putOverwrite("Description", "plugins.WebOfTrust.exceptions.UnknownIdentityException: abc");
		mRequests.onReply(FCPPluginMessage.constructReplyMessage(m1, error, null, true, null, null), 1);
		assertTrue(failure(r1) instanceof NoSuchIdentityException);

		final FCPPluginMessage m2 = request("SetTrust");
		final PendingWoTRequests.Request r2 = mRequests.add(m2, "TrustSet", 2);
		error.putOverwrite("Description", "Something else");
		mRequests.onReply(FCPPluginMessage.constructReplyMessage(m2, error, null, true, null, null), 3);
		final Throwable f2 = failure(r2);
		assertFalse(f2 instanceof NoSuchIdentityException);
		assertTrue(f2.getMessage().contains("Something else"));

		// fred replies without params if the message handler of WoT threw
		final FCPPluginMessage m3 = request("SetTrust");
		final PendingWoTRequests.Request r3 = mRequests.add(m3, "TrustSet", 4);
		mRequests.onReply(FCPPluginMessage.constructReplyMessage(m3, null, null, false, "InternalError", "It threw"), 5);
		assertTrue(failure(r3).getMessage().contains("It threw"));

		final FCPPluginMessage m4 = request("SetTrust");
		final PendingWoTRequests.Request r4 = mRequests.add(m4, "TrustSet", 6);
		mRequests.onReply(reply(m4, "Identity"), 7);
		assertTrue(failure(r4).getMessage().contains("unexpected reply"));

		assertEquals(0, mRequests.size());
	}

	@Test public void testSendFailed() throws Exception {
		final FCPPluginMessage m1 = request("GetIdentity");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "Identity", 0);
		final WoTDisconnectedException e = new WoTDisconnectedException();
		mRequests.onSendFailed(r1, e);
		assertSame(e, failure(r1));
		assertEquals(0, mRequests.size());
		assertNull(mRequests.onReply(reply(m1, "Identity"), 1));
	}

	@Test(expected = IllegalArgumentException.class) public void testSentTwice() {
		final FCPPluginMessage m1 = request("GetIdentity");
		mRequests.add(m1, "Identity", 0);
		mRequests.add(m1, "Identity", 0);
	}

	@Test public void testBusy() throws Exception {
		assertFalse(mRequests.isBusy(0));
		final FCPPluginMessage m1 = request("SetTrust");
		mRequests.add(m1, "TrustSet", 1000);
		assertFalse(mRequests.isBusy(1000 + BUSY_DELAY - 1));
		assertTrue(mRequests.isBusy(1000 + BUSY_DELAY));

		final FCPPluginMessage m2 = request("GetOwnIdentities");
		mRequests.add(m2, "OwnIdentities", 2000);
		assertTrue(mRequests.isBusy(100000));
		mRequests.onReply(reply(m2, "OwnIdentities"), 100000);
		// WoT got its lock again: m1 gets it soon, see testSlowWoTWhichKeepsReplyingIsNotBusy()
		assertEquals(1, mAvailableCount);
		assertFalse(mRequests.isBusy(100000));
		assertFalse(mRequests.isBusy(100000 + BUSY_DELAY - 1));
		assertTrue(mRequests.isBusy(100000 + BUSY_DELAY)); // m1 still waits, and WoT did not reply meanwhile

		mRequests.onReply(reply(m1, "TrustSet"), 100000 + BUSY_DELAY + 1);
		assertEquals(2, mAvailableCount); // WoT replied to the request which kept it busy
		assertFalse(mRequests.isBusy(100000 + BUSY_DELAY + 1));
		assertFalse(mRequests.isBusy(1000000)); // No request waits
	}

	/**
	 * WoT slow but alive, as while it imports its whole graph again: It handles one request at a time and replies to each after more
	 * than the busy delay, but it keeps replying. Freetalk sends several chains of requests meanwhile, e.g. a poll and the value
	 * fetcher, each sends its next request when WoT replied to its previous one. A request which waits for its turn must not make WoT
	 * busy: the next request of the other chain would be refused, and the chains would make each other fail, e.g. the poll would never
	 * complete.
	 */
	@Test public void testSlowWoTWhichKeepsReplyingIsNotBusy() throws Exception {
		final long replyTime = 2 * BUSY_DELAY; // Per request
		final FCPPluginMessage poll1 = request("GetOwnIdentities");
		mRequests.add(poll1, "OwnIdentities", 0);
		final FCPPluginMessage value1 = request("GetIdentity");
		mRequests.add(value1, "Identity", 0);

		mRequests.onReply(reply(poll1, "OwnIdentities"), replyTime);
		// value1 waited for more than the busy delay, but WoT just replied: the poll sends its next step
		assertFalse(mRequests.isBusy(replyTime));
		final FCPPluginMessage poll2 = request("GetIdentitiesByScore");
		mRequests.add(poll2, "Identities", replyTime);

		mRequests.onReply(reply(value1, "Identity"), 2 * replyTime);
		assertFalse(mRequests.isBusy(2 * replyTime)); // The value fetcher sends its next request
		final FCPPluginMessage value2 = request("GetIdentity");
		mRequests.add(value2, "Identity", 2 * replyTime);

		mRequests.onReply(reply(poll2, "Identities"), 3 * replyTime);
		assertFalse(mRequests.isBusy(3 * replyTime));

		// WoT stops replying, e.g. it computes scores: busy once it did not reply for the busy delay
		assertFalse(mRequests.isBusy(3 * replyTime + BUSY_DELAY - 1));
		assertTrue(mRequests.isBusy(3 * replyTime + BUSY_DELAY));
		final int available = mAvailableCount;
		mRequests.onReply(reply(value2, "Identity"), 10 * replyTime);
		assertEquals(available + 1, mAvailableCount); // The main loop polls at once if it skipped a poll
		assertFalse(mRequests.isBusy(10 * replyTime));
	}

	/** A reply to a message which WoT answers without its lock does not tell that WoT is not busy. */
	@Test public void testReplyWithoutLockIsNoProgress() throws Exception {
		final FCPPluginMessage m1 = request("SetTrust");
		mRequests.add(m1, "TrustSet", 0);
		final FCPPluginMessage ping = request("Ping");
		mRequests.add(ping, "Pong", BUSY_DELAY);
		mRequests.onReply(reply(ping, "Pong"), BUSY_DELAY);
		assertTrue(mRequests.isBusy(BUSY_DELAY));
		assertEquals(0, mAvailableCount);
	}

	@Test public void testQuickReplyDoesNotCallListener() throws Exception {
		final FCPPluginMessage m1 = request("GetIdentity");
		mRequests.add(m1, "Identity", 0);
		mRequests.onReply(reply(m1, "Identity"), BUSY_DELAY - 1);
		assertEquals(0, mAvailableCount);
	}

	@Test public void testPingDoesNotMakeBusy() throws Exception {
		final FCPPluginMessage ping = request("Ping");
		final PendingWoTRequests.Request r = mRequests.add(ping, "Pong", 0);
		assertFalse(mRequests.isBusy(10 * BUSY_DELAY));
		assertNull(mRequests.getOldest());

		final FCPPluginMessage m1 = request("SetTrust");
		mRequests.add(m1, "TrustSet", 0);
		assertTrue(mRequests.isBusy(BUSY_DELAY));
		mRequests.onReply(reply(ping, "Pong"), BUSY_DELAY); // Ping is answered without the lock of WoT
		assertEquals("Pong", r.getResult().get().get("Message"));
		assertTrue(mRequests.isBusy(BUSY_DELAY + 2 * LOST_DELAY)); // So the SetTrust is not lost
	}

	/** WoT answers GetIntroductionPuzzle without its lock, like Ping: A fast reply does not make the older requests lost. */
	@Test public void testGetIntroductionPuzzleDoesNotMakeLost() throws Exception {
		final FCPPluginMessage m1 = request("SetTrust");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "TrustSet", 0);
		final FCPPluginMessage puzzle = request("GetIntroductionPuzzle");
		final PendingWoTRequests.Request r2 = mRequests.add(puzzle, "IntroductionPuzzle", 1000);
		assertFalse(r2.mNeedsWoTLock);
		assertSame(r1, mRequests.getOldest());

		mRequests.onReply(reply(puzzle, "IntroductionPuzzle"), 2000);
		assertEquals("IntroductionPuzzle", r2.getResult().get().get("Message"));
		assertTrue(mRequests.isBusy(2000 + 2 * LOST_DELAY)); // The SetTrust still waits for the lock of WoT: not lost
		assertFalse(r1.getResult().isDone());

		final FCPPluginMessage m3 = request("GetIntroductionPuzzles"); // Takes the lock of WoT, through its IntroductionClient
		assertTrue(mRequests.add(m3, "IntroductionPuzzles", 3000).mNeedsWoTLock);
	}

	@Test public void testLostReply() throws Exception {
		final FCPPluginMessage m1 = request("SetTrust");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "TrustSet", 0);
		final FCPPluginMessage m2 = request("GetOwnIdentities");
		mRequests.add(m2, "OwnIdentities", 1000);
		final FCPPluginMessage m3 = request("GetIdentity");
		final PendingWoTRequests.Request r3 = mRequests.add(m3, "Identity", 2000);

		// WoT is busy for long: not lost
		assertTrue(mRequests.isBusy(10 * LOST_DELAY));
		assertFalse(r1.getResult().isDone());

		// A later request is answered: the one sent before is waited for during the lost delay
		final long replyTime = 10 * LOST_DELAY;
		mRequests.onReply(reply(m2, "OwnIdentities"), replyTime);
		assertEquals(1, mAvailableCount); // WoT replied again
		assertTrue(mRequests.isBusy(replyTime + LOST_DELAY - 1)); // But not to r1 and r3 during the busy delay
		assertFalse(r1.getResult().isDone());

		assertTrue(mRequests.isBusy(replyTime + LOST_DELAY)); // r3 was sent after: not lost
		assertTrue(failure(r1) instanceof WoTDisconnectedException);
		assertFalse(r3.getResult().isDone());
		assertEquals(1, mRequests.size());
		assertNull(mRequests.onReply(reply(m1, "TrustSet"), replyTime + LOST_DELAY)); // Too late
		assertEquals(1, mAvailableCount);

		mRequests.onReply(reply(m3, "Identity"), replyTime + LOST_DELAY + 1);
		assertEquals(2, mAvailableCount);
		assertFalse(mRequests.isBusy(replyTime + LOST_DELAY + 1));
	}

	@Test public void testLostReplyMakesAvailable() throws Exception {
		final FCPPluginMessage m1 = request("SetTrust");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "TrustSet", 0);
		final FCPPluginMessage m2 = request("GetOwnIdentities");
		mRequests.add(m2, "OwnIdentities", 1);
		mRequests.onReply(reply(m2, "OwnIdentities"), BUSY_DELAY);
		assertEquals(1, mAvailableCount); // WoT replied again
		assertTrue(mRequests.isBusy(2 * BUSY_DELAY)); // But not to r1 during the busy delay
		assertEquals(1, mAvailableCount);
		assertFalse(mRequests.isBusy(BUSY_DELAY + LOST_DELAY));
		assertTrue(failure(r1) instanceof WoTDisconnectedException);
		assertEquals(2, mAvailableCount);
	}

	@Test public void testFailAll() throws Exception {
		final FCPPluginMessage m1 = request("SetTrust");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "TrustSet", 0);
		final PendingWoTRequests.Request r2 = mRequests.add(request("Ping"), "Pong", 0);
		assertTrue(mRequests.isBusy(BUSY_DELAY));
		mRequests.failAll();
		assertTrue(failure(r1) instanceof WoTDisconnectedException);
		assertTrue(failure(r2) instanceof WoTDisconnectedException);
		assertEquals(0, mRequests.size());
		assertFalse(mRequests.isBusy(BUSY_DELAY));
		assertNull(mRequests.onReply(reply(m1, "TrustSet"), BUSY_DELAY));
		assertEquals(0, mAvailableCount); // The connection is gone, WoT did not reply
	}

	@Test public void testCallbacksAreCalledWithoutLock() throws Exception {
		final FCPPluginMessage m1 = request("GetIdentity");
		final PendingWoTRequests.Request r1 = mRequests.add(m1, "Identity", 0);
		final boolean[] called = new boolean[1];
		r1.getResult().whenComplete((reply, failure) -> {
			assertFalse(Thread.holdsLock(mRequests));
			called[0] = true;
		});
		mRequests.onReply(reply(m1, "Identity"), 1);
		assertTrue(called[0]);
	}

}
