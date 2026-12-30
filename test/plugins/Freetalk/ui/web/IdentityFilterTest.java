/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import plugins.Freetalk.MessageStatisticsTest;
import freenet.clients.http.HTTPRequestImpl;
import freenet.support.HTMLNode;

/** Tests the list of the known identities in {@link IdentityEditor}. */
public final class IdentityFilterTest {

	private static IdentityFilter.Entry identity(String id, String nickname, long... dates) {
		return new IdentityFilter.Entry(id, nickname, MessageStatisticsTest.author(dates));
	}

	private static final List<IdentityFilter.Entry> IDENTITIES = Arrays.asList(identity("k1", "bob", 5, 9), identity("k2", "Alice", 20),
		identity("k3", "carol"), identity("k0", "alice"));

	private static String sorted(IdentityFilter.Sort sort) {
		final List<IdentityFilter.Entry> list = new ArrayList<IdentityFilter.Entry>(IDENTITIES);
		Collections.sort(list, new IdentityFilter(IdentityFilter.View.All, sort, "", 1).getComparator());
		final StringBuilder result = new StringBuilder();
		for(IdentityFilter.Entry identity : list)
			result.append(identity.mID).append(' ');
		return result.toString().trim();
	}

	@Test public void testSort() {
		assertEquals("Ignores the case, the ID decides", "k0 k2 k1 k3", sorted(IdentityFilter.Sort.Name));
		assertEquals("k1 k2 k0 k3", sorted(IdentityFilter.Sort.Messages));
		assertEquals("k2 k1 k0 k3", sorted(IdentityFilter.Sort.Latest));
	}

	@Test public void testMatches() {
		final IdentityFilter authors = new IdentityFilter(IdentityFilter.View.WithMessages, IdentityFilter.Sort.Latest, "", 1);
		assertTrue(authors.matchesView(IDENTITIES.get(0)));
		assertFalse(authors.matchesView(IDENTITIES.get(2)));
		final IdentityFilter search = new IdentityFilter(IdentityFilter.View.All, IdentityFilter.Sort.Latest, " ALI K2 ", 1);
		assertTrue(search.matchesText(IDENTITIES.get(1)));
		assertFalse("Not this key", search.matchesText(IDENTITIES.get(3)));
		assertTrue(authors.matchesText(IDENTITIES.get(2)));
	}

	private static IdentityFilter parse(String uri) throws Exception {
		return IdentityFilter.parse(new HTTPRequestImpl(new URI(uri), "GET"));
	}

	/** Wrong values give the default, and the URI contains what the page shows. */
	@Test public void testURI() throws Exception {
		assertEquals("/Freetalk/identities", parse("/Freetalk/identities").getURI());
		assertEquals("/Freetalk/identities", parse("/Freetalk/identities?View=x&Sort=&Page=-1").getURI());
		final String uri = "/Freetalk/identities?View=All&Search=%3Cb%3E+%26&Sort=Name&Page=3";
		assertEquals(uri, parse(uri).getURI());
		assertEquals("The other list has other pages", uri.replace("&Page=3", "").replace("Name", "Messages"),
			parse(uri).withSort(IdentityFilter.Sort.Messages).getURI());
	}

	@Test public void testPage() {
		final HTMLNode page = new HTMLNode("div");
		final IdentityFilter filter = new IdentityFilter(IdentityFilter.View.WithMessages, IdentityFilter.Sort.Latest, "\"><b>", 1);
		IdentityEditor.addFilter(page, NewReplyPageTest.english(), filter.withView(IdentityFilter.View.All), IDENTITIES);
		final HTMLNode body = IdentityEditor.addIdentitiesTable(page, NewReplyPageTest.english());
		IdentityEditor.addIdentityRow(body, NewReplyPageTest.english(), IDENTITIES.get(0), "<bob>", "-5");
		IdentityEditor.addIdentityRow(body, NewReplyPageTest.english(), IDENTITIES.get(2), "carol", "?");
		final String html = page.generate();
		assertFalse(html, html.contains("<b>") || html.contains("<bob>"));
		assertTrue(html, html.contains("&lt;bob&gt;") && html.matches("(?s).*data-label=\"Trust\">\\s*-5\\s*</td>.*") && html.contains("1970-01-01"));
		assertTrue("The number leads to the messages", SearchFilterTest.toHTML(page).contains(
			"<a aria-label=\"Messages of &lt;bob&gt;: 2\" href=\"/Freetalk/Search?AuthorID=k1\" title=\"Messages of &lt;bob&gt;\">2</a>"));
		assertFalse("But not if there are none", html.contains("AuthorID=k3"));
		assertTrue("No message", html.contains("&ndash;"));
		assertFalse("Text is missing", html.contains("IdentityEditor."));
	}
}
