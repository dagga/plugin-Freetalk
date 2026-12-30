/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/** Tests the form for a new thread or reply, and the frame of its preview. */
public final class MessageFormTest {

	private static final BaseL10n L10N = NewReplyPageTest.english();

	private static final String ID = "lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg";

	private static HTMLNode form(String subject, String text) {
		final HTMLNode parent = new HTMLNode("form");
		final MessageForm form = new MessageForm(parent, L10N, ID, "alice", "ThreadSubject", subject, "ThreadText", text);
		form.addSection("Rate", "RateHeading");
		form.addButtons("CreateThread", "Submit");
		return parent;
	}

	private static String withoutLineBreaks(HTMLNode node) {
		return node.generate().replaceAll("\\s*\n\\s*", "");
	}

	/** The parts are those of a message on the thread page, so that they look the same. */
	@Test public void testFrameOfMessage() {
		final HTMLNode message = new HTMLNode("div");
		ThreadPage.addActions(ThreadPage.addMessageNodes(message, "id", true));
		for(String part : new String[] { "message post", "\"author\"", "\"message-main\"", "\"title", "\"body\"", "\"button-row message-actions\"" }) {
			assertTrue(part, message.generate().contains(part));
			assertTrue(part, form("", "").generate().contains(part));
		}
		assertFalse("A form in one box, not a box for each field", form("", "").generate().contains("infobox"));
	}

	@Test public void testFieldsHaveLabels() {
		final String html = withoutLineBreaks(form("A \"title\"", "a <b>\n\n  c"));
		assertTrue(html, html.contains("<label for=\"ThreadSubject\">Subject</label>"));
		assertTrue(html, html.contains("<label for=\"ThreadText\">Text</label>"));
		assertTrue(html, html.contains("id=\"ThreadSubject\"") && html.contains("id=\"ThreadText\""));
		assertTrue(html, html.contains("value=\"A &quot;title&quot;\""));
	}

	/** The text is not changed, for example by the indentation of the HTML. */
	@Test public void testText() {
		final String html = form("", "a <b>\n\n  c").generate();
		assertTrue(html, html.contains(">a &lt;b&gt;\n\n  c</textarea>"));
	}

	/** A click on the name must not leave the page: The text would be lost. */
	@Test public void testNoLinks() {
		assertFalse(form("", "").generate().contains("<a "));
	}

	@Test public void testHelpIsClosedAndButtonsAreLast() {
		final String html = withoutLineBreaks(form("", ""));
		assertTrue(html, html.contains("<details class=\"markdown-help\"><summary>Formatting</summary>"));
		final int buttons = html.indexOf("message-actions"), help = html.indexOf("markdown-help");
		assertTrue(html, help > html.indexOf("ThreadText") && help > html.indexOf("RateHeading") && help < buttons);
		assertTrue(html, buttons > html.indexOf("ThreadText") && buttons > html.indexOf("RateHeading"));
		assertTrue(html, html.indexOf("name=\"CreateThread\"") > buttons && html.indexOf("name=\"CreatePreview\"") > buttons);
	}

	@Test public void testPreview() {
		final HTMLNode page = new HTMLNode("div");
		final ThreadPage.MessageNodes nodes = MessageForm.addPreview(page, L10N, ID, "alice", "A <title>");
		nodes.body.addChild("#", "Text");
		final String html = withoutLineBreaks(page);
		assertTrue(html, html.contains("<h2 class=\"form-heading\">Preview</h2>"));
		assertTrue(html, html.contains("<h3 class=\"text\">A &lt;title&gt;</h3>"));
		assertTrue(html, html.contains("message post") && html.contains("alice"));
		assertEquals(-1, html.indexOf("<input"));
	}
}
