/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import plugins.Freetalk.ui.web.ThreadPage.MessageNodes;
import freenet.support.HTMLNode;

/**
 * Tests the layout of a message on the thread page, see {@link ThreadPage#addMessageNodes(HTMLNode, String, boolean)}: blocks which
 * freetalk.css places side by side or, on a small screen, one below the other, not a table.
 */
public final class ThreadPageLayoutTest {

	@Test public void testMessageNodes() {
		final HTMLNode page = new HTMLNode("div");
		final MessageNodes nodes = ThreadPage.addMessageNodes(page, "message-id", true);

		final HTMLNode message = page.getChildren().get(0);
		assertEquals("div", message.getFirstTag());
		assertEquals("message post", message.getAttribute("class"));
		assertEquals("message-id", message.getAttribute("id")); // The anchor of the message

		final List<HTMLNode> parts = message.getChildren();
		assertEquals(2, parts.size());
		assertSame(nodes.author, parts.get(0));
		assertEquals("author", nodes.author.getAttribute("class"));

		final HTMLNode main = parts.get(1);
		assertEquals("message-main", main.getAttribute("class"));
		assertSame(nodes.title, main.getChildren().get(0));
		assertSame(nodes.body, main.getChildren().get(1));
		assertEquals("title read", nodes.title.getAttribute("class"));
		assertEquals("body", nodes.body.getAttribute("class"));
		assertEquals("No buttons unless they are added", 2, main.getChildren().size());

		final HTMLNode actions = ThreadPage.addActions(nodes);
		assertSame("Below the text", actions, main.getChildren().get(2));
		assertEquals("button-row message-actions", actions.getAttribute("class"));

		final String html = page.generate();
		assertFalse(html, html.contains("<table"));
		assertFalse(html, html.contains("align="));
	}

	@Test public void testUnreadTitle() {
		final MessageNodes nodes = ThreadPage.addMessageNodes(new HTMLNode("div"), "id", false);
		assertEquals("title unread", nodes.title.getAttribute("class"));
	}

	/** The title of a message is a heading: A screen reader can jump from message to message. */
	@Test public void testTitleIsHeading() {
		final HTMLNode title = new HTMLNode("div");
		final HTMLNode text = ThreadPage.addTitleText(title, "Hello <world>");
		assertEquals("h2", text.getFirstTag());
		assertEquals("text", text.getAttribute("class"));
		assertTrue(text.generate(), text.generate().contains("Hello &lt;world&gt;"));
	}

	/** The date, and the number of the message as a link to it, whose address can be given to others. */
	@Test public void testDateAndNumber() {
		final HTMLNode title = new HTMLNode("div");
		final String uri = ThreadPage.getURI("eng.test", "thread@a") + "#message@b";
		ThreadPage.addDateAndNumber(title, new Date(0), 3, uri, "Link \"to\" it");

		final List<HTMLNode> info = title.getChildren().get(0).getChildren();
		assertEquals("time", info.get(0).getFirstTag());
		assertEquals("1970-01-01T00:00Z", info.get(0).getAttribute("datetime"));
		final HTMLNode link = info.get(2);
		assertEquals("a", link.getFirstTag());
		assertEquals("/Freetalk/showThread?BoardName=eng.test&ThreadID=thread@a#message@b", link.getAttribute("href"));
		assertTrue(link.generate(), link.generate().endsWith(">#3</a>"));
		assertTrue(link.generate(), link.generate().contains("Link &quot;to&quot; it"));
	}

	/** The headers are closed at first, and their values, which strangers wrote, are text. */
	@Test public void testHeaders() {
		final Map<String, String> headers = new LinkedHashMap<String, String>();
		headers.put("ThreadPage.Headers.Boards", "eng.<script>alert(1)</script>, eng.b");
		headers.put("ThreadPage.Headers.MessageID", "id@a");
		final HTMLNode main = new HTMLNode("div");
		ThreadPage.addHeaders(main, headers, NewReplyPageTest.english());

		final HTMLNode details = main.getChildren().get(0);
		assertEquals("details", details.getFirstTag());
		assertFalse(details.getAttributes().containsKey("open"));
		final String html = details.generate();
		assertTrue(html, html.contains("<summary>Headers</summary>"));
		assertTrue(html, html.contains("<dt>Boards:</dt><dd>eng.&lt;script&gt;alert(1)&lt;/script&gt;, eng.b</dd>"));
		assertTrue(html, html.contains("<dt>Message ID:</dt><dd>id@a</dd>"));
	}
}
