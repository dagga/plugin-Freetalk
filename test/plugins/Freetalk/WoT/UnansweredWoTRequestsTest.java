/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import org.junit.Test;

public final class UnansweredWoTRequestsTest {

	@Test public void testWaitsUntilAllRepliesArrived() {
		final UnansweredWoTRequests requests = new UnansweredWoTRequests(1000);
		assertFalse(requests.isWaiting(0));
		assertEquals(-1, requests.getOldestTimeoutTime());

		requests.add("a", "SetTrust", 10);
		requests.add("b", "GetOwnIdentities", 20);
		assertTrue(requests.isWaiting(30));
		assertEquals(10, requests.getOldestTimeoutTime());
		assertEquals(2, requests.size());

		assertNull(requests.remove("unknown")); // Not waited for
		assertEquals("SetTrust", requests.remove("a"));
		assertNull(requests.remove("a")); // Only once
		assertTrue(requests.isWaiting(30));
		assertEquals(20, requests.getOldestTimeoutTime());

		assertEquals("GetOwnIdentities", requests.remove("b"));
		assertFalse(requests.isWaiting(30));
	}

	@Test public void testStopsWaitingAfterMaxWait() {
		final UnansweredWoTRequests requests = new UnansweredWoTRequests(1000);
		requests.add("a", "SetTrust", 0);
		requests.add("b", "GetIdentitiesByScore", 500);
		assertTrue(requests.isWaiting(999));
		assertTrue(requests.isWaiting(1000)); // a dropped, b still waited for
		assertEquals(1, requests.size());
		assertNull(requests.remove("a"));
		assertFalse(requests.isWaiting(1500));
		assertEquals(0, requests.size());
	}

	@Test public void testClear() {
		final UnansweredWoTRequests requests = new UnansweredWoTRequests(1000);
		requests.add("a", "SetTrust", 0);
		requests.clear();
		assertFalse(requests.isWaiting(1));
		assertNull(requests.remove("a"));
	}

	@Test(expected = IllegalArgumentException.class) public void testInvalidMaxWait() {
		new UnansweredWoTRequests(0);
	}

}
