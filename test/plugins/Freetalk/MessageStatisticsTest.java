/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Date;

import org.junit.Test;

public final class MessageStatisticsTest {

	/** @return The statistics of an author of messages with the given dates, null if there are none. */
	public static MessageStatistics.Author author(long... dates) {
		final MessageStatistics statistics = new MessageStatistics();
		for(long date : dates)
			statistics.add("author", new Date(date));
		return statistics.getAuthors().get("author");
	}

	@Test public void testAuthors() {
		assertNull(author());
		final MessageStatistics.Author author = author(5, 9, 7);
		assertEquals(3, author.getMessageCount());
		assertEquals(new Date(9), author.getLatestMessage());
	}
}
