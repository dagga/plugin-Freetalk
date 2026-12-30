/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.junit.Test;

import plugins.Freetalk.ui.web.ThreadIndex.Entry;
import freenet.support.HTMLNode;

/** Tests {@link ThreadIndex} and what {@link ThreadPage} shows with it. */
public final class ThreadIndexTest {

	/**
	 * @param idsAndParents "message<parent", or "message" if the parent is not known. After the ID, "?" means that the message is not
	 *     downloaded, "*" that it is unread.
	 */
	static ThreadIndex index(String... idsAndParents) {
		final List<Entry> entries = new ArrayList<Entry>();
		for(String message : idsAndParents) {
			final String[] parts = message.split("<");
			final String id = parts[0].replaceAll("[?*]", "");
			entries.add(new Entry(id, parts.length > 1 ? parts[1] : null, parts[0].contains("?") ? null : "author of " + id, new Date(0),
				!parts[0].contains("*")));
		}
		return new ThreadIndex(entries);
	}

	private static String inReplyTo(Entry entry) {
		final HTMLNode node = new HTMLNode("p");
		ThreadPage.addInReplyTo(node, entry, NewReplyPageTest.english());
		return node.generate().replaceAll("\\s+", " ");
	}

	@Test public void testNumbersAndParents() {
		final ThreadIndex index = index("t", "a<t", "b<a");
		assertEquals(1, index.get(0).getNumber());
		assertEquals(3, index.get(2).getNumber());
		assertNull(index.get(0).getParent());
		assertSame(index.get(0), index.get(1).getParent());
		assertSame(index.get(1), index.get(2).getParent());
	}

	@Test public void testInReplyTo() {
		final ThreadIndex index = index("t", "a?", "b<t", "c<a", "d<elsewhere");
		assertFalse("The first message", inReplyTo(index.get(0)).contains("reply"));
		assertFalse("Its parent is not known", inReplyTo(index.get(1)).contains("reply"));
		assertTrue(inReplyTo(index.get(2)), inReplyTo(index.get(2)).contains("In reply to <a href=\"#t\">#1</a> by author of t"));
		assertTrue(inReplyTo(index.get(3)), inReplyTo(index.get(3)).contains("In reply to <a href=\"#a\">#2</a>, which is not downloaded yet"));
		assertTrue(inReplyTo(index.get(4)), inReplyTo(index.get(4)).contains("In reply to a message which is not in this thread"));
	}

	/** The first message of a forked thread is a reply to a message of another thread: The box above it tells about that. */
	@Test public void testForkedThread() {
		final ThreadIndex index = index("t<other", "a<t");
		assertNull(index.get(0).getParent());
		assertFalse(inReplyTo(index.get(0)).contains("reply"));
	}

	/** Even if the first message is a reply to one of its replies, it has no parent. */
	@Test public void testSelfAndCycle() {
		final ThreadIndex index = index("t<a", "a<a", "b<c", "c<b");
		assertNull(index.get(0).getParent());
		assertNull(index.get(1).getParent());
		assertSame(index.get(3), index.get(2).getParent());
		assertSame(index.get(2), index.get(3).getParent());
	}

	/** The name of an author is text, it is neither HTML nor a placeholder of the translation. */
	@Test public void testHostileAuthor() {
		final List<Entry> entries = new ArrayList<Entry>();
		entries.add(new Entry("t\"><b>", null, "<script>${link}alert(1)${/link}</script>", new Date(0), true));
		entries.add(new Entry("a", "t\"><b>", "x", new Date(0), true));
		final String html = inReplyTo(new ThreadIndex(entries).get(1));
		assertFalse(html, html.contains("<script") || html.contains("<b>"));
		assertTrue(html, html.contains("by &lt;script&gt;${link}alert(1)${/link}&lt;/script&gt;"));
	}

	/** @return The messages in the order of the tree with their levels: "t0 a1 ..." */
	private static String tree(ThreadIndex index) {
		final StringBuilder result = new StringBuilder();
		for(Entry entry : index.getTree())
			result.append(entry.mMessageID).append(entry.getDepth()).append(' ');
		return result.toString().trim();
	}

	/** Each message is before the replies to it, and the replies to one message are in the order of the page. */
	@Test public void testTree() {
		assertEquals("t0 a1 d2 e3 c2 b1", tree(index("t", "a<t", "b<t", "d<a", "c<a", "e<d")));
		assertEquals("t0", tree(index("t")));
	}

	/** The parent is not on the page, or nobody knows it since the message is not downloaded: They are below the first message. */
	@Test public void testTreeWithMissingParents() {
		assertEquals("t0 a1 c2 b1", tree(index("t?", "a?", "b<elsewhere", "c<a")));
		assertEquals("The first message of a forked thread", "t0 a1", tree(index("t<other", "a<t")));
	}

	/** Each message is in the tree once, whatever the strangers wrote. */
	@Test public void testTreeWithCycles() {
		assertEquals("t0 d1 a1 c2 b3 e4", tree(index("t", "a<b", "b<c", "c<a", "d<t", "e<b")));
		assertEquals("t0 a1", tree(index("t<a", "a<t")));
		assertEquals("t0 a1", tree(index("t<t", "a<a")));
		assertEquals("The same message twice", "t0 a1 a1", tree(index("t", "a<t", "a<t")));
	}

	@Test public void testAttachmentsInTree() {
		final List<Entry> entries = new ArrayList<Entry>();
		entries.add(new Entry("t", null, "x", new Date(0), true, 12));
		entries.add(new Entry("a", "t", "y", new Date(0), true));
		final HTMLNode page = new HTMLNode("div");
		ThreadPage.addTree(page, new ThreadIndex(entries), NewReplyPageTest.english());
		final String html = page.generate();
		final int clip = html.indexOf("aria-label=\"Attachments: 12\"");
		assertTrue(html, clip > 0 && clip < html.indexOf("href=\"#a\""));
		assertEquals("Only at the message which has some", clip, html.lastIndexOf("aria-label=\"Attachments"));
	}

	private static ThreadIndex deepThread(int size) {
		final String[] messages = new String[size];
		for(int i = 0; i < size; ++i)
			messages[i] = "m" + i + (i > 0 ? "<m" + (i - 1) : "");
		return index(messages);
	}

	/** Nothing overflows the stack: neither the tree, nor its HTML, whose lists are not nested. */
	@Test public void testDeepTree() {
		final int size = 100000;
		final ThreadIndex index = deepThread(size);
		assertEquals(size, index.getTree().size());
		assertEquals(size - 1, index.getTree().get(size - 1).getDepth());

		final HTMLNode page = new HTMLNode("div");
		ThreadPage.addTree(page, index, NewReplyPageTest.english());
		final String html = page.generate();
		assertTrue(html.contains("aria-level=\"" + size + "\""));
		assertTrue(html.contains("depth-" + ThreadPage.MAX_TREE_INDENTATION));
		assertFalse(html.contains("depth-" + (ThreadPage.MAX_TREE_INDENTATION + 1)));
	}

	private static String treeHTML(ThreadIndex index) {
		final HTMLNode page = new HTMLNode("div");
		ThreadPage.addTree(page, index, NewReplyPageTest.english());
		return page.generate();
	}

	@Test public void testTreeHTML() {
		final String html = treeHTML(index("t", "a?<t", "b*<a"));
		assertTrue(html, html.contains("Messages in this thread: 3, unread: 1"));
		assertTrue(html, html.contains("<a href=\"#t\">#1 author of t</a>"));
		assertTrue(html, html.contains("<a href=\"#a\">#2 Reply not downloaded</a>"));
		assertTrue(html, html.contains("<a href=\"#b\">#3 author of b</a>"));
		assertEquals("Only one is unread", html.indexOf("unread-marker"), html.lastIndexOf("unread-marker"));
		assertTrue(html, html.indexOf("unread-marker") > html.indexOf("#2 "));
	}

	/** One message needs no tree, and the tree of a long thread is closed. */
	@Test public void testTreeIsNotInTheWay() {
		assertFalse(treeHTML(index("t")).contains("<details"));
		assertTrue(treeHTML(deepThread(ThreadPage.MAX_MESSAGES_IN_OPEN_TREE)).contains("open=\"open\""));
		final String longThread = treeHTML(deepThread(ThreadPage.MAX_MESSAGES_IN_OPEN_TREE + 1));
		assertTrue(longThread.contains("<details") && !longThread.contains("open="));
	}

	@Test public void testTreeWithHostileAuthor() {
		final List<Entry> entries = new ArrayList<Entry>();
		entries.add(new Entry("t", null, "x", new Date(0), true));
		entries.add(new Entry("a\"onclick=\"alert(1)", "t", "<img src=x>\"", new Date(0), true));
		final String html = treeHTML(new ThreadIndex(entries));
		assertFalse(html, html.contains("<img") || html.contains("\"onclick"));
		assertTrue(html, html.contains("#2 &lt;img src=x&gt;&quot;"));
	}

	/** freetalk.css has a class for each level, up to the limit. */
	@Test public void testStylesheetHasTheLevels() throws IOException {
		final String css = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "css/freetalk.css").toPath()), "UTF-8");
		for(int depth = 1; depth <= ThreadPage.MAX_TREE_INDENTATION; ++depth)
			assertTrue(css.contains(".thread-tree .depth-" + depth + " { --depth: " + depth + "; }"));
	}

	/** The picture is small and not read by screen readers, which read the name. */
	@Test public void testAvatarAndName() {
		final HTMLNode node = new HTMLNode("div");
		ThreadPage.addAvatarAndName(node, "id", "<name>");
		final String html = node.generate();
		assertTrue(html, html.contains("aria-hidden=\"true\""));
		assertTrue(html, html.indexOf("<svg") < html.indexOf("&lt;name&gt;"));
	}

	private static String nextUnread(Entry entry) {
		final HTMLNode node = new HTMLNode("p");
		ThreadPage.addNextUnreadLink(node, entry, "eng.test", NewReplyPageTest.english());
		return IconTest.withoutIcons(node.generate());
	}

	/** From the top to the first unread message, from each to the next one, from the last one to the board. */
	@Test public void testNextUnread() {
		final ThreadIndex index = index("t", "a*<t", "b<a", "c?*", "d*<c");
		final HTMLNode top = new HTMLNode("div");
		ThreadPage.addFirstUnreadLink(top, index, NewReplyPageTest.english());
		assertTrue(top.generate(), IconTest.withoutIcons(top.generate()).contains("<a href=\"#a\">First unread message: #2</a>"));

		assertFalse("Was read", nextUnread(index.get(0)).contains("<a"));
		// Not to "c", which is not downloaded
		assertTrue(nextUnread(index.get(1)), nextUnread(index.get(1)).contains("<a href=\"#d\">Next unread message: #5</a>"));
		assertFalse("Was read", nextUnread(index.get(2)).contains("<a"));
		assertTrue(nextUnread(index.get(4)), nextUnread(index.get(4)).contains("<a href=\"/Freetalk/showBoard?name=eng.test&amp;View=Unread#FirstUnreadThread\">"
			+ "No more unread messages, back to eng.test</a>"));
	}

	@Test public void testNothingUnread() {
		final HTMLNode top = new HTMLNode("div");
		ThreadPage.addFirstUnreadLink(top, index("t", "a<t", "b?*"), NewReplyPageTest.english());
		assertTrue(top.getChildren().isEmpty());
	}
}
