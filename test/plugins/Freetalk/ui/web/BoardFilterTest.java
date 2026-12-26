/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import freenet.l10n.ISO639_3;
import plugins.Freetalk.ui.web.BoardFilter.Sort;
import plugins.Freetalk.ui.web.BoardFilter.View;
import plugins.Freetalk.util.CurrentTimeUTC;

/** Tests which boards {@link SelectBoardsPage} shows, and the names of the languages. */
public final class BoardFilterTest {

	private static final Date OLD = new Date(0);

	private static BoardListEntry board(String name, String description, Date firstSeen, boolean isSubscribed, int messages, Date latest) {
		return new BoardListEntry(name, name.substring(0, 3), description, firstSeen, isSubscribed, false, messages, 0, latest);
	}

	private static boolean matchesText(String text) {
		return new BoardFilter("", View.All, text, Sort.Name).matchesText(
			board("eng.freenet.freetalk", "Discussion about this Forum", OLD, false, 0, null));
	}

	@Test public void testText() {
		assertTrue(matchesText(""));
		assertTrue("Name", matchesText("FREETALK"));
		assertTrue("Description", matchesText("forum"));
		assertTrue("All words, in any order", matchesText(" forum  freenet "));
		assertFalse(matchesText("forum sone"));
		assertFalse("No description", new BoardFilter("", View.All, "null", Sort.Name).matchesText(board("eng.test", null, OLD, false, 0, null)));
	}

	private static boolean matchesView(View view, Date firstSeen, boolean isSubscribed, int messages) {
		return new BoardFilter("", view, "", Sort.Name).matchesView(board("eng.test", null, firstSeen, isSubscribed, messages, null));
	}

	@Test public void testView() {
		assertTrue(matchesView(View.WithMessages, OLD, false, 1));
		assertFalse(matchesView(View.WithMessages, OLD, false, 0));
		assertFalse("Also a subscribed one", matchesView(View.WithMessages, OLD, true, 0));
		assertTrue(matchesView(View.All, OLD, false, 0));

		assertTrue(matchesView(View.Subscribed, OLD, true, 0));
		assertFalse(matchesView(View.Subscribed, OLD, false, 1));

		final long now = CurrentTimeUTC.getInMillis();
		assertTrue(matchesView(View.New, new Date(now), false, 0));
		assertFalse(matchesView(View.New, new Date(now - TimeUnit.DAYS.toMillis(BoardFilter.NEW_DAYS + 1)), false, 1));

		assertEquals(View.New, View.parse("New"));
		assertEquals("Boards without messages are hidden by default", View.WithMessages, View.parse(""));
		assertEquals(View.WithMessages, View.parse("<script>"));
	}

	private static String sort(Sort sort) {
		final List<BoardListEntry> boards = Arrays.asList(
			board("mul.test", null, OLD, true, 5, new Date(3000)),
			board("eng.b", null, OLD, false, 5, null),
			board("eng.a", null, OLD, false, 0, new Date(1000)),
			board("deu.c", null, OLD, false, 70, new Date(2000)));
		Collections.sort(boards, new BoardFilter("", View.All, "", sort).getComparator());
		final StringBuilder names = new StringBuilder();
		for(BoardListEntry board : boards)
			names.append(board.mName).append(' ');
		return names.toString().trim();
	}

	@Test public void testSort() {
		assertEquals("deu.c eng.a eng.b mul.test", sort(Sort.Name));
		assertEquals("The same number is sorted by name", "deu.c eng.b mul.test eng.a", sort(Sort.Messages));
		assertEquals("Without messages last", "mul.test deu.c eng.a eng.b", sort(Sort.Latest));
		assertEquals(Sort.Messages, Sort.parse("Messages"));
		assertEquals(Sort.Name, Sort.parse("x"));
	}

	@Test public void testURI() {
		final BoardFilter initial = new BoardFilter("", View.WithMessages, "", Sort.Name);
		assertEquals("/Freetalk/SelectBoards", initial.getURI());
		assertFalse(initial.isActive());
		assertEquals("/Freetalk/SelectBoards?Sort=Messages", initial.withSort(Sort.Messages).getURI());

		final BoardFilter filter = new BoardFilter("eng", View.Subscribed, "a&b \u00e9", Sort.Latest);
		assertTrue(filter.isActive());
		assertEquals("/Freetalk/SelectBoards?BoardLanguage=eng&View=Subscribed&Search=a%26b+%C3%A9&Sort=Latest", filter.getURI());
		assertEquals("The others are kept", "/Freetalk/SelectBoards?BoardLanguage=deu&View=Subscribed&Search=a%26b+%C3%A9&Sort=Latest",
			filter.withLanguage("deu").getURI());
		assertEquals("/Freetalk/SelectBoards?BoardLanguage=eng&View=All&Search=a%26b+%C3%A9&Sort=Latest", filter.withView(View.All).getURI());
	}

	@Test public void testLanguageNames() {
		final ISO639_3 iso = new ISO639_3();
		final LanguageNames english = new LanguageNames(Locale.ENGLISH, "Multiple languages");
		final LanguageNames french = new LanguageNames(Locale.FRENCH, "Plusieurs langues");
		assertEquals("German", english.get(iso.getLanguages().get("deu")));
		assertEquals("Allemand", french.get(iso.getLanguages().get("deu")));
		assertEquals("Plusieurs langues", french.get(iso.getMultilingualCode()));
		assertEquals("Chinois", french.get(iso.getLanguages().get("cmn")));
		assertEquals("Unknown to Java", "Klingon", french.get(iso.getLanguages().get("tlh")).substring(0, 7));
	}

	@Test public void testDate() {
		assertTrue(WebPageImpl.formatDate(OLD), WebPageImpl.formatDate(OLD).matches("19[67][0-9]-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}"));
		assertTrue(WebPageImpl.addDate(new freenet.support.HTMLNode("td"), OLD).generate().contains("datetime=\"1970-01-01T00:00Z\""));
	}

	@Test public void testUnreadMarkerHasText() {
		final String html = WebPageImpl.addUnreadMarker(new freenet.support.HTMLNode("td"), NewReplyPageTest.english()).generate();
		assertTrue(html, html.contains("aria-label=\"Unread\""));
		assertTrue(html, html.contains("role=\"img\""));
	}

}
