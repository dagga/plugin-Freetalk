/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.util;

import static org.junit.Assert.*;

import org.junit.Test;

public final class ExpiringLRUCacheTest {
	
	private static final long MILLIS = 1000 * 1000;
	
	@Test public void testValueAbsentAndMiss() {
		final ExpiringLRUCache<String, Integer> cache = new ExpiringLRUCache<String, Integer>(10, 1000);
		cache.put("a", 1, 0);
		cache.putAbsent("b");
		
		final Object a = cache.get("a", 0);
		assertFalse(ExpiringLRUCache.isMiss(a));
		assertFalse(ExpiringLRUCache.isAbsent(a));
		assertEquals(Integer.valueOf(1), cache.value(a));
		
		final Object b = cache.get("b");
		assertFalse(ExpiringLRUCache.isMiss(b));
		assertTrue(ExpiringLRUCache.isAbsent(b));
		
		assertTrue(ExpiringLRUCache.isMiss(cache.get("c")));
	}
	
	@Test public void testExpiry() {
		final ExpiringLRUCache<String, Integer> cache = new ExpiringLRUCache<String, Integer>(10, 1000);
		cache.put("a", 1, 0);
		assertFalse(ExpiringLRUCache.isMiss(cache.get("a", 999 * MILLIS)));
		assertTrue(ExpiringLRUCache.isMiss(cache.get("a", 1000 * MILLIS)));
		assertEquals(0, cache.size()); // An expired entry is dropped
	}
	
	@Test public void testLeastRecentlyUsedIsDropped() {
		final ExpiringLRUCache<String, Integer> cache = new ExpiringLRUCache<String, Integer>(2, 1000);
		cache.put("a", 1, 0);
		cache.put("b", 2, 0);
		cache.get("a", 0); // "b" is now the least recently used
		cache.put("c", 3, 0);
		
		assertEquals(2, cache.size());
		assertFalse(ExpiringLRUCache.isMiss(cache.get("a", 0)));
		assertTrue(ExpiringLRUCache.isMiss(cache.get("b", 0)));
		assertFalse(ExpiringLRUCache.isMiss(cache.get("c", 0)));
	}
	
	@Test public void testRemoveAndOverwrite() {
		final ExpiringLRUCache<String, Integer> cache = new ExpiringLRUCache<String, Integer>(10, 1000);
		cache.put("a", 1);
		cache.remove("a");
		assertTrue(ExpiringLRUCache.isMiss(cache.get("a")));
		
		cache.putAbsent("a");
		cache.put("a", 2);
		assertEquals(Integer.valueOf(2), cache.value(cache.get("a")));
	}
	
	@Test(expected = IllegalArgumentException.class) public void testValueOfMiss() {
		final ExpiringLRUCache<String, Integer> cache = new ExpiringLRUCache<String, Integer>(10, 1000);
		cache.value(cache.get("a"));
	}
}
