/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

import freenet.support.HTMLNode;

/** Tests the start page, {@link Welcome}. Its list of boards is tested by {@link BoardsPageTest}. */
public final class WelcomeTest {

	private static final String ADDRESS = "Alice@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI.freetalk";

	private static String messagesWaiting(int count) {
		final HTMLNode parent = new HTMLNode("div");
		Welcome.addMessagesWaiting(parent, count, NewReplyPageTest.english());
		return parent.generate();
	}

	private static String newsreaderHelp(boolean serverEnabled, String nickname) {
		final HTMLNode parent = new HTMLNode("div");
		Welcome.addNewsreaderHelp(parent, serverEnabled, 1234, nickname, ADDRESS, NewReplyPageTest.english());
		return parent.generate();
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
		assertFalse("The server is enabled already", html.contains("/Freetalk/Settings"));
	}

	@Test public void testNewsreaderHelpIfTheServerIsDisabled() {
		final String html = newsreaderHelp(false, "Alice");
		assertTrue(html, html.contains("<a href=\"/Freetalk/Settings\">settings</a>"));
	}

	/** The breadcrumbs are the first, the boards come before the help. The page needs a running node, so this checks its source code. */
	@Test public void testOrder() throws IOException {
		final String code = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "Welcome.java").toPath()), StandardCharsets.UTF_8);
		final int breadcrumbs = code.indexOf("\t\tmakeBreadcrumbs();"), boards = code.indexOf("\t\tmakeBoardsBox();"),
			newsreader = code.indexOf("\t\tmakeNewsreaderBox();");
		assertTrue(0 < breadcrumbs && breadcrumbs < boards && boards < newsreader);
	}
}
