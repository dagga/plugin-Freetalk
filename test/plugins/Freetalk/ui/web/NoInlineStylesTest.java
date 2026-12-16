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
import java.util.List;

import org.junit.Test;

/**
 * The pages of the web interface take their styles from css/freetalk.css, not from "style" attributes: The styles of the page
 * are then in one place, and the FProxy theme and the stylesheet of the user can override them.
 *
 * The pages need a running Freetalk to be rendered, so this test checks their source code: No "style" attribute is added to an
 * {@link freenet.support.HTMLNode}.
 */
public final class NoInlineStylesTest {

	private static final File PAGES = findPages();

	/**
	 * Gradle runs the tests in build/tmp/testsWorkingDir, an IDE in the root of the repository: Looks for the sources in the working
	 * directory and in its parents.
	 */
	private static File findPages() {
		for(File dir = new File(System.getProperty("user.dir")).getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
			final File pages = new File(dir, "src/plugins/Freetalk/ui/web");
			if(pages.isDirectory())
				return pages;
		}
		return new File("src/plugins/Freetalk/ui/web");
	}

	@Test public void testNoStyleAttribute() throws IOException {
		final File[] sources = PAGES.listFiles((dir, name) -> name.endsWith(".java"));
		assertTrue("Sources not found: " + PAGES.getAbsolutePath(), sources != null && sources.length > 0);

		final StringBuilder found = new StringBuilder();
		for(File source : sources) {
			final List<String> lines = Files.readAllLines(source.toPath(), StandardCharsets.UTF_8);
			for(int i = 0; i < lines.size(); ++i) {
				final String line = lines.get(i).trim();
				if(line.startsWith("//") || line.startsWith("*") || line.startsWith("/*"))
					continue;
				if(line.contains("\"style\""))
					found.append(source.getName()).append(':').append(i + 1).append(": ").append(line).append('\n');
			}
		}
		if(found.length() > 0)
			fail("Use a class and css/freetalk.css instead of a style attribute:\n" + found);
	}

	/** The classes which replaced the style attributes are defined in the stylesheet. */
	@Test public void testClassesAreInStylesheet() throws IOException {
		final String css = new String(Files.readAllBytes(new File(PAGES, "css/freetalk.css").toPath()), StandardCharsets.UTF_8);
		for(String selector : new String[] { ".clear", ".form-error", "textarea.message-text", "span.configshortdesc[title]",
				".puzzle", ".subscribe-cell", ".unsubscribe-cell" }) {
			assertTrue(selector, css.contains(selector));
		}
	}
}
