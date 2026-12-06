/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.util.Arrays;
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
}
