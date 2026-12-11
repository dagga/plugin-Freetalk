/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;

import org.junit.Test;

public final class NewlyWantedIdentitiesTest {

	private static final long PERIOD = 30;

	private static HashMap<String, HashSet<String>> map(final String ownIdentityID, final String... identityIDs) {
		final HashMap<String, HashSet<String>> result = new HashMap<String, HashSet<String>>();
		result.put(ownIdentityID, new HashSet<String>(Arrays.asList(identityIDs)));
		return result;
	}

	@Test public void testFirstBatchAPeriodAfterTheStart() {
		final NewlyWantedIdentities pending = new NewlyWantedIdentities(PERIOD, 1000);
		pending.add(map("own", "a"));
		assertNull(pending.takeIfDue(1000));
		assertNull(pending.takeIfDue(1000 + PERIOD - 1));
		assertEquals(map("own", "a"), pending.takeIfDue(1000 + PERIOD));
		assertEquals(0, pending.size());
	}

	/** The identities of several polls, and of several own identities, are taken in one batch. */
	@Test public void testUnionOfSeveralPolls() {
		final NewlyWantedIdentities pending = new NewlyWantedIdentities(PERIOD, 0);
		pending.add(map("own1", "a", "b"));
		pending.add(map("own1", "b", "c"));
		pending.add(map("own2", "a"));
		pending.add(map("own3")); // Empty: not added
		assertEquals(4, pending.size());

		final HashMap<String, HashSet<String>> expected = map("own1", "a", "b", "c");
		expected.putAll(map("own2", "a"));
		assertEquals(expected, pending.takeIfDue(PERIOD));
		assertEquals(0, pending.size());
		assertNull(pending.takeIfDue(3 * PERIOD));
	}

	@Test public void testAtMostOneBatchPerPeriod() {
		final NewlyWantedIdentities pending = new NewlyWantedIdentities(PERIOD, 0);
		pending.add(map("own", "a"));
		assertEquals(map("own", "a"), pending.takeIfDue(100));

		pending.add(map("own", "b"));
		assertNull(pending.takeIfDue(100 + PERIOD - 1));
		pending.add(map("own", "c"));
		assertEquals(map("own", "b", "c"), pending.takeIfDue(100 + PERIOD));
	}

	/** Without pending identities nothing is taken, and no new period starts: Identities added later are taken at once. */
	@Test public void testNoBatchWithoutPendingIdentities() {
		final NewlyWantedIdentities pending = new NewlyWantedIdentities(PERIOD, 0);
		assertNull(pending.takeIfDue(PERIOD));
		assertNull(pending.takeIfDue(10 * PERIOD));
		pending.add(map("own", "a"));
		assertEquals(map("own", "a"), pending.takeIfDue(10 * PERIOD + 1));
	}

	/** The batch is a copy: Adding to the pending identities afterwards does not modify it. */
	@Test public void testBatchIsNotModifiedLater() {
		final NewlyWantedIdentities pending = new NewlyWantedIdentities(PERIOD, 0);
		pending.add(map("own", "a"));
		final HashMap<String, HashSet<String>> batch = pending.takeIfDue(PERIOD);
		pending.add(map("own", "b"));
		assertEquals(map("own", "a"), batch);
	}
}
