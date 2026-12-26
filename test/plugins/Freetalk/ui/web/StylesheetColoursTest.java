/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * The text colour of the pages comes from the theme of FProxy, which may be dark (sky-dark-static): freetalk.css must not set opaque
 * background or border colours, they would make the text unreadable with one kind of theme. Translucent colours, rgba(), darken a light
 * theme and lighten a dark one.
 */
public final class StylesheetColoursTest {

	private static String stylesheet() throws IOException {
		final InputStream in = StylesheetColoursTest.class.getResourceAsStream("/plugins/Freetalk/ui/web/css/freetalk.css");
		assertNotNull("freetalk.css is in the JAR", in);
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buffer = new byte[4096];
			for(int read; (read = in.read(buffer)) != -1; )
				out.write(buffer, 0, read);
			return new String(out.toByteArray(), StandardCharsets.UTF_8);
		} finally {
			in.close();
		}
	}

	@Test public void testBackgroundsAndBordersAreTranslucent() throws IOException {
		final Matcher m = Pattern.compile("(background-color|background|border(?:-(?:top|right|bottom|left))?-color)\\s*:\\s*([^;]+);").matcher(stylesheet());
		int count = 0;
		while(m.find()) {
			++count;
			final String value = m.group(2).trim();
			assertTrue(m.group(), value.startsWith("rgba(") || value.equals("transparent") || value.equals("inherit"));
		}
		assertTrue("The stylesheet was parsed", count > 0);
	}

	/** The levels of quotes have different colours. */
	@Test public void testQuoteLevelsDiffer() throws IOException {
		final Set<String> colours = new HashSet<String>();
		String selector = ".freetalk .content";
		for(int level = 1; level <= 4; ++level) {
			selector += " .quote";
			final Matcher m = Pattern.compile("\\n" + Pattern.quote(selector) + " \\{[^}]*border-left(?:-color)?:[^;]*(rgba\\([^)]*\\));").matcher(stylesheet());
			assertTrue(selector, m.find());
			assertTrue(selector, colours.add(m.group(1)));
		}
	}

	/** The stylesheet is sent as it is, not filtered: It must not load anything, which could tell others who reads Freetalk. */
	@Test public void testNothingIsLoaded() throws IOException {
		final String css = stylesheet().toLowerCase(java.util.Locale.ROOT);
		for(String forbidden : new String[] { "url(", "@import", "image-set(", "src(", "\\" })
			assertTrue(forbidden, !css.contains(forbidden));
	}
}
