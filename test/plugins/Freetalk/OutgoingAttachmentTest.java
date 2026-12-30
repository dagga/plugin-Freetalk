/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

/** Tests which name of a file is published. The rest is tested by OutgoingAttachmentsTest. */
public final class OutgoingAttachmentTest {

	private static void assertCleaned(String expected, String filename) {
		assertEquals(expected, OutgoingAttachment.cleanFilename(filename));
	}

	@Test public void testNormalNamesAreKept() {
		for(String name : new String[] { "photo.jpg", "My résumé (2).tar.gz", "写真.png", "\uD83D\uDE00.gif", ".hidden", "no extension", "100% #1?.txt" })
			assertCleaned(name, name);
	}

	/** The path tells the name of the user and the directories. */
	@Test public void testPathIsRemoved() {
		assertCleaned("photo.jpg", "/home/alice/private/photo.jpg");
		assertCleaned("photo.jpg", "C:\\Users\\alice\\photo.jpg");
		assertCleaned("photo.jpg", "C:\\Users/alice\\x/photo.jpg");
		assertCleaned("file", "/home/alice/");
		assertCleaned("file", "..");
		assertCleaned("file", "/home/alice/..");
		assertCleaned("file", "");
	}

	@Test public void testInvisibleCharactersAreRemoved() {
		assertCleaned("ab.txt", "a\r\nb\0\t.txt\u007F");
		assertCleaned("ab.txt", "a\u2028b\u2029.txt");
		assertCleaned("Looks like photo-exe.jpg", "photo-gpj.exe", "photo-\u202Egpj.exe");
		assertCleaned("Half of a pair", "a.txt", "a\uD83D.txt");
		assertCleaned("file", " \u200B ");
	}

	private static void assertCleaned(String message, String expected, String filename) {
		assertEquals(message, expected, OutgoingAttachment.cleanFilename(filename));
	}

	/** The readers must be able to store it. */
	@Test public void testLongNames() {
		final StringBuilder longName = new StringBuilder();
		for(int i = 0; i < 300; ++i)
			longName.append("\uD83D\uDE00");
		final String cleaned = OutgoingAttachment.cleanFilename(longName + ".jpeg");
		assertTrue(cleaned, cleaned.endsWith("\uD83D\uDE00.jpeg"));
		assertEquals(60, cleaned.codePointCount(0, cleaned.length()));
		assertTrue(cleaned.getBytes(StandardCharsets.UTF_8).length <= 255);
		assertEquals(60, OutgoingAttachment.cleanFilename(longName + ".not an extension").codePointCount(0, 120));
	}
}
