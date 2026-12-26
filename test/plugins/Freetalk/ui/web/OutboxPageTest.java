/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class OutboxPageTest {

	@Test public void testState() {
		assertEquals("Being sent", OutboxPage.getState(NewReplyPageTest.english(), true, 5));
		assertEquals("Starts in 5 min at most", OutboxPage.getState(NewReplyPageTest.english(), false, 5));
	}
}
