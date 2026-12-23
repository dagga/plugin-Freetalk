/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;

import org.junit.Test;

import freenet.node.FSParseException;
import freenet.support.SimpleFieldSet;

public final class WoTScoreSnapshotTest {

	/** Builds a reply of WoT to GetIdentitiesByScore with WantTrustValues=true: per identity, ID, score, trust ("null" if none). */
	private static SimpleFieldSet reply(String... idScoreTrust) {
		final SimpleFieldSet sfs = new SimpleFieldSet(true);
		sfs.putOverwrite("Message", "Identities");
		final int amount = idScoreTrust.length / 3;
		for(int i = 0; i < amount; i++) {
			sfs.putOverwrite("Identity" + i, idScoreTrust[3 * i]);
			sfs.putOverwrite("Score" + i, idScoreTrust[3 * i + 1]);
			sfs.putOverwrite("Trust" + i, idScoreTrust[3 * i + 2]);
		}
		sfs.put("Amount", amount);
		return sfs;
	}

	@Test public void testPositiveAndNegativeReplies() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "100", "75", "b", "0", "null"));
		snapshot.addReply("own1", reply("c", "-5", "-100"));
		snapshot.addReply("own2", reply("c", "20", "null"));

		assertEquals(100, snapshot.get("own1", "a").score);
		assertEquals(Byte.valueOf((byte)75), snapshot.get("own1", "a").trust);
		assertEquals(0, snapshot.get("own1", "b").score);
		assertNull(snapshot.get("own1", "b").trust);
		assertEquals(-5, snapshot.get("own1", "c").score);
		assertEquals(Byte.valueOf((byte)-100), snapshot.get("own1", "c").trust);
		assertEquals(20, snapshot.get("own2", "c").score);
		assertEquals(4, snapshot.size());
		assertEquals(3, snapshot.getIdentityCount());
		assertEquals(2, snapshot.getOwnIdentityCount());

		assertNull(snapshot.get("own2", "a")); // Not listed for own2
		assertNull(snapshot.get("own3", "a")); // Not polled

		// c has a negative score for own1, but own2 wants its messages
		assertEquals(new HashSet<String>(Arrays.asList("a", "b", "c")), snapshot.getWantedIdentityIDs());
	}

	@Test public void testNegativeOnlyIsNotWanted() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "-1", "null"));
		snapshot.addReply("own2", reply());
		assertTrue(snapshot.getWantedIdentityIDs().isEmpty());
		assertEquals(1, snapshot.size());
	}

	@Test public void testLookupAbsentIdentity() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "100", "75"));
		snapshot.addReply("own1", reply());

		// Not listed for a polled own identity: not in its trust tree, not trusted
		final WoTScoreSnapshot.Values values = snapshot.lookup("own1", "unknown");
		assertSame(WoTScoreSnapshot.Values.NOT_LISTED, values);
		assertFalse(values.hasScore());
		assertFalse(values.isScorePending());
		assertNull(values.trust);

		// Own identity not polled: the snapshot cannot tell
		assertNull(snapshot.lookup("own2", "a"));
	}

	@Test public void testLookupScoreWithoutTrust() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "-20", "null"));

		final WoTScoreSnapshot.Values values = snapshot.lookup("own1", "a");
		assertTrue(values.hasScore());
		assertFalse(values.isScorePending());
		assertEquals(-20, values.score);
		assertNull(values.trust);
	}

	@Test public void testWithTrustIsCopyOnWrite() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "100", "75", "b", "10", "null"));
		snapshot.addReply("own2", reply("a", "5", "null"));

		final WoTScoreSnapshot changed = snapshot.withTrust("own1", "a", (byte)-50);
		assertNotSame(snapshot, changed);

		// The published snapshot is unchanged
		assertEquals(Byte.valueOf((byte)75), snapshot.lookup("own1", "a").trust);
		assertFalse(snapshot.lookup("own1", "a").isScorePending());
		assertEquals(3, snapshot.size());

		// The copy has the new trust, and the other pairs as they were
		assertEquals(Byte.valueOf((byte)-50), changed.lookup("own1", "a").trust);
		assertEquals(10, changed.lookup("own1", "b").score);
		assertFalse(changed.lookup("own1", "b").isScorePending());
		assertEquals(5, changed.lookup("own2", "a").score);
		assertNull(changed.lookup("own2", "a").trust);
		assertFalse(changed.lookup("own2", "a").isScorePending());
		assertEquals(3, changed.size());

		// A copy cannot be built further: it shares its values with the snapshot
		try {
			changed.addReply("own1", reply("c", "1", "null"));
			fail("A copy must not be built further");
		} catch(IllegalStateException e) {
		}

		// Own identity not polled: nothing to change
		assertSame(snapshot, snapshot.withTrust("own3", "a", (byte)1));
	}

	@Test public void testWithTrustMakesScorePending() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "100", "75"));

		// Listed pair: the trust is known, the new score is not
		WoTScoreSnapshot changed = snapshot.withTrust("own1", "a", (byte)0);
		assertTrue(changed.lookup("own1", "a").isScorePending());
		assertEquals(Byte.valueOf((byte)0), changed.lookup("own1", "a").trust);
		// Still wanted until the next poll tells the new score
		assertEquals(new HashSet<String>(Arrays.asList("a")), changed.getWantedIdentityIDs());

		// Pair which was not listed: it must not look out of the trust tree, WoT gave it a score
		changed = changed.withTrust("own1", "new", (byte)100);
		final WoTScoreSnapshot.Values values = changed.lookup("own1", "new");
		assertNotSame(WoTScoreSnapshot.Values.NOT_LISTED, values);
		assertTrue(values.isScorePending());
		assertEquals(Byte.valueOf((byte)100), values.trust);
		assertEquals(new HashSet<String>(Arrays.asList("a")), changed.getWantedIdentityIDs());
		// The previous change is kept
		assertTrue(changed.lookup("own1", "a").isScorePending());

		// The next poll replaces the snapshot whole: no pending pair anymore
		final WoTScoreSnapshot polled = new WoTScoreSnapshot();
		polled.addReply("own1", reply("a", "40", "0", "new", "100", "100"));
		assertFalse(polled.lookup("own1", "new").isScorePending());
		assertEquals(100, polled.lookup("own1", "new").score);
	}

	/** Adds the RequestURI and Nickname fields which WoT sends for each identity to a reply built by {@link #reply(String...)}. */
	private static SimpleFieldSet withIdentityFields(SimpleFieldSet reply, String... nicknames) {
		for(int i = 0; i < nicknames.length; i++) {
			reply.putOverwrite("RequestURI" + i, "USK@" + reply.get("Identity" + i) + "/WebOfTrust/1");
			if(nicknames[i] != null)
				reply.putOverwrite("Nickname" + i, nicknames[i]);
		}
		return reply;
	}

	@Test public void testImportableIdentities() throws FSParseException {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", withIdentityFields(reply("a", "100", "75", "b", "0", "null", "noNick", "5", "null", "emptyNick", "5",
			"null"), "Alice", "Bob", null, ""));
		snapshot.addReply("own1", withIdentityFields(reply("c", "-5", "-100", "d", "-1", "null"), "Carol", "Dave"));
		snapshot.addReply("own2", withIdentityFields(reply("c", "20", "null"), "Carol"));

		// The union of the + replies, without the identities which have no nickname yet: c is wanted by own2, d by nobody
		assertEquals(new HashSet<String>(Arrays.asList("a", "b", "c")), snapshot.getImportableIdentityIDs());

		assertEquals("Alice", snapshot.getIdentityData("a").nickname);
		assertEquals("USK@a/WebOfTrust/1", snapshot.getIdentityData("a").requestURI);
		assertTrue(snapshot.getIdentityData("a").hasNickname());
		assertFalse(snapshot.getIdentityData("noNick").hasNickname());
		assertFalse(snapshot.getIdentityData("emptyNick").hasNickname());
		assertEquals("Dave", snapshot.getIdentityData("d").nickname); // Known, only not imported
		assertNull(snapshot.getIdentityData("unknown"));

		// A copy made by setTrust() keeps the identity fields
		final WoTScoreSnapshot changed = snapshot.withTrust("own1", "d", (byte)100);
		assertEquals("Dave", changed.getIdentityData("d").nickname);
	}

	@Test public void testNewlyWantedIdentities() throws FSParseException {
		final WoTScoreSnapshot previous = new WoTScoreSnapshot();
		previous.addReply("own1", reply("a", "100", "null", "b", "0", "null"));
		previous.addReply("own1", reply("c", "-5", "null"));
		previous.addReply("own2", reply("a", "10", "null"));

		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		// a: still wanted. b: not wanted anymore. c: was distrusted. d: was not listed.
		snapshot.addReply("own1", reply("a", "50", "null", "c", "0", "null", "d", "1", "null"));
		snapshot.addReply("own1", reply("b", "-1", "null"));
		// own2: nothing new. own3: was not polled.
		snapshot.addReply("own2", reply("a", "10", "null"));
		snapshot.addReply("own3", reply("a", "10", "null", "e", "-10", "null"));

		final HashMap<String, HashSet<String>> newlyWanted = snapshot.getNewlyWantedIdentityIDs(previous);
		assertEquals(new HashSet<String>(Arrays.asList("own1", "own3")), newlyWanted.keySet());
		assertEquals(new HashSet<String>(Arrays.asList("c", "d")), newlyWanted.get("own1"));
		assertEquals(new HashSet<String>(Arrays.asList("a")), newlyWanted.get("own3"));

		// Without a previous snapshot, for example after a restart: all wanted ones
		final HashMap<String, HashSet<String>> all = snapshot.getNewlyWantedIdentityIDs(null);
		assertEquals(new HashSet<String>(Arrays.asList("a", "c", "d")), all.get("own1"));
		assertEquals(new HashSet<String>(Arrays.asList("a")), all.get("own2"));
		assertEquals(new HashSet<String>(Arrays.asList("a")), all.get("own3"));

		assertTrue(snapshot.getNewlyWantedIdentityIDs(snapshot).isEmpty());
	}

	/** A pending score counts with the score of the poll, like for {@link WoTScoreSnapshot#getWantedIdentityIDs()}. */
	@Test public void testNewlyWantedIdentitiesWithPendingScore() throws FSParseException {
		final WoTScoreSnapshot previous = new WoTScoreSnapshot();
		previous.addReply("own1", reply("a", "-100", "null"));
		final WoTScoreSnapshot pending = previous.withTrust("own1", "a", (byte)100).withTrust("own1", "b", (byte)100);

		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", reply("a", "100", "100", "b", "100", "100"));
		assertEquals(new HashSet<String>(Arrays.asList("a", "b")), snapshot.getNewlyWantedIdentityIDs(pending).get("own1"));
		assertTrue(pending.getNewlyWantedIdentityIDs(previous).isEmpty());
	}

	@Test public void testGetUnknownIDs() {
		final HashSet<String> ids = new HashSet<String>(Arrays.asList("a", "b", "c"));
		assertEquals(Arrays.asList("c"), WoTScoreSnapshot.getUnknownIDs(ids, new HashSet<String>(Arrays.asList("a", "b", "x"))));
		assertEquals(ids, new HashSet<String>(WoTScoreSnapshot.getUnknownIDs(ids, null))); // Nothing known: look all of them up
		assertTrue(WoTScoreSnapshot.getUnknownIDs(ids, ids).isEmpty());
	}

	@Test(expected = FSParseException.class) public void testAmountMismatch() throws FSParseException {
		final SimpleFieldSet sfs = reply("a", "1", "null");
		sfs.putOverwrite("Amount", "2");
		new WoTScoreSnapshot().addReply("own1", sfs);
	}

	@Test(expected = FSParseException.class) public void testMissingTrustField() throws FSParseException {
		final SimpleFieldSet sfs = reply("a", "1", "null");
		sfs.removeValue("Trust0");
		new WoTScoreSnapshot().addReply("own1", sfs);
	}

	@Test(expected = FSParseException.class) public void testMissingScore() throws FSParseException {
		new WoTScoreSnapshot().addReply("own1", reply("a", "null", "null"));
	}

	@Test(expected = FSParseException.class) public void testInvalidTrust() throws FSParseException {
		new WoTScoreSnapshot().addReply("own1", reply("a", "1", "1000"));
	}
	/** The index which an identity published as WoT property, in the fields which WoT sends for each identity of the reply. */
	@Test public void testMessageListIndex() throws FSParseException {
		final SimpleFieldSet sfs = reply("a", "100", "null", "b", "0", "null", "c", "5", "null", "d", "5", "null", "e", "-5", "null");
		sfs.putOverwrite("Properties0.Property0.Name", "Other");
		sfs.putOverwrite("Properties0.Property0.Value", "x");
		sfs.putOverwrite("Properties0.Property1.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
		sfs.putOverwrite("Properties0.Property1.Value", "42");
		sfs.put("Properties0.Amount", 2);
		// b published none
		sfs.putOverwrite("Properties2.Property0.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
		sfs.putOverwrite("Properties2.Property0.Value", "not a number");
		sfs.putOverwrite("Properties3.Property0.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
		sfs.putOverwrite("Properties3.Property0.Value", "-3");
		sfs.putOverwrite("Properties4.Property0.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
		sfs.putOverwrite("Properties4.Property0.Value", "7");
		sfs.putOverwrite("Identity5", "f");
		sfs.putOverwrite("Score5", "5");
		sfs.putOverwrite("Trust5", "null");
		sfs.putOverwrite("Amount", "6");
		sfs.putOverwrite("Properties5.Property0.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
		sfs.putOverwrite("Properties5.Property0.Value", Long.toString(Long.MAX_VALUE)); // Would overflow in fred

		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply("own1", sfs);
		assertEquals(42, snapshot.getIdentityData("a").messageListIndex);
		assertEquals(-1, snapshot.getIdentityData("b").messageListIndex);
		assertEquals(-1, snapshot.getIdentityData("c").messageListIndex);
		assertEquals(-1, snapshot.getIdentityData("d").messageListIndex);
		assertEquals(7, snapshot.getIdentityData("e").messageListIndex);
		assertEquals(-1, snapshot.getIdentityData("f").messageListIndex);

		final HashMap<String, Long> expected = new HashMap<String, Long>();
		expected.put("a", 42L);
		// e published one, but no own identity wants its messages: not asked for
		assertEquals(expected, snapshot.getMessageListIndices(snapshot.getWantedIdentityIDs()));
	}

}
