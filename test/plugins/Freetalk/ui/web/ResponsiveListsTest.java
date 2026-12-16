/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

import freenet.support.HTMLNode;

/**
 * Tests the lists of threads and boards on small screens: freetalk.css shows each row as a block, with the header of the column before
 * each cell, see {@link WebPageImpl#setColumnLabel(HTMLNode, String)}.
 */
public final class ResponsiveListsTest {

	@Test public void testColumnLabel() {
		final HTMLNode row = new HTMLNode("tr");
		final HTMLNode cell = row.addChild("td", "class", "author-name", "alice");
		assertSame(cell, WebPageImpl.setColumnLabel(cell, "Author"));
		assertEquals("Author", cell.getAttribute("data-label"));
		assertTrue(cell.generate(), cell.generate().startsWith("<td class=\"author-name\" data-label=\"Author\">"));
	}

	/** A header with a quote or a "<" stays one attribute. */
	@Test public void testColumnLabelIsEscaped() {
		final HTMLNode cell = WebPageImpl.setColumnLabel(new HTMLNode("td"), "\"Unread\" <new>");
		assertTrue(cell.generate(), cell.generate().contains("data-label=\"&quot;Unread&quot; &lt;new&gt;\""));
	}

	@Test public void testStylesheetUsesColumnLabels() throws IOException {
		final InputStream in = ResponsiveListsTest.class.getResourceAsStream("/plugins/Freetalk/ui/web/css/freetalk.css");
		assertNotNull("freetalk.css is in the JAR", in);
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			final byte[] buffer = new byte[4096];
			for(int read; (read = in.read(buffer)) != -1; )
				out.write(buffer, 0, read);
		} finally {
			in.close();
		}
		final String css = new String(out.toByteArray(), StandardCharsets.UTF_8);
		assertTrue(css.contains("@media (max-width: 40em)"));
		assertTrue(css.contains("content: attr(data-label)"));
		assertTrue(css.contains(".table-scroll"));
	}
}
