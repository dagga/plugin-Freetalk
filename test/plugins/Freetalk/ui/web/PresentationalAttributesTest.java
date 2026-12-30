/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/**
 * The pages of the web interface leave the layout to css/freetalk.css: They add no presentational attribute of old HTML (align, width
 * …), which the FProxy theme and the stylesheet of the user could not override and which do not adapt to small screens.
 *
 * Like {@link NoInlineStylesTest}, this test checks the source code of the pages, which need a running Freetalk to be rendered.
 */
public final class PresentationalAttributesTest {

	private static final String[] ATTRIBUTES = { "align", "valign", "width", "height", "border", "bgcolor", "cellpadding", "cellspacing",
		"nowrap", "frame", "rules" };

	@Test public void testNoPresentationalAttribute() throws IOException {
		final File pages = NoInlineStylesTest.findPages();
		final File[] sources = pages.listFiles((dir, name) -> name.endsWith(".java"));
		assertTrue("Sources not found: " + pages.getAbsolutePath(), sources != null && sources.length > 0);

		final StringBuilder found = new StringBuilder();
		for(File source : sources) {
			// Without comments: Some pages keep old code in comments
			final String code = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8)
				.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
			for(String line : code.split("\n")) {
				for(String attribute : ATTRIBUTES) {
					// The size of an image is its intrinsic size, not a presentational attribute: The browser keeps room for it
					if(line.contains("\"" + attribute + "\"") && !line.contains("addChild(\"img\""))
						found.append(source.getName()).append(": ").append(line.trim()).append('\n');
				}
			}
		}
		if(found.length() > 0)
			fail("Use a class and css/freetalk.css instead of a presentational attribute:\n" + found);
	}

	/** The widest column of a table gets its width from freetalk.css, not from a width attribute of its col. */
	@Test public void testWideColumnIsInStylesheet() throws IOException {
		// Without the carriage returns of a checkout on Windows
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()),
			StandardCharsets.UTF_8).replace("\r\n", "\n");
		assertTrue(css.contains(".freetalk col.wide-column {\n\twidth: 100%;\n}"));
		for(String page : new String[] { "NotFetchedMessagesPage.java" }) {
			final String code = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), page).toPath()), StandardCharsets.UTF_8);
			assertTrue(page, code.contains("colgroup.addChild(\"col\", \"class\", \"wide-column\");"));
		}

		// The other lists have no col, the class of the cells does the same
		assertTrue(css.contains(".freetalk .list-table .main-cell {\n\twidth: 100%;\n"));
		for(String page : new String[] { "BoardPage.java", "SelectBoardsPage.java", "OutboxPage.java", "IdentityEditor.java", "SearchPage.java" }) {
			final String code = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), page).toPath()), StandardCharsets.UTF_8);
			assertTrue(page, code.contains("header.addChild(\"th\", \"class\", \"main-cell\""));
		}
	}
}
