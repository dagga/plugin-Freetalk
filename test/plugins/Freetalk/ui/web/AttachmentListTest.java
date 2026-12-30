/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.ui.AttachmentName;
import plugins.Freetalk.ui.web.AttachmentList.Item;
import plugins.Freetalk.ui.web.AttachmentList.Kind;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/** Tests the block with the attached files of a message. Their names, types and sizes come from strangers. */
public final class AttachmentListTest {

	private static final BaseL10n L10N = NewReplyPageTest.english();

	private static final String CHK = "CHK@H4nfdTqgQUQ0CkdPzvrs2F~IIkjOCnfEn~S042jUxuw,wkCrKtmvmYQzuo3f4v2JlB87wJkK0dspmGJ~ivztYP8,AAIA--8";

	private static final String RIGHT_TO_LEFT_OVERRIDE = "\u202e";

	private static Item attachment(String uri, String type, long size) throws Exception {
		return new Item(new FreenetURI(uri), type, size);
	}

	/** @return The HTML as on the thread page, without the icons. */
	private static String render(List<Item> files) {
		final HTMLNode parent = new HTMLNode("div");
		AttachmentList.addTo(parent, files, L10N, block -> AttachmentList.addDownloadParameters(block.addChild("form"), null), null);
		return IconTest.withoutIcons(parent.generate());
	}

	private static String render(Item... files) {
		return render(Arrays.asList(files));
	}

	/** @return The text, without the HTML and with single spaces. */
	private static String text(String html) {
		return html.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
	}

	@Test public void testNoAttachments() {
		assertTrue(AttachmentList.getItems(null).isEmpty());
		final HTMLNode parent = new HTMLNode("div");
		AttachmentList.addTo(parent, AttachmentList.getItems(new Attachment[0]), L10N, null, null);
		assertTrue(parent.getChildren().isEmpty());
	}

	/** Like the headers of a message. The number of the files is visible anyway. */
	@Test public void testClosedAtFirst() throws Exception {
		final String html = render(attachment(CHK + "/photo.png", "image/png", 1536)).replaceAll("\\s*\n\\s*", "");
		assertTrue(html, html.startsWith("<div><details class=\"attachments\"><summary><h3>"));
		assertEquals("Attachments (1)", text(html.substring(0, html.indexOf("</summary>"))));
		assertTrue(html, html.endsWith("</details></div>"));
		assertFalse(html, html.contains("open="));
	}

	@Test public void testBlock() throws Exception {
		final String html = render(attachment(CHK + "/photo.png", "image/png", 1536), attachment(CHK + "/data.bin", "application/octet-stream", -1));
		assertEquals("Attachments (2) photo.png Picture (image/png), 1.5 KiB Download data.bin File (application/octet-stream), unknown size Download "
			+ L10N.getString("AttachmentList.Filter") + " " + L10N.getString("AttachmentList.FilterNote")
			+ " The author of the message chose the names, types and sizes: They can be wrong.", text(html));
		assertTrue(html, html.contains("href=\"/" + CHK + "/photo.png\""));
		assertTrue(html, html.contains("value=\"" + CHK + "/photo.png\""));
		assertTrue("Several buttons with the same text", html.contains("aria-label=\"Download photo.png\""));
	}

	/**
	 * The content filter of the node must not be skipped, neither by the link nor by the button, and FProxy must use the type of the file
	 * itself, not the one which the author of the message tells.
	 */
	@Test public void testContentFilterIsUsed() throws Exception {
		final String html = render(attachment(CHK + "/a?forcedownload=true&type=text/html", "text/html", 5), attachment(CHK + "/b%3fforce=1", "image/png", 5));
		assertTrue(html, html.contains("href=\"/" + CHK + "/a\""));
		assertTrue(html, html.contains("href=\"/" + CHK + "/b%3fforce%3d1\""));
		assertEquals("Only the box, and no hidden field, so that the user can switch it off", 2, html.split("name=\"filterData\"", -1).length);
		final Matcher box = Pattern.compile("<input [^>]*name=\"filterData\"[^>]*>").matcher(html);
		assertTrue(html, box.find());
		assertTrue(html, box.group().contains("type=\"checkbox\"") && box.group().contains("checked=\"checked\""));
		assertTrue("The browser must not remember that it was not checked", box.group().contains("autocomplete=\"off\""));
		assertFalse(html, html.contains("name=\"type\""));
	}

	/** Without a directory the node keeps the file in its temporary files. */
	@Test public void testDownloadParameters() {
		final String temporary = AttachmentList.addDownloadParameters(new HTMLNode("form"), null).generate();
		assertTrue(temporary, temporary.contains("value=\"direct\""));
		assertFalse(temporary, temporary.contains("name=\"path\""));

		final File directory = new File("downloads").getAbsoluteFile();
		final HTMLNode form = AttachmentList.addDownloadParameters(new HTMLNode("form"), directory);
		assertTrue(form.generate(), form.generate().contains("value=\"disk\""));
		assertEquals(directory.getPath(), form.getChildren().get(form.getChildren().size() - 1).getAttribute("value"));
	}

	@Test public void testHTMLInName() throws Exception {
		final String html = render(attachment(CHK + "/<script>alert(1)</script>\"onclick=\"x.png", "image/png", 5));
		assertFalse(html, html.contains("<script"));
		assertFalse(html, html.contains("\"onclick"));
	}

	@Test public void testCleanName() {
		assertEquals("photognp.exe", AttachmentName.clean("photo" + RIGHT_TO_LEFT_OVERRIDE + "gnp.exe"));
		assertEquals("ab.txt", AttachmentName.clean("a\n\u0000\u200b\u2028b.txt\u2066"));
		assertNull(AttachmentName.clean(RIGHT_TO_LEFT_OVERRIDE + " \u200b"));
		assertEquals("\u05d0\u05d1 \ud83d\ude00.png", AttachmentName.clean("\u05d0\u05d1 \ud83d\ude00.png"));

		// The end of a long name is kept, and no character is divided
		final String longName = String.join("", Collections.nCopies(50000, "\ud83d\ude00")) + ".exe";
		final String cut = AttachmentName.clean(longName);
		assertEquals(AttachmentName.MAX_LENGTH, cut.codePointCount(0, cut.length()));
		assertTrue(cut, cut.endsWith("\ud83d\ude00.exe") && cut.contains("\ude00\u2026\ud83d"));
	}

	/** Independent of the characters which the file system of the node supports. */
	@Test public void testNames() throws Exception {
		assertEquals("\u05d0\u05d1.txt", new Item(new FreenetURI(CHK + "/%d7%90%d7%91.txt"), "text/plain", 5).mName);
		assertEquals("a:b?*.txt", new Item(new FreenetURI(CHK + "/a:b%3f*.txt"), "text/plain", 5).mName);
		assertEquals("b.txt", new Item(new FreenetURI(CHK + "/a/b.txt"), "text/plain", 5).mName);
		assertEquals("a", new Item(new FreenetURI(CHK + "/a/"), "text/plain", 5).mName);
		assertEquals("a.txt", new Item(new FreenetURI("KSK@a.txt"), "text/plain", 5).mName);
	}

	@Test public void testFileWithoutName() throws Exception {
		for(String uri : new String[] { CHK, CHK + "/", CHK + "/%e2%80%ae" }) {
			final String html = render(attachment(uri, "image/png", 5));
			assertTrue(html, text(html).startsWith("Attachments (1) File without a name Picture"));
			assertTrue(html, html.contains("href=\"/CHK@"));
		}
	}

	/** Browsers remove ".." from an address: The link would lead to another page of the node. */
	@Test public void testLinkToOtherPagesOfTheNode() throws Exception {
		for(String uri : new String[] { CHK + "/../../config/", CHK + "/%2e%2e/%2e%2e/config", "KSK@a/../../config/node", "KSK@a/../config", "KSK@a/./b" }) {
			final String html = render(attachment(uri, "image/png", 5));
			assertFalse(html, html.contains("href=") || html.contains("<button"));
		}
		assertTrue(render(attachment(CHK + "/..a..txt", "text/plain", 5)).contains("href="));
	}

	@Test public void testOtherKeys() throws Exception {
		final String keys = CHK.substring("CHK@".length(), CHK.indexOf(",AA")) + ",AQACAAE";
		for(String uri : new String[] { "KSK@a.txt", "SSK@" + keys + "/a.txt", "USK@" + keys + "/site/5/a.txt" }) {
			final String html = render(attachment(uri, "text/plain", 5));
			assertTrue(html, html.contains("href=\"/" + uri + "\""));
		}
	}

	@Test public void testSizes() {
		assertEquals("0 B", AttachmentList.formatSize(0, L10N));
		assertEquals("1.0 KiB", AttachmentList.formatSize(1024, L10N));
		assertEquals("2.5 MiB", AttachmentList.formatSize(5 * 1024 * 1024 / 2, L10N));
		assertTrue(AttachmentList.formatSize(Long.MAX_VALUE, L10N).endsWith(" EiB"));
		assertEquals("unknown size", AttachmentList.formatSize(-1, L10N));
	}

	@Test public void testKinds() {
		assertEquals(Kind.Picture, Kind.of("image/webp"));
		assertEquals(Kind.Sound, Kind.of("audio/flac"));
		assertEquals(Kind.Film, Kind.of("video/webm"));
		assertEquals(Kind.Text, Kind.of("text/plain"));
		assertEquals(Kind.Archive, Kind.of("application/zip"));
		assertEquals(Kind.Archive, Kind.of("application/x-7z-compressed"));
		assertEquals(Kind.File, Kind.of("application/octet-stream"));
		for(Kind kind : Kind.values())
			assertFalse(kind.toString(), L10N.getString("AttachmentList.Kind." + kind).contains("AttachmentList"));
	}

	/** The first files are visible, the others after a click: A message can have 256 files. */
	@Test public void testManyFiles() {
		final List<Item> files = new ArrayList<Item>();
		for(int i = 1; i <= 256; ++i)
			files.add(new Item("file" + i, "text/plain", i));
		final String html = render(files);
		assertTrue(html, text(html).startsWith("Attachments (256) file1 "));
		final int more = html.indexOf("<details>");
		assertTrue(html, html.indexOf(">file10<") < more && more < html.indexOf(">file11<"));
		assertTrue(html, html.contains("Show 246 more"));

		assertFalse(render(files.subList(0, AttachmentList.MAX_VISIBLE_FILES)).contains("<details>"));
	}

	/** The paper clip in the lists: A screen reader reads what the number means. */
	@Test public void testCount() {
		final HTMLNode parent = new HTMLNode("td");
		AttachmentList.addCount(parent, 0, L10N);
		assertTrue(parent.getChildren().isEmpty());

		AttachmentList.addCount(parent, 3, L10N);
		final HTMLNode clip = parent.getChildren().get(1);
		assertEquals("img", clip.getAttribute("role"));
		assertEquals("Attachments: 3", clip.getAttribute("aria-label"));
		assertEquals("Attachments: 3", clip.getAttribute("title"));
		assertEquals("3", text(IconTest.withoutIcons(clip.generate())));
	}

	/** In the preview of a new message the files are not inserted yet. */
	@Test public void testPreview() {
		final HTMLNode parent = new HTMLNode("div");
		AttachmentList.addTo(parent, Collections.singletonList(new Item("a.txt", "text/plain", 5)), L10N, null, null);
		final String html = IconTest.withoutIcons(parent.generate());
		assertEquals("Attachments (1) a.txt Text (text/plain), 5 B", text(html));
		assertFalse(html, html.contains("href=") || html.contains("<button") || html.contains("<form"));
	}
}
