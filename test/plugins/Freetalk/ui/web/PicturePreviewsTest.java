/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import plugins.Freetalk.Quoting;
import plugins.Freetalk.ui.web.AttachmentList.Item;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/** Tests {@link PicturePreviews}. */
public final class PicturePreviewsTest {

	private static final BaseL10n L10N = NewReplyPageTest.english();

	private static final String LIMITS = "&amp;max-size=2097152\"";

	private static Item picture(String key) throws MalformedURLException {
		return new Item(new FreenetURI(key), "image/png", 1000);
	}

	private static List<Item> pictures(String name, int count) throws MalformedURLException {
		final List<Item> result = new ArrayList<Item>();
		for(int i = 0; i < count; ++i)
			result.add(picture("KSK@" + name + i + ".png"));
		return result;
	}

	private static String add(PicturePreviews previews, List<Item> files) {
		final HTMLNode parent = new HTMLNode("div");
		AttachmentList.addTo(parent, files, L10N, block -> AttachmentList.addDownloadParameters(block.addChild("form"), null), previews);
		return parent.generate();
	}

	private static int count(String html, String part) {
		return html.split(java.util.regex.Pattern.quote(part), -1).length - 1;
	}

	/** The limits for the node, and the name, the link and the button remain. */
	@Test public void testPicture() throws Exception {
		final String html = add(new PicturePreviews(), Arrays.asList(picture("KSK@a/cat.png")));
		assertTrue(html, html.contains("<img src=\"/KSK@a/cat.png?type=image/png" + LIMITS + " alt=\"cat.png\" loading=\"lazy\" />"));
		assertEquals(html, 2, count(html, "href=\"/KSK@a/cat.png\""));
		assertEquals(html, 1, count(html, "<button"));
		assertTrue("Closed, so that the browser does not load it yet", html.indexOf("<details class=\"attachments\">") < html.indexOf("<img"));
		assertTrue(html, html.indexOf("<img") < html.indexOf("</details>"));
	}

	@Test public void testNoPictures() throws Exception {
		assertFalse(add(null, pictures("a", 2)).contains("<img"));
		assertFalse(add(new PicturePreviews(), Arrays.asList(new Item(new FreenetURI("KSK@a.txt"), "text/plain", 5))).contains("previews"));
	}

	private static String address(String key, String type, long size) throws MalformedURLException {
		return PicturePreviews.getAddress(new Item(new FreenetURI(key), type, size));
	}

	/** Only the types for which the node has a filter, and always one of its own names of the type, not the text of the message. */
	@Test public void testTypes() throws Exception {
		for(String type : new String[] { "image/png", "image/jpeg", "image/gif", "image/bmp" })
			assertEquals("/KSK@a?type=" + type + "&max-size=2097152", address("KSK@a", type, 5));
		assertEquals("/KSK@a?type=image/png&max-size=2097152", address("KSK@a", "image/x-png", 5));
		for(String type : new String[] { "image/svg+xml", "image/x-icon", "image/tiff", "image/unknown", "image/", "text/html", "application/pdf", "audio/ogg",
				"application/octet-stream", "image/png&force=1", "" })
			assertNull(type, address("KSK@a", type, 5));
	}

	@Test public void testSizes() throws Exception {
		assertNotNull(address("KSK@a", "image/png", PicturePreviews.MAX_SIZE));
		assertNotNull("Unknown", address("KSK@a", "image/png", -1));
		assertNull(address("KSK@a", "image/png", PicturePreviews.MAX_SIZE + 1));
		assertNull(address("KSK@a", "image/png", Long.MAX_VALUE));
	}

	@Test public void testAddresses() throws Exception {
		assertNull(address("KSK@a/../../Freetalk/LogOut", "image/png", 5));
		assertNull("Not inserted yet", PicturePreviews.getAddress(new Item("a.png", "image/png", 5)));
		// The parameters of the key are not those of the address
		assertEquals("/KSK@a%3fforce%3d1%26max-size%3d9?type=image/png&max-size=2097152", address("KSK@a%3fforce%3d1%26max-size%3d9", "image/png", 5));
	}

	/** All pictures of a message of Freetalk are shown at once. A stranger can not make the browser load 256 with one click. */
	@Test public void testManyPictures() throws Exception {
		for(int i = 1; i <= 10; ++i) {
			final String html = add(new PicturePreviews(), pictures("a", i));
			assertEquals(i, count(html, "<img"));
			assertFalse(html, html.contains("more pictures"));
		}

		final String html = add(new PicturePreviews(), pictures("a", 256));
		assertEquals(256, count(html, "<img"));
		final int rest = html.indexOf("<details><summary>Show more pictures (246)</summary>");
		assertTrue(html, rest != -1);
		assertEquals(246, count(html.substring(rest), "<img"));
	}

	private static String text(PicturePreviews previews, String markdown) {
		final Quoting.TextElement text = Quoting.parseText(markdown);
		previews.limitInText(text.mChildren);
		final HTMLNode parent = new HTMLNode("span");
		ThreadPage.elementsToHTML(parent, text.mChildren, ThreadPageTest.viewer(true), null);
		return parent.generate();
	}

	/** The texts of all messages of the page have one limit. The other pictures are links. */
	@Test public void testPicturesInTexts() throws Exception {
		final PicturePreviews page = new PicturePreviews();
		assertEquals(1, count(text(page, "![a](KSK@a) http://example.org/ ![b](http://example.org/b.png) ![c](KSK@c/../../config/)"), "<img"));
		assertEquals(2, count(text(page, "![y](KSK@y) ![z](KSK@z)"), "<img"));
		final String quoted = text(page, "> ![a](KSK@a)\n>> ![b](KSK@b)\n\n- [![d](KSK@d)](KSK@link)\n- ![e](KSK@e \"T\")\n- [![f](KSK@f)](KSK@link)\n- ![](KSK@g)");
		assertEquals(quoted, 3, count(quoted, "<img"));
		assertTrue(quoted, quoted.contains("<a href=\"/KSK@e\" title=\"T\">e</a>"));
		assertTrue(quoted, quoted.contains("<a href=\"/KSK@link\">f</a>"));
		assertTrue(quoted, quoted.contains("<a href=\"/KSK@g\">"));

		final StringBuilder many = new StringBuilder();
		for(int i = 0; i < 1000; ++i)
			many.append("![x](KSK@x").append(i).append(")\n");
		assertEquals(PicturePreviews.MAX_VISIBLE_PER_PAGE, count(text(new PicturePreviews(), many.toString()), "<img"));
	}

	/** They are loaded after a click, so they do not take the place of the pictures in the texts. */
	@Test public void testAttachmentsDoNotCount() throws Exception {
		final PicturePreviews page = new PicturePreviews();
		for(int message = 0; message < 5; ++message)
			assertEquals(3, count(add(page, pictures("m" + message + "-", 3)), "<img"));
		assertEquals(1, count(text(page, "![a](KSK@a)"), "<img"));
	}

	@Test public void testSamePictureInSeveralMessages() throws Exception {
		final PicturePreviews page = new PicturePreviews();
		for(int message = 0; message < 10; ++message)
			assertEquals(1, count(text(page, "![a](KSK@a)"), "<img"));
	}
}
