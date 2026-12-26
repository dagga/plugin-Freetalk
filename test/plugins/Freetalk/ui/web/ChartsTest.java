/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.YearMonth;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

import freenet.support.HTMLNode;

public final class ChartsTest {

	private static String months(Map<YearMonth, Integer> counts) {
		final HTMLNode parent = new HTMLNode("div");
		Charts.addMonths(parent, NewReplyPageTest.english(), "title", counts, YearMonth.of(2026, 2), 4);
		return parent.generate();
	}

	/** No script, style or external resource, see the Content-Security-Policy of FProxy. */
	private static void assertRulesOfFProxy(String html) {
		final Matcher svg = Pattern.compile("(?s)<svg.*?</svg>").matcher(html);
		assertTrue(svg.find());
		do {
			assertTrue(svg.group(), svg.group().matches("<svg( (class|viewBox|preserveAspectRatio|aria-hidden|focusable)=\"[a-z0-9 ]+\")+>"
				+ "<path d=\"[MhvHVz0-9 -]+\"></path></svg>"));
		} while(svg.find());
	}

	@Test public void testLength() {
		assertEquals(0, Charts.getLength(0, 10));
		assertEquals(1000, Charts.getLength(10, 10));
		assertEquals(500, Charts.getLength(5, 10));
		assertEquals("Can be seen", 10, Charts.getLength(1, 1000000));
		assertEquals("No overflow", 1000, Charts.getLength(Integer.MAX_VALUE, Integer.MAX_VALUE));
	}

	/** Also the months without messages, across the end of the year. */
	@Test public void testMonths() {
		final Map<YearMonth, Integer> counts = new HashMap<YearMonth, Integer>();
		counts.put(YearMonth.of(2025, 11), 4);
		counts.put(YearMonth.of(2026, 1), 8);
		counts.put(YearMonth.of(2020, 1), 1000);
		final String html = months(counts);
		assertRulesOfFProxy(html);
		for(String text : new String[] { "2025-11: 4", "2025-12: 0", "2026-01: 8", "2026-02: 0", "M0 1000v-500h1V1000z", "M0 1000v-1000h1V1000z" })
			assertTrue(text + " is missing in " + html, html.contains(text));
		assertFalse("Too old", html.contains("2025-10") || html.contains("2020"));
	}

	@Test public void testNoMessages() {
		final String html = months(Collections.<YearMonth, Integer>emptyMap());
		assertTrue(html, html.contains("There are no messages in this time."));
		assertFalse(html, html.contains("<svg"));
	}

	@Test public void testBars() {
		final HTMLNode parent = new HTMLNode("div");
		Charts.addBars(parent, "title", "name", "count", Arrays.asList(new Charts.Bar("<b>", "/uri", 10), new Charts.Bar("none", null, 0)));
		final String html = parent.generate();
		assertRulesOfFProxy(html);
		assertTrue(html, html.contains("<a href=\"/uri\">&lt;b&gt;</a>") && html.contains("M0 0h1000v1H0z") && html.contains("M0 0h0v1H0z"));
	}

	@Test public void testTop() {
		final Map<String, Integer> counts = new HashMap<String, Integer>();
		counts.put("b", 5);
		counts.put("a", 5);
		counts.put("c", 9);
		counts.put("d", 1);
		assertEquals("[c=9, a=5, b=5]", StatisticsPage.getTop(counts, 3).toString());
		assertEquals(4, StatisticsPage.getTop(counts, 10).size());
	}
}
