/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

import freenet.clients.http.InfoboxNode;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageMaker.THEME;
import freenet.support.HTMLNode;

/**
 * The header of each box of the pages is a heading: A screen reader can list the boxes of a page and jump to them. The boxes on the page
 * have headings of level 2, below the title of the page (the h1 of FProxy), the boxes inside them headings of level 3.
 */
public final class BoxHeadingsTest {

	/** The boxes only use {@link PageMaker#getInfobox(String, HTMLNode)}, which needs neither a node nor a theme file. */
	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	private static HTMLNode header(InfoboxNode box) {
		final HTMLNode header = box.outer.getChildren().get(0);
		assertEquals("infobox-header", header.getAttribute("class"));
		assertEquals(1, header.getChildren().size());
		return header.getChildren().get(0);
	}

	@Test public void testBoxHeading() {
		final HTMLNode heading = header(WebPageImpl.getInfobox(PAGE_MAKER, "Threads in <board>", WebPageImpl.BOX_HEADING_LEVEL));
		assertEquals("h2", heading.getFirstTag());
		assertEquals("box-title", heading.getAttribute("class"));
		assertEquals("<h2 class=\"box-title\">Threads in &lt;board&gt;</h2>", heading.generate().trim());
	}

	@Test public void testInnerBoxHeading() {
		assertEquals(3, WebPageImpl.INNER_BOX_HEADING_LEVEL);
		assertEquals("h3", header(WebPageImpl.getInfobox(PAGE_MAKER, "Author", WebPageImpl.INNER_BOX_HEADING_LEVEL)).getFirstTag());
		assertEquals("h4", header(WebPageImpl.getInfobox(PAGE_MAKER, "Trust list", 4)).getFirstTag());
	}

	@Test public void testAlertBoxHeading() {
		final InfoboxNode box = WebPageImpl.getAlertInfobox(PAGE_MAKER, "Thread deleted", WebPageImpl.BOX_HEADING_LEVEL);
		assertEquals("infobox infobox-alert", box.outer.getAttribute("class"));
		final HTMLNode heading = header(box);
		assertEquals("h2", heading.getFirstTag());
		assertTrue(heading.generate(), heading.generate().contains("Thread deleted"));
	}

	/** The header of a labelled box is a heading which holds the label of the control. */
	@Test public void testLabelledBoxHeading() {
		final HTMLNode heading = header(WebPageImpl.getLabelledInfobox(PAGE_MAKER, "Subject", "ThreadSubject",
			WebPageImpl.INNER_BOX_HEADING_LEVEL));
		assertEquals("h3", heading.getFirstTag());
		final HTMLNode label = heading.getChildren().get(0);
		assertEquals("label", label.getFirstTag());
		assertEquals("ThreadSubject", label.getAttribute("for"));

		// The log-in box, on the page
		assertEquals("h2", header(WebPageImpl.getLabelledInfobox(PAGE_MAKER, "Log in", "OwnIdentityID", WebPageImpl.BOX_HEADING_LEVEL))
			.getFirstTag());
	}

	@Test public void testInvalidLevel() {
		for(int level : new int[] { 0, 7 }) {
			try {
				WebPageImpl.boxHeading("Title", level);
				fail("Level " + level);
			} catch(IllegalArgumentException e) { }
		}
	}

	/** Every box gets its header from WebPageImpl: No page asks the page maker of FProxy for a box with a plain text header. */
	@Test public void testPagesUseBoxHeadings() throws IOException {
		final File pages = NoInlineStylesTest.findPages();
		final File[] sources = pages.listFiles((dir, name) -> name.endsWith(".java"));
		assertTrue("Sources not found: " + pages.getAbsolutePath(), sources != null && sources.length > 0);
		for(File source : sources) {
			final String code = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
			assertFalse(source.getName(), code.contains("mPM.getInfobox("));
		}
	}

	/** freetalk.css shows the heading like the text of the header: No size or margins of its own. */
	@Test public void testStylesheet() throws IOException {
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()),
			StandardCharsets.UTF_8);
		final Matcher m = Pattern.compile("\\.freetalk \\.infobox-header \\.box-title \\{([^}]*)\\}").matcher(css);
		assertTrue(m.find());
		final String rules = m.group(1);
		assertTrue(rules, rules.contains("font: inherit;"));
		assertTrue(rules, rules.contains("margin: 0;"));
		assertTrue(rules, rules.contains("padding: 0;"));
	}
}
