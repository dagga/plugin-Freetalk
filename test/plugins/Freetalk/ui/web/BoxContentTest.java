/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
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
 * What the pages put into a box is inside its div.infobox-content, which the FProxy themes style (padding, background …), not after
 * it in the outer div of the box.
 */
public final class BoxContentTest {

	/** The boxes only use {@link PageMaker#getInfobox(HTMLNode)}, which needs neither a node nor a theme file. */
	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	@Test public void testContentIsInsideTheBox() {
		final HTMLNode form = new HTMLNode("form");
		final InfoboxNode box = WebPageImpl.getInfobox(PAGE_MAKER, "Author", WebPageImpl.INNER_BOX_HEADING_LEVEL);
		final HTMLNode content = WebPageImpl.addInfobox(form, box);
		content.addChild("b", "alice@example.freetalk");

		assertEquals(1, form.getChildren().size());
		assertSame(box.outer, form.getChildren().get(0));
		// The outer div holds the header and the content, nothing after them
		assertEquals(2, box.outer.getChildren().size());
		assertSame(content, box.outer.getChildren().get(1));
		assertEquals("infobox-content", content.getAttribute("class"));
		assertEquals("b", content.getChildren().get(0).getFirstTag());
	}

	/** No page gets the outer div of a box: The methods which returned it, to which the pages added the content, are gone. */
	@Test public void testPagesDoNotUseTheOuterNode() throws IOException {
		final File[] sources = NoInlineStylesTest.findPages().listFiles((dir, name) -> name.endsWith(".java"));
		assertTrue(sources != null && sources.length > 0);
		for(File source : sources) {
			final String code = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
			for(String method : new String[] { "getContentBox(", "getLabelledContentBox(", "getAlertBox(", "getContentBoxWithHeadingID(" })
				assertFalse(source.getName() + ": " + method, code.contains(method));
			if(!source.getName().equals("WebPageImpl.java"))
				assertFalse(source.getName(), code.contains(".outer"));
		}
	}
}
