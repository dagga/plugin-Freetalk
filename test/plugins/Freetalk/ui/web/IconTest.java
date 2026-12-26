/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

import freenet.support.HTMLNode;

public final class IconTest {

	/** @return The HTML without the icons, for tests of the texts and links. */
	static String withoutIcons(String html) {
		return html.replaceAll("(?s)<svg.*?</svg>", "");
	}

	/** Screen readers must not read an icon, and its text must stay text. */
	@Test public void testLink() {
		for(Icon icon : Icon.values()) {
			final HTMLNode parent = new HTMLNode("p");
			icon.addLinkTo(parent, "/Freetalk/", "<text>");
			final String html = parent.generate();
			assertTrue(html, html.contains("aria-hidden=\"true\""));
			assertTrue(html, html.contains("viewBox=\"0 0 24 24\""));
			assertEquals("<p><a href=\"/Freetalk/\">&lt;text&gt;</a></p>", withoutIcons(html).trim());
		}
	}

	/** The Content-Security-Policy of FProxy forbids scripts and external resources, and pages of Freetalk have no inline styles. */
	@Test public void testRulesOfFProxy() {
		for(Icon icon : Icon.values()) {
			final HTMLNode parent = new HTMLNode("p");
			icon.addTo(parent);
			assertTrue(parent.generate(), parent.generate().trim().matches(
				"<p><svg( (class|viewBox|aria-hidden|focusable)=\"[a-z0-9 ]+\")+><path d=\"[-MmLlHhVvAa0-9. ]+\"></path></svg></p>"));
		}
	}

	/** Without a size in the stylesheet an icon would be as large as the page. It has no colour of its own because of the themes. */
	@Test public void testStylesheet() throws IOException {
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()), StandardCharsets.UTF_8);
		final int start = css.indexOf(".freetalk .icon {");
		final String rule = css.substring(start, css.indexOf('}', start));
		assertTrue(rule, rule.contains("width: 1.1em") && rule.contains("height: 1.1em") && rule.contains("stroke: currentColor"));
	}
}
