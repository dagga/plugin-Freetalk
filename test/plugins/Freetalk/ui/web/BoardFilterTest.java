/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import freenet.l10n.ISO639_3;
import plugins.Freetalk.ui.web.BoardFilter.View;
import plugins.Freetalk.util.CurrentTimeUTC;

/** Tests which boards {@link SelectBoardsPage} shows, and the names of the languages. */
public final class BoardFilterTest {

	private static final Date OLD = new Date(0);

	private static boolean matches(View view, String text, Date firstSeen, boolean isSubscribed) {
		return new BoardFilter("", view, text).matchesExceptLanguage("eng.freenet.freetalk", "Discussion about this Forum", firstSeen, isSubscribed);
	}

	@Test public void testText() {
		assertTrue(matches(View.All, "", OLD, false));
		assertTrue("Name", matches(View.All, "FREETALK", OLD, false));
		assertTrue("Description", matches(View.All, "forum", OLD, false));
		assertTrue("All words, in any order", matches(View.All, " forum  freenet ", OLD, false));
		assertFalse(matches(View.All, "forum sone", OLD, false));
	}

	@Test public void testView() {
		assertTrue(matches(View.Subscribed, "", OLD, true));
		assertFalse(matches(View.Subscribed, "", OLD, false));

		final long now = CurrentTimeUTC.getInMillis();
		assertTrue(matches(View.New, "", new Date(now), false));
		assertFalse(matches(View.New, "", new Date(now - TimeUnit.DAYS.toMillis(BoardFilter.NEW_DAYS + 1)), false));

		assertEquals(View.New, View.parse("New"));
		assertEquals("Wrong values show everything", View.All, View.parse("<script>"));
	}

	@Test public void testURI() {
		final BoardFilter all = new BoardFilter("", View.All, "");
		assertEquals("/Freetalk/SelectBoards", all.getURI());
		assertFalse(all.isActive());

		final BoardFilter filter = new BoardFilter("eng", View.Subscribed, "a&b \u00e9");
		assertTrue(filter.isActive());
		assertEquals("/Freetalk/SelectBoards?BoardLanguage=eng&View=Subscribed&Search=a%26b+%C3%A9", filter.getURI());
		assertEquals("The others are kept", "/Freetalk/SelectBoards?BoardLanguage=deu&View=Subscribed&Search=a%26b+%C3%A9",
			filter.withLanguage("deu").getURI());
		assertEquals("/Freetalk/SelectBoards?BoardLanguage=eng&Search=a%26b+%C3%A9", filter.withView(View.All).getURI());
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
