/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import org.junit.Test;

import plugins.Freetalk.Freetalk;
import freenet.support.SimpleFieldSet;

/** Tests {@link WoTOwnIdentities#parse(SimpleFieldSet)}, which the log-in page uses. */
public final class WoTOwnIdentitiesTest {

	/** A reply to GetOwnIdentities, like WoT sends it. */
	static SimpleFieldSet reply(String[][] identities) {
		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Message", "OwnIdentities");
		for(int i = 0; i < identities.length; ++i) {
			reply.putOverwrite("Identity" + i, identities[i][0]);
			if(identities[i][1] != null)
				reply.putOverwrite("Nickname" + i, identities[i][1]);
			reply.putOverwrite("RequestURI" + i, "USK@" + identities[i][0] + "/WebOfTrust/1");
			for(int c = 2; c < identities[i].length; ++c)
				reply.putOverwrite("Contexts" + i + ".Context" + (c - 2), identities[i][c]);
		}
		reply.put("Amount", identities.length);
		return reply;
	}

	@Test public void testParse() {
		final WoTOwnIdentities parsed = WoTOwnIdentities.parse(reply(new String[][] {
			{ "a", "Alice", "Introduction", Freetalk.WOT_CONTEXT },
			{ "b", "Bob", "Sone" },
			{ "r", null }, // Being restored: WoT does not know its nickname yet
			{ "e", "" }
		}));
		assertEquals(4, parsed.getEntries().size());

		final WoTOwnIdentities.Entry a = parsed.get("a");
		assertEquals("Alice", a.nickname);
		assertEquals("USK@a/WebOfTrust/1", a.requestURI);
		assertTrue(a.hasFreetalkContext);

		assertFalse(parsed.get("b").hasFreetalkContext);
		assertEquals("Bob", parsed.get("b").nickname);
		assertNull(parsed.get("r").nickname);
		assertFalse(parsed.get("r").hasFreetalkContext);
		assertNull(parsed.get("e").nickname); // An empty nickname is no nickname
		assertNull(parsed.get("unknown"));
		assertEquals("a", parsed.getEntries().get(0).id); // In the order of WoT
		assertEquals("r", parsed.getEntries().get(2).id);
	}

	@Test public void testNoOwnIdentity() {
		final WoTOwnIdentities parsed = WoTOwnIdentities.parse(reply(new String[0][]));
		assertTrue(parsed.getEntries().isEmpty());
	}

	@Test(expected = UnsupportedOperationException.class) public void testImmutable() {
		WoTOwnIdentities.parse(reply(new String[][] { { "a", "Alice" } })).getEntries().clear();
	}
}
