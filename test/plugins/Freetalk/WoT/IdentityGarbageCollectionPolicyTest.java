/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;
import static plugins.Freetalk.WoT.IdentityGarbageCollectionPolicy.MIN_MISSING_TIME;
import static plugins.Freetalk.WoT.IdentityGarbageCollectionPolicy.MIN_OBSERVATION_TIME;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public final class IdentityGarbageCollectionPolicyTest {

	private static Set<String> set(String... ids) {
		return new HashSet<String>(Arrays.asList(ids));
	}

	@Test public void testValues() {
		// See the JavaDoc of the constants: a rebuild of WoT took 2 hours on a fast node
		assertTrue(MIN_MISSING_TIME >= 24 * 60 * 60 * 1000L);
		assertTrue(IdentityGarbageCollectionPolicy.MIN_MISSING_CHECKS >= 2);
		assertTrue(MIN_OBSERVATION_TIME >= 60 * 60 * 1000L);
	}

	@Test public void testWhyNotUsable() {
		assertNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), set("own", "own2"), 2, set("a")));
		assertNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), set("own"), 0, set()));
		assertNull(IdentityGarbageCollectionPolicy.whyNotUsable(set(), set(), 0, set()));

		assertNotNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), null, 2, set("a")));
		assertNotNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), set("own"), 2, null));
		// WoT lists no own identity: empty or being restored
		assertNotNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), set(), 2, set()));
		// WoT does not list one of the own identities of Freetalk
		assertNotNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own", "own2"), set("own"), 2, set("a")));
		// WoT lists no identity while Freetalk has some: empty or being restored
		assertNotNull(IdentityGarbageCollectionPolicy.whyNotUsable(set("own"), set("own"), 2, Collections.<String>emptySet()));
	}

	@Test public void testMayDelete() {
		final IdentityGarbageCollectionPolicy policy = new IdentityGarbageCollectionPolicy();
		final long t0 = 1000L * 1000 * 1000 * 1000;
		final long since = t0 - MIN_MISSING_TIME;
		assertFalse(policy.mayDelete("a", since, t0)); // Never checked

		policy.onCheck(set("a", "b"), t0);
		policy.onCheck(set("a", "b"), t0 + 1);
		assertFalse(policy.mayDelete("a", since, t0 + 1)); // 2 checks
		policy.onCheck(set("a", "b"), t0 + MIN_OBSERVATION_TIME - 1);
		assertFalse(policy.mayDelete("a", since, t0 + MIN_OBSERVATION_TIME - 1)); // Observed for less than the minimal time
		policy.onCheck(set("a", "b"), t0 + MIN_OBSERVATION_TIME);
		assertTrue(policy.mayDelete("a", since, t0 + MIN_OBSERVATION_TIME));
		assertFalse(policy.mayDelete("a", since + MIN_OBSERVATION_TIME + 1, t0 + MIN_OBSERVATION_TIME)); // Stored: missing for less
		assertFalse(policy.mayDelete("a", 0, t0 + MIN_OBSERVATION_TIME)); // Stored: not missing
		assertEquals(2, policy.getMissingCount());

		// Listed again: a new series starts
		policy.onCheck(set("b"), t0 + MIN_OBSERVATION_TIME + 1);
		assertFalse(policy.mayDelete("a", since, t0 + MIN_OBSERVATION_TIME + 1));
		assertTrue(policy.mayDelete("b", since, t0 + MIN_OBSERVATION_TIME + 1));
		policy.onCheck(set("a", "b"), t0 + MIN_OBSERVATION_TIME + 2);
		assertFalse(policy.mayDelete("a", since, t0 + MIN_OBSERVATION_TIME + 2));

		// Connected to WoT again: what was observed before does not count
		policy.reset();
		assertEquals(0, policy.getMissingCount());
		assertFalse(policy.mayDelete("b", since, t0 + MIN_OBSERVATION_TIME + 3));
	}
}
