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
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

import freenet.support.HTMLNode;

public final class AvatarTest {

	private static String avatar(String identityID) {
		final HTMLNode parent = new HTMLNode("p");
		Avatar.addTo(parent, identityID);
		return parent.generate();
	}

	@Test public void testSameIdentitySamePicture() {
		final Set<String> pictures = new HashSet<String>();
		for(int i = 0; i < 100; ++i) {
			assertEquals(avatar("id" + i), avatar("id" + i));
			pictures.add(avatar("id" + i));
		}
		assertTrue("Different: " + pictures.size(), pictures.size() > 95);
	}

	/** No script, style or external resource, see the Content-Security-Policy of FProxy. The ID is not in it: It comes from strangers. */
	@Test public void testRulesOfFProxy() {
		final String html = avatar("\"><script>");
		assertTrue(html, html.trim().matches(
			"<p><svg( (class|viewBox|aria-hidden|focusable)=\"[a-z0-9 -]+\")+><path d=\"[Mhvz0-9 -]+\"></path></svg></p>"));
	}

	@Test public void testPattern() {
		// The first row: the left cell, and the one which mirrors it. Five cells are needed, so the others are set, too.
		assertEquals("Not empty", 25, Avatar.getPath(0).split("M").length - 1);
		final String path = Avatar.getPath(0x7FFF & ~0x2);
		assertTrue(path, path.contains("M0 0h") && path.contains("M4 0h"));
		assertTrue(path, !path.contains("M1 0h") && !path.contains("M3 0h"));
	}

	@Test public void testColoursAreInStylesheet() throws IOException {
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()), StandardCharsets.UTF_8);
		for(int i = 0; i < Avatar.COLOUR_COUNT; ++i)
			assertTrue("Colour " + i, css.contains(".freetalk .avatar-" + i + " { fill: "));
	}
}
