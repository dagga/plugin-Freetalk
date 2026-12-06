/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.util;

import static org.junit.Assert.*;

import org.junit.Test;

/** Tests {@link LastKnownValueCache}, which caches the trust counts of the authors for the thread page. */
public final class LastKnownValueCacheTest {

	private static final long FRESH = 5 * 60 * 1000;

	@Test public void testMissing() {
		final LastKnownValueCache<String, Integer> cache = new LastKnownValueCache<String, Integer>(10, FRESH);
		assertNull(cache.getFresh("a", 0));
		assertNull(cache.getLastKnown("a"));
	}

	@Test public void testFreshThenOnlyLastKnown() {
		final LastKnownValueCache<String, Integer> cache = new LastKnownValueCache<String, Integer>(10, FRESH);
		cache.put("a", 1, 1000);
		assertEquals(Integer.valueOf(1), cache.getFresh("a", 1000));
		assertEquals(Integer.valueOf(1), cache.getFresh("a", 1000 + FRESH - 1));
		assertNull(cache.getFresh("a", 1000 + FRESH)); // Must be fetched again...
		assertEquals(Integer.valueOf(1), cache.getLastKnown("a")); // ... but can be shown meanwhile
		assertEquals(1, cache.size()); // Not forgotten

		cache.put("a", 2, 1000 + FRESH);
		assertEquals(Integer.valueOf(2), cache.getFresh("a", 1000 + FRESH));
		assertEquals(Integer.valueOf(2), cache.getLastKnown("a"));
	}

	@Test public void testClockGoingBackIsNotFresh() {
		final LastKnownValueCache<String, Integer> cache = new LastKnownValueCache<String, Integer>(10, FRESH);
		cache.put("a", 1, 1000);
		assertNull(cache.getFresh("a", 999));
		assertEquals(Integer.valueOf(1), cache.getLastKnown("a"));
	}

	@Test public void testLeastRecentlyUsedIsDropped() {
		final LastKnownValueCache<String, Integer> cache = new LastKnownValueCache<String, Integer>(2, FRESH);
		cache.put("a", 1, 0);
		cache.put("b", 2, 0);
		cache.getLastKnown("a"); // "b" is the least recently used now
		cache.put("c", 3, 0);
		assertEquals(2, cache.size());
		assertEquals(Integer.valueOf(1), cache.getLastKnown("a"));
		assertNull(cache.getLastKnown("b"));
		assertEquals(Integer.valueOf(3), cache.getLastKnown("c"));
	}

	@Test(expected = NullPointerException.class) public void testNullValue() {
		new LastKnownValueCache<String, Integer>(1, FRESH).put("a", null, 0);
	}

	@Test(expected = IllegalArgumentException.class) public void testInvalidSize() {
		new LastKnownValueCache<String, Integer>(0, FRESH);
	}
}
