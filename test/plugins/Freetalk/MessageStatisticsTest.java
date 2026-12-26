/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.time.Instant;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;

import org.junit.Test;

public final class MessageStatisticsTest {

	/** @return The statistics of an author of messages with the given dates, null if there are none. */
	public static MessageStatistics.Author author(long... dates) {
		final MessageStatistics statistics = new MessageStatistics();
		for(long date : dates)
			statistics.add("author", new Date(date), Collections.singleton("eng.test"));
		return statistics.getAuthors().get("author");
	}

	@Test public void testAuthors() {
		assertNull(author());
		final MessageStatistics.Author author = author(5, 9, 7);
		assertEquals(3, author.getMessageCount());
		assertEquals(new Date(9), author.getLatestMessage());
	}

	@Test public void testBoardsAndMonths() {
		final MessageStatistics statistics = new MessageStatistics();
		statistics.add("a", Date.from(Instant.parse("2026-01-31T23:59:59Z")), Arrays.asList("eng.test", "mul.test"));
		statistics.add("b", Date.from(Instant.parse("2026-02-01T00:00:00Z")), Collections.singleton("mul.test"));
		assertEquals("In UTC, not in the time zone of the node", Integer.valueOf(1), statistics.getMonths().get(YearMonth.of(2026, 1)));
		assertEquals(Integer.valueOf(1), statistics.getMonths().get(YearMonth.of(2026, 2)));
		assertEquals("Sent to two boards", Integer.valueOf(1), statistics.getBoards().get("eng.test"));
		assertEquals(Integer.valueOf(2), statistics.getBoards().get("mul.test"));
	}
}
