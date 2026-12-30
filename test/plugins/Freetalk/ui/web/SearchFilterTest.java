/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Date;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

import plugins.Freetalk.MessageSearch.Sort;
import plugins.Freetalk.SearchText.Problem;
import freenet.clients.http.HTTPRequestImpl;
import freenet.support.HTMLNode;

/** Tests what is in the URI of the {@link SearchPage}. */
public final class SearchFilterTest {

	static SearchFilter parse(String parameters) throws Exception {
		return SearchFilter.parse(new HTTPRequestImpl(new URI("/Freetalk/Search" + parameters), "GET"));
	}

	/** @return The HTML without the spaces which indent it. The attributes are sorted: Their order in {@link HTMLNode} is not defined. */
	static String toHTML(HTMLNode node) {
		final Matcher tags = Pattern.compile("(<[a-z0-9]+)((?: [a-zA-Z-]+=\"[^\"]*\")+)").matcher(node.generate().replaceAll("\\s*\n\\s*", ""));
		final StringBuffer result = new StringBuffer();
		while(tags.find()) {
			final TreeSet<String> attributes = new TreeSet<String>();
			final Matcher attribute = Pattern.compile(" [a-zA-Z-]+=\"[^\"]*\"").matcher(tags.group(2));
			while(attribute.find())
				attributes.add(attribute.group());
			tags.appendReplacement(result, Matcher.quoteReplacement(tags.group(1) + String.join("", attributes)));
		}
		return tags.appendTail(result).toString();
	}

	private static String repeat(char c, int count) {
		return String.join("", Collections.nCopies(count, String.valueOf(c)));
	}

	@Test public void testURI() throws Exception {
		assertEquals("/Freetalk/Search", parse("").getURI());
		final String uri = "?Text=%22a%26b%22+%C3%A9&Subject=100%25&Author=%3Cb%3E&Board=eng.test&From=2026-01-02&To=2026-01-03&Sort=Author&Order=Descending"
			+ "&Until=1234&Page=3";
		assertEquals("/Freetalk/Search" + uri, parse(uri).getURI());
		assertEquals("\"a&b\" \u00E9", parse(uri).get(SearchFilter.TEXT));
	}

	@Test public void testWrongValuesGiveTheDefault() throws Exception {
		assertEquals("/Freetalk/Search", parse("?Text=+&Sort=x&Order=&Until=-5&Page=-1&Other=1").getURI());
		assertEquals("/Freetalk/Search", parse("?Until=99999999999999999999").getURI());
		assertEquals(Integer.MAX_VALUE, parse("?Page=99999999999999999999").getPage());
	}

	@Test public void testOrder() throws Exception {
		assertEquals(Sort.Date, parse("").getSort());
		assertTrue("The newest first", parse("").isDescending());
		assertFalse(parse("?Order=Ascending").isDescending());
		assertFalse("From A to Z", parse("?Sort=Subject").isDescending());
		assertTrue(parse("?Sort=Subject&Order=Descending").isDescending());

		final SearchFilter filter = parse("?Text=a&Sort=Subject&Order=Descending&Until=5&Page=2");
		assertEquals("Another list", "/Freetalk/Search?Text=a&Sort=Author", filter.withSort(Sort.Author).getURI());
		assertEquals("/Freetalk/Search?Text=a", filter.withSort(Sort.Date).getURI());
		assertEquals("/Freetalk/Search?Text=a&Order=Ascending", filter.withOrder(Sort.Date, false).getURI());
		assertEquals("/Freetalk/Search?Text=a&Sort=Subject", filter.withOrder(Sort.Subject, false).getURI());
	}

	@Test public void testPages() throws Exception {
		final SearchFilter filter = parse("?Text=a&Page=2").withArrivedUntil(new Date(5));
		assertEquals("/Freetalk/Search?Text=a&Page=2&Until=5", filter.getURI());
		assertEquals("The first one, too, contains the same messages", "/Freetalk/Search?Text=a&Until=5", filter.withPage(1).getURI());
		assertEquals(new Date(5), parse("?Until=5").getArrivedUntil());
		assertNull(parse("").getArrivedUntil());
	}

	@Test public void testHasCriterion() throws Exception {
		assertFalse(parse("").hasCriterion());
		assertFalse(parse("?Text=+&Subject=&Sort=Subject&Order=Descending&Page=2&Until=5").hasCriterion());
		for(String name : new String[] { "Text", "Subject", "Author", "Board", "From", "To" })
			assertTrue(name, parse("?" + name + "=x").hasCriterion());
	}

	@Test public void testAuthorID() throws Exception {
		assertEquals("/Freetalk/Search?AuthorID=a%22%7E-", SearchFilter.ofAuthor("a\"~-").getURI());
		assertTrue(SearchFilter.ofAuthor("a").hasCriterion());
		assertTrue(parse("?AuthorID=a&Sort=Subject&Until=5&Page=2").hasOnlyAuthorID());
		assertFalse(parse("?AuthorID=a&Text=b").hasOnlyAuthorID());
		assertFalse(parse("?Text=b").hasOnlyAuthorID());
		assertEquals("The name says nothing more", "/Freetalk/Search?AuthorID=a", parse("?AuthorID=a&Author=b").getURI());
		assertEquals("/Freetalk/Search?Text=b", parse("?AuthorID=a&Text=b&Until=5&Page=2").withoutAuthorID().getURI());
	}

	@Test public void testDays() throws Exception {
		assertEquals(LocalDate.of(2024, 2, 29), parse("?From=2024-02-29").getDay(SearchFilter.FROM));
		assertNull(parse("").getDay(SearchFilter.FROM));
		for(String day : new String[] { "2026-02-29", "2026-13-01", "26-01-01", "%2B999999999-12-31", "yesterday", "2026-01-01x" }) {
			try {
				parse("?To=" + day).getDay(SearchFilter.TO);
				fail(day);
			} catch(DateTimeParseException e) { }
		}
		assertEquals("The user can correct it", "yesterday", parse("?To=yesterday").get(SearchFilter.TO));
	}

	@Test public void testLongValuesAreCut() throws Exception {
		final SearchFilter filter = parse("?Text=" + repeat('a', 5000) + "&Subject=" + repeat('a', 5000) + "&Author=" + repeat('a', 5000)
			+ "&Board=" + repeat('a', 5000) + "&From=" + repeat('1', 5000));
		assertTrue(filter.getURI().length() < 1200);
		assertTrue("The user is told", filter.getSearchText().getProblems().contains(Problem.TooLong));
	}

	@Test public void testHiddenInputs() throws Exception {
		final HTMLNode form = new HTMLNode("form");
		parse("?Text=%22%3Cb%3E&Board=eng.test&Page=2").addHiddenInputs(form, SearchFilter.BOARD);
		assertEquals(2, form.getChildren().size());
		final String html = toHTML(form);
		assertTrue(html, html.contains("name=\"Text\" type=\"hidden\" value=\"&quot;&lt;b&gt;\"") && html.contains("name=\"Page\" type=\"hidden\" value=\"2\""));
	}
}
