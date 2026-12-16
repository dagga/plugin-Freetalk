/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import freenet.clients.http.InfoboxNode;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageMaker.THEME;
import freenet.support.HTMLNode;

/** Tests that the form controls of the post and settings pages have a label, which a screen reader reads with them. */
public final class AccessibleFormsTest {

	/** The pages only use {@link PageMaker#getInfobox(HTMLNode)}, which needs neither a node nor a theme file. */
	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	/** The subject and the text of a new thread or reply: The header of their box is their label. */
	@Test public void testLabelledInfobox() {
		final InfoboxNode box = WebPageImpl.getLabelledInfobox(PAGE_MAKER, "Subject", "ThreadSubject", WebPageImpl.INNER_BOX_HEADING_LEVEL);
		final HTMLNode header = box.outer.getChildren().get(0);
		assertEquals("infobox-header", header.getAttribute("class"));
		final HTMLNode label = header.getChildren().get(0).getChildren().get(0); // In the heading of the box, see BoxHeadingsTest
		assertEquals("label", label.getFirstTag());
		assertEquals("ThreadSubject", label.getAttribute("for"));
		assertTrue(label.generate(), label.generate().contains("Subject"));
	}

	/** The rating of the parent message: Each radio button is in the label which holds its text. */
	@Test public void testRadioInLabel() {
		final HTMLNode div = new HTMLNode("div");
		final HTMLNode label = WebPageImpl.addLabelledInput(div, "radio", "RateMessage", "1", true, "Increase the trust by 1");
		assertEquals("label", label.getFirstTag());
		final HTMLNode radio = label.getChildren().get(0);
		assertEquals("input", radio.getFirstTag());
		assertEquals("radio", radio.getAttribute("type"));
		assertEquals("RateMessage", radio.getAttribute("name"));
		assertEquals("1", radio.getAttribute("value"));
		assertEquals("checked", radio.getAttribute("checked"));
		assertTrue(label.generate(), label.generate().contains("Increase the trust by 1"));

		final HTMLNode unchecked = WebPageImpl.addLabelledInput(div, "radio", "RateMessage", "0", false, "Keep");
		assertFalse(unchecked.getChildren().get(0).getAttributes().containsKey("checked"));
	}

	/** The settings: The title of a section is a heading for screen readers, it keeps the class which the themes style. */
	@Test public void testSettingsSectionHeading() {
		final HTMLNode form = new HTMLNode("form");
		final HTMLNode heading = SettingsPage.addSectionHeading(form, "Global settings");
		assertEquals("div", heading.getFirstTag());
		assertEquals("configprefix", heading.getAttribute("class"));
		assertEquals("heading", heading.getAttribute("role"));
		assertEquals("3", heading.getAttribute("aria-level"));
		assertTrue(heading.generate(), heading.generate().contains("Global settings"));
	}

	/** The settings: The short description is the label of the control, it keeps the class and title which the themes style. */
	@Test public void testSettingLabel() {
		final HTMLNode item = new HTMLNode("li");
		final HTMLNode span = SettingsPage.addShortDescription(item, "Default: 1199", "NNTP port", "nntpServerPort");
		assertEquals("configshortdesc", span.getAttribute("class"));
		assertEquals("Default: 1199", span.getAttribute("title"));
		final HTMLNode label = span.getChildren().get(0);
		assertEquals("label", label.getFirstTag());
		assertEquals("nntpServerPort", label.getAttribute("for"));
		assertTrue(label.generate(), label.generate().contains("NNTP port"));
	}
}
