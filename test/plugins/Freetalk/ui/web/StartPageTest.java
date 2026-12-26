/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import org.junit.Test;

import freenet.support.HTMLNode;

/** Tests the start page, {@link BoardsPage}. Its list of boards is tested by {@link BoardsPageTest}. */
public final class StartPageTest {

	private static final String ADDRESS = "Alice@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI.freetalk";

	private static String messagesWaiting(int count) {
		final HTMLNode parent = new HTMLNode("div");
		BoardsPage.addMessagesWaiting(parent, count, NewReplyPageTest.english());
		return IconTest.withoutIcons(parent.generate());
	}

	private static String newsreaderHelp(boolean serverEnabled, String nickname) {
		final HTMLNode parent = new HTMLNode("div");
		SettingsPage.addNewsreaderHelp(parent, serverEnabled, 1234, nickname, ADDRESS, NewReplyPageTest.english());
		return parent.generate();
	}

	/** After the installation: The language of the web interface is selected, and all common ones can be chosen. */
	@Test public void testLanguageChoice() {
		final HTMLNode form = new HTMLNode("form");
		BoardsPage.addLanguageChoice(form, new LanguageNames(Locale.FRENCH, "Plusieurs langues"), NewReplyPageTest.english());
		final String html = form.generate();
		assertTrue(html, html.contains("<label for=\"BoardLanguage\">"));
		assertTrue(html, html.contains("<option value=\"fra\" selected=\"selected\">Fran"));
		assertTrue(html, html.contains("value=\"cmn\""));
		assertFalse("No start boards", html.contains("value=\"mul\""));
		assertFalse(html, html.contains("BoardsPage.Loading"));
	}

	@Test public void testInterfaceLanguage() {
		assertEquals("deu", new LanguageNames(Locale.GERMAN, "").getInterfaceLanguage());
		assertEquals("cmn", new LanguageNames(Locale.forLanguageTag("zh-cn"), "").getInterfaceLanguage());
		assertEquals("nob", new LanguageNames(Locale.forLanguageTag("nb-no"), "").getInterfaceLanguage());
		assertEquals("por", new LanguageNames(Locale.forLanguageTag("pt-PT"), "").getInterfaceLanguage());
		assertEquals("eng", new LanguageNames(Locale.forLanguageTag("unlisted"), "").getInterfaceLanguage());
	}

	@Test public void testMessagesWaiting() {
		final String html = messagesWaiting(3);
		assertTrue(html, html.contains("<a href=\"/Freetalk/Outbox\">Messages waiting to be sent: 3</a>"));
		assertFalse(messagesWaiting(0), messagesWaiting(0).contains("<a"));
	}

	@Test public void testNewsreaderHelp() {
		final String html = newsreaderHelp(true, "<Alice>");
		assertTrue(html, html.contains("port 1234"));
		assertTrue(html, html.contains("&lt;Alice&gt;"));
		assertTrue(html, html.contains(ADDRESS));
		assertFalse(html, html.contains("${"));
		assertFalse("The server is enabled already", html.contains("First enable"));
		assertTrue("The link to it", html.contains("id=\"Newsreader\"") && SettingsPage.NEWSREADER_HELP_URI.endsWith("#Newsreader"));
	}

	@Test public void testNewsreaderHelpIfTheServerIsDisabled() {
		final String html = newsreaderHelp(false, "Alice");
		assertTrue(html, html.contains("First enable the NNTP server above"));
	}

	/** The breadcrumbs are the first, the boards come before the link to the help. The page needs a running node, so this checks its source code. */
	@Test public void testOrder() throws IOException {
		final String code = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "BoardsPage.java").toPath()), StandardCharsets.UTF_8);
		final int breadcrumbs = code.indexOf("\t\tmakeBreadcrumbs();"), boards = code.indexOf("\t\tmakeBoardsBox();"),
			newsreader = code.indexOf("\t\tmakeNewsreaderLink();");
		assertTrue(0 < breadcrumbs && breadcrumbs < boards && boards < newsreader);
	}
}
