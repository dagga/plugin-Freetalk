/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;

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
}
