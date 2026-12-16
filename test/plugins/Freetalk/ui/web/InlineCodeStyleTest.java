/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * Inline code of the messages (`code` in Markdown, a {@code <code>} element) is styled like the code blocks ({@code span.code}): The same
 * font and a translucent background, readable on light and dark FProxy themes, see {@link StylesheetColoursTest}.
 */
public final class InlineCodeStyleTest {

	private static String rules(String selector) throws IOException {
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()),
			StandardCharsets.UTF_8);
		final Matcher m = Pattern.compile("\\n" + Pattern.quote(selector) + " \\{([^}]*)\\}").matcher(css);
		assertTrue(selector, m.find());
		return m.group(1);
	}

	@Test public void testInlineCodeLikeCodeBlock() throws IOException {
		final String code = rules(".freetalk code");
		final String block = rules(".freetalk .message .body .code");
		assertTrue(code, code.contains("font-family: monospace;"));
		assertTrue(block, block.contains("font-family: monospace;"));
		assertTrue(code, code.contains("background-color: rgba(128, 128, 128,"));
		// Inline: no border or margins of a block
		assertTrue(code, !code.contains("border-style") && !code.contains("margin") && !code.contains("display"));
	}
}
