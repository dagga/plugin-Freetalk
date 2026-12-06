/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import org.junit.Test;

import freenet.support.SimpleFieldSet;

/** Tests {@link FetchQueue}, and {@link WoTIdentityManager#hasFreetalkContext(SimpleFieldSet, int)}. */
public final class FetchQueueTest {

	@Test public void testOneJobAtATime() {
		final FetchQueue<String> queue = new FetchQueue<String>(10);
		assertTrue(queue.add("a")); // The caller must schedule the job
		assertFalse(queue.add("b")); // It is scheduled already
		assertFalse(queue.add("c"));

		assertEquals("a", queue.take()); // In the order in which they were added
		assertFalse(queue.add("d")); // The job is running
		assertEquals("b", queue.take());
		assertEquals("c", queue.take());
		assertEquals("d", queue.take());
		assertNull(queue.take()); // The job ends

		assertTrue(queue.add("e")); // The next one must be scheduled
		assertEquals("e", queue.take());
		assertNull(queue.take());
	}

	@Test public void testKeyQueuedOnce() {
		final FetchQueue<String> queue = new FetchQueue<String>(10);
		assertTrue(queue.add("a"));
		assertFalse(queue.add("a"));
		assertEquals(1, queue.size());
		assertEquals("a", queue.take());
		assertNull(queue.take());
	}

	@Test public void testMaxSize() {
		final FetchQueue<Integer> queue = new FetchQueue<Integer>(2);
		assertTrue(queue.add(1));
		assertFalse(queue.add(2));
		assertFalse(queue.add(3)); // Dropped, the next read adds it again
		assertEquals(2, queue.size());
		assertEquals(Integer.valueOf(1), queue.take());
		assertFalse(queue.add(3)); // There is room again
		assertEquals(Integer.valueOf(2), queue.take());
		assertEquals(Integer.valueOf(3), queue.take());
		assertNull(queue.take());
	}

	@Test public void testClearEndsTheJob() {
		final FetchQueue<String> queue = new FetchQueue<String>(10);
		assertTrue(queue.add("a"));
		assertFalse(queue.add("b"));
		queue.clear(); // For example because WoT does not answer
		assertEquals(0, queue.size());
		assertTrue(queue.add("c")); // A new job must be scheduled
		assertEquals("c", queue.take());
		assertNull(queue.take());
	}

	@Test(expected = NullPointerException.class) public void testNullKey() {
		new FetchQueue<String>(1).add(null);
	}

	@Test(expected = IllegalArgumentException.class) public void testInvalidMaxSize() {
		new FetchQueue<String>(0);
	}

	/** The reply of WoT to {@code GetOwnIdentities} lists the contexts of each own identity, see parseOwnIdentities(). */
	@Test public void testHasFreetalkContext() {
		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Identity0", "id0");
		reply.putOverwrite("Contexts0.Context0", "Introduction");
		reply.putOverwrite("Contexts0.Context1", "Freetalk");
		reply.putOverwrite("Identity1", "id1");
		reply.putOverwrite("Contexts1.Context0", "Sone");
		reply.putOverwrite("Identity2", "id2");

		assertTrue(WoTIdentityManager.hasFreetalkContext(reply, 0));
		assertFalse(WoTIdentityManager.hasFreetalkContext(reply, 1));
		assertFalse(WoTIdentityManager.hasFreetalkContext(reply, 2)); // No context at all
	}
}
