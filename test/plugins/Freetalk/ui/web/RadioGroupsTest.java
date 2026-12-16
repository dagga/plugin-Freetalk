/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

import freenet.clients.http.InfoboxNode;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageMaker.THEME;
import freenet.support.HTMLNode;

/**
 * The radio buttons of a page are in a group named by the heading of their box (role="radiogroup", aria-labelledby): A screen reader
 * announces the question, e.g. "Rate the message of alice", with the radio button which gets the focus, not only its answer.
 */
public final class RadioGroupsTest {

	/** The boxes only use {@link PageMaker#getInfobox(HTMLNode)}, which needs neither a node nor a theme file. */
	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	@Test public void testHeadingID() {
		final InfoboxNode box = WebPageImpl.getInfobox(PAGE_MAKER, "Rate the message of alice", WebPageImpl.INNER_BOX_HEADING_LEVEL,
			NewReplyPage.RATE_MESSAGE_HEADING_ID);
		final HTMLNode heading = box.outer.getChildren().get(0).getChildren().get(0);
		assertEquals("h3", heading.getFirstTag());
		assertEquals("box-title", heading.getAttribute("class"));
		assertEquals(NewReplyPage.RATE_MESSAGE_HEADING_ID, heading.getAttribute("id"));
	}

	@Test public void testRadioGroup() {
		final HTMLNode box = new HTMLNode("div");
		final HTMLNode group = WebPageImpl.addRadioGroup(box, "KeyPairHeader");
		assertEquals("div", group.getFirstTag());
		assertEquals("radiogroup", group.getAttribute("role"));
		assertEquals("KeyPairHeader", group.getAttribute("aria-labelledby"));
		WebPageImpl.addLabelledInput(group.addChild("p"), "radio", "GenerateRandomSSK", "true", true, "New key pair");
		WebPageImpl.addLabelledInput(group.addChild("p"), "radio", "GenerateRandomSSK", "false", false, "Existing key pair");
		assertEquals(1, box.getChildren().size());
		assertEquals(2, group.getChildren().size());
		final String html = group.generate();
		assertTrue(html, html.contains("value=\"true\"") && html.contains("value=\"false\""));
	}

	@Test public void testIDsDiffer() {
		assertNotEquals(NewReplyPage.RATE_MESSAGE_HEADING_ID, CreateIdentityWizard.KEY_PAIR_HEADING_ID);
	}

	/** Every page which adds radio buttons puts them into a group. */
	@Test public void testPagesGroupRadioButtons() throws IOException {
		final File[] sources = NoInlineStylesTest.findPages().listFiles((dir, name) -> name.endsWith(".java"));
		assertTrue(sources != null && sources.length > 0);
		int pages = 0;
		for(File source : sources) {
			if(source.getName().equals("WebPageImpl.java"))
				continue;
			final String code = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
			if(code.contains("\"radio\"")) {
				++pages;
				assertTrue(source.getName(), code.contains("addRadioGroup("));
			}
		}
		assertEquals("NewReplyPage and CreateIdentityWizard", 2, pages);
	}
}
