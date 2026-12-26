/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.TimeUnit;

import org.junit.Test;

public final class WoTMessageInserterTest {

	/** "In 0 minutes at most" would be wrong if it takes some seconds. */
	@Test public void testMinutesAreRoundedUp() {
		assertEquals(1, WoTMessageInserter.getMinutes(-5));
		assertEquals(1, WoTMessageInserter.getMinutes(0));
		assertEquals(1, WoTMessageInserter.getMinutes(TimeUnit.SECONDS.toNanos(60)));
		assertEquals(2, WoTMessageInserter.getMinutes(TimeUnit.SECONDS.toNanos(61)));
		assertEquals(15, WoTMessageInserter.getMinutes(TimeUnit.MINUTES.toNanos(15)));
	}
}
