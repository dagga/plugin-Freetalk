package plugins.Freetalk.ui.web;

import static org.junit.Assert.*;

import org.junit.Test;

import freenet.l10n.BaseL10n;
import freenet.l10n.BaseL10n.LANGUAGE;
import freenet.support.HTMLNode;

/** Tests the Markdown help under the forms of new threads and replies, {@link NewReplyPage#addMarkdownHelp(HTMLNode, BaseL10n)}. */
public final class NewReplyPageTest {

	private static BaseL10n english() {
		return new BaseL10n("plugins/Freetalk/l10n/", "lang_${lang}.l10n", "freetalk-test-no-override-${lang}.l10n",
			LANGUAGE.ENGLISH, NewReplyPageTest.class.getClassLoader());
	}

	/** Each text of the help is in the English l10n file: BaseL10n would show the key of a missing one. */
	@Test public void testEveryTextIsTranslated() {
		final BaseL10n l10n = english();
		assertNotEquals("NewReplyPage.MarkdownHelp.Header", l10n.getString("NewReplyPage.MarkdownHelp.Header"));

		final HTMLNode box = new HTMLNode("div");
		NewReplyPage.addMarkdownHelp(box, l10n);
		final String html = box.generate();
		assertFalse(html, html.contains("NewReplyPage.MarkdownHelp"));
		assertFalse(html, html.toLowerCase().contains("bbcode"));
	}

	/** The syntax is shown as code, escaped. */
	@Test public void testSyntaxIsShownAsCode() {
		final HTMLNode box = new HTMLNode("div");
		NewReplyPage.addMarkdownHelp(box, english());
		final String html = box.generate();
		assertTrue(html, html.contains("<li><code>**bold**</code> &mdash; bold</li>"));
		assertTrue(html, html.contains("<li><code>*italic*</code> <code>_italic_</code> &mdash; italic</li>"));
		assertTrue(html, html.contains("<code>&gt; quoted text</code>"));
		assertEquals(NewReplyPage.MARKDOWN_HELP.length, html.split("<li>", -1).length - 1);
	}
}
