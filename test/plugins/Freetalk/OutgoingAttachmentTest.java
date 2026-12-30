/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

import freenet.keys.FreenetURI;

/** Tests which name of a file is published. The rest is tested by OutgoingAttachmentsTest. */
public final class OutgoingAttachmentTest {

	private static void assertCleaned(String expected, String filename) {
		assertEquals(expected, OutgoingAttachment.cleanFilename(filename));
	}

	@Test public void testNormalNamesAreKept() {
		for(String name : new String[] { "photo.jpg", "My résumé (2).tar.gz", "写真.png", ".hidden", "no extension", "100% #1?.txt" })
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

	/** FProxy could not open the file, see {@link #testNamesCanBeOpened()}. */
	@Test public void testEmojis() {
		assertCleaned("photo _.jpg", "photo \uD83D\uDE00.jpg");
		assertCleaned("__", "\uD83D\uDE00\uD835\uDC00");
		assertCleaned("\u2603 \u4E2D\u00E9.txt", "\u2603 \u4E2D\u00E9.txt"); // Older symbols need only one char
	}

	/** FProxy decodes the address of the link, and then reads the key out of it. */
	@Test public void testNamesCanBeOpened() throws Exception {
		final String chk = "CHK@H4nfdTqgQUQ0CkdPzvrs2F~IIkjOCnfEn~S042jUxuw,wkCrKtmvmYQzuo3f4v2JlB87wJkK0dspmGJ~ivztYP8,AAIA--8";
		for(String filename : new String[] { "photo \uD83D\uDE00.jpg", "\u2603 \u4E2D\u00E9.txt", "a_*b (1).txt" }) {
			final FreenetURI uri = new FreenetURI(chk).pushMetaString(OutgoingAttachment.cleanFilename(filename));
			assertEquals(uri, new FreenetURI(new URI("/" + uri.toString(false, true)).getPath().substring(1)));
			assertEquals(uri, new FreenetURI(uri.toString()));
		}
	}

	private static void assertCleaned(String message, String expected, String filename) {
		assertEquals(message, expected, OutgoingAttachment.cleanFilename(filename));
	}

	/** The readers must be able to store it. */
	@Test public void testLongNames() {
		final StringBuilder longName = new StringBuilder();
		for(int i = 0; i < 300; ++i)
			longName.append('\u4E2D');
		final String cleaned = OutgoingAttachment.cleanFilename(longName + ".jpeg");
		assertTrue(cleaned, cleaned.endsWith("\u4E2D.jpeg"));
		assertEquals(60, cleaned.codePointCount(0, cleaned.length()));
		assertTrue(cleaned.getBytes(StandardCharsets.UTF_8).length <= 255);
		assertEquals(60, OutgoingAttachment.cleanFilename(longName + ".not an extension").length());
	}
}
