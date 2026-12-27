/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import org.junit.Test;

/** Tests {@link ConsecutiveEditions}. */
public final class ConsecutiveEditionsTest {

	@Test public void testEachFetchedEditionIsFollowedByTheNext() {
		final ConsecutiveEditions editions = new ConsecutiveEditions(5, 3);
		assertEquals(5, editions.getNext());
		assertFalse(editions.hasFetched(5));

		assertTrue(editions.onFetched());
		assertEquals(6, editions.getNext());
		assertTrue(editions.hasFetched(5));
		assertFalse(editions.hasFetched(6));
		assertFalse(editions.hasFetched(4)); // Before the start: never fetched by the check
	}

	@Test public void testLimit() {
		final ConsecutiveEditions editions = new ConsecutiveEditions(0, 3);
		assertTrue(editions.onFetched());
		assertTrue(editions.onFetched());
		assertFalse(editions.onFetched());
		assertTrue(editions.hasFetched(2));
		assertFalse(editions.hasFetched(3));
	}

}
