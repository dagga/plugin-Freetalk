/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.WoT.WoTOwnIdentities;
import plugins.Freetalk.ui.web.LogInPage.OwnIdentityLists;
import plugins.Freetalk.ui.web.LogInPage.State;
import freenet.support.SimpleFieldSet;

/**
 * Tests what the log-in page offers, see {@link LogInPage#getState(boolean, boolean, WoTOwnIdentities)} and
 * {@link LogInPage.OwnIdentityLists}: It must never offer to create an identity before WoT told which own identities the user has.
 */
public final class LogInPageTest {

	private static WoTOwnIdentities ownIdentities(String[]... identities) {
		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Message", "OwnIdentities");
		for(int i = 0; i < identities.length; ++i) {
			reply.putOverwrite("Identity" + i, identities[i][0]);
			if(identities[i][1] != null)
				reply.putOverwrite("Nickname" + i, identities[i][1]);
			if(identities[i].length > 2)
				reply.putOverwrite("Contexts" + i + ".Context0", identities[i][2]);
		}
		return WoTOwnIdentities.parse(reply);
	}

	private static Set<String> set(String... ids) {
		return new HashSet<String>(Arrays.asList(ids));
	}

	private static String ids(List<WoTOwnIdentities.Entry> entries) {
		final StringBuilder result = new StringBuilder();
		for(WoTOwnIdentities.Entry entry : entries)
			result.append(entry.id);
		return result.toString();
	}

	/** Before WoT answered, the page waits for it, whatever is in the database of Freetalk. */
	@Test public void testState() {
		final WoTOwnIdentities none = ownIdentities();
		assertEquals(State.WOT_NOT_LOADED, LogInPage.getState(false, false, null));
		assertEquals(State.WOT_NOT_LOADED, LogInPage.getState(false, false, none)); // Unloaded after it answered
		assertEquals(State.WAITING_FOR_WOT, LogInPage.getState(false, true, null)); // Starting, or loaded and not connected yet
		assertEquals(State.WAITING_FOR_WOT, LogInPage.getState(false, true, none));
		assertEquals(State.WAITING_FOR_WOT, LogInPage.getState(true, true, null)); // Connected, the first poll is not answered
		assertEquals(State.WAITING_FOR_WOT, LogInPage.getState(true, false, null));
		assertEquals(State.WOT_ANSWERED, LogInPage.getState(true, true, none)); // Answered: no own identity at all
		assertEquals(State.WOT_ANSWERED, LogInPage.getState(true, false, none));
	}

	@Test public void testNoOwnIdentityAtAll() {
		final OwnIdentityLists lists = new OwnIdentityLists(ownIdentities(), Collections.<String>emptySet(),
			Collections.<String>emptySet());
		assertTrue(lists.isEmpty()); // The page shows the wizard first only then
		assertFalse(lists.isChanging());
	}

	/** The identities which Freetalk imported are offered for log-in, the others are sorted by what the page offers for them. */
	@Test public void testOwnIdentityLists() {
		final WoTOwnIdentities wot = ownIdentities(
			new String[] { "a", "Alice", Freetalk.WOT_CONTEXT }, // Imported
			new String[] { "b", "Bob", "Sone" }, // Not used with Freetalk
			new String[] { "c", "Carol", Freetalk.WOT_CONTEXT }, // Imported at the next poll
			new String[] { "r", null }, // Being restored by WoT
			new String[] { "s", null }, // Being restored, but stored in Freetalk already: log-in
			new String[] { "e", "Eve" }); // The user asked to use it with Freetalk

		final OwnIdentityLists lists = new OwnIdentityLists(wot, set("a", "s", "x"), set("e"));
		assertEquals("b", ids(lists.notUsed));
		assertEquals("ce", ids(lists.importing));
		assertEquals("r", ids(lists.restoring));
		assertFalse(lists.isEmpty());
		assertTrue(lists.isChanging());
	}

	/** An own identity which is not used with Freetalk does not change by itself: the page does not reload itself. */
	@Test public void testNotUsedIsNotChanging() {
		final OwnIdentityLists lists = new OwnIdentityLists(ownIdentities(new String[] { "b", "Bob" }), set(), set());
		assertEquals("b", ids(lists.notUsed));
		assertFalse(lists.isEmpty());
		assertFalse(lists.isChanging());
	}

	/** All own identities of WoT are imported: only the log-in. */
	@Test public void testAllImported() {
		final OwnIdentityLists lists = new OwnIdentityLists(ownIdentities(new String[] { "a", "Alice", Freetalk.WOT_CONTEXT }),
			set("a"), set());
		assertTrue(lists.isEmpty());
	}
}
