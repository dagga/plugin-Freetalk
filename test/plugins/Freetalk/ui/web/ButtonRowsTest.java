/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * The rows of buttons of the board page, the board selection and the deletion of empty boards are flex rows which wrap: On a small
 * screen they stay inside their box, they no longer float out of it, and they need no element which clears the floats.
 */
public final class ButtonRowsTest {

	private static String read(String path) throws IOException {
		return new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), path).toPath()), StandardCharsets.UTF_8);
	}

	@Test public void testButtonRowIsFlexRowWhichWraps() throws IOException {
		final Matcher m = Pattern.compile("\\n\\.freetalk \\.button-row \\{([^}]*)\\}").matcher(read("css/freetalk.css"));
		assertTrue(m.find());
		assertTrue(m.group(1), m.group(1).contains("display: flex;"));
		assertTrue(m.group(1), m.group(1).contains("flex-wrap: wrap;"));
		assertFalse(m.group(1), m.group(1).contains("float"));
	}

	/** Only the rating buttons of the thread page float, beside the date of the message. */
	@Test public void testButtonsDoNotFloat() throws IOException {
		final Matcher m = Pattern.compile("([^{}]*)\\{([^}]*)\\}").matcher(read("css/freetalk.css"));
		while(m.find()) {
			final String selector = m.group(1).replaceAll("/\\*.*?\\*/", "").trim();
			if(selector.contains("button-row") && m.group(2).contains("float"))
				assertTrue(selector, selector.equals(".freetalk .message .title .button-row"));
		}
	}

	@Test public void testNoClearingElement() throws IOException {
		for(String page : new String[] { "BoardPage.java", "SelectBoardsPage.java", "DeleteEmptyBoardsPage.java" }) {
			final String code = read(page);
			assertTrue(page, code.contains("\"button-row\""));
			assertFalse(page, code.contains("\"clear\""));
		}
		// A div is not allowed in a paragraph: The browser closed the paragraph and showed the buttons outside of the box
		assertFalse(read("DeleteEmptyBoardsPage.java").contains("addChild(\"p\").addChild(\"div\", \"class\", \"button-row\")"));
	}
}
