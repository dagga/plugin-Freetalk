/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import plugins.Freetalk.ui.web.ThreadIndex.Entry;
import freenet.support.HTMLNode;

/** Tests {@link ThreadIndex} and what {@link ThreadPage} shows with it. */
public final class ThreadIndexTest {

	/** @param idsAndParents "message<parent", or "message" if the parent is not known. "?" after the ID: The message is not downloaded. */
	static ThreadIndex index(String... idsAndParents) {
		final List<Entry> entries = new ArrayList<Entry>();
		for(String message : idsAndParents) {
			final String[] parts = message.split("<");
			final boolean downloaded = !parts[0].endsWith("?");
			final String id = parts[0].replace("?", "");
			entries.add(new Entry(id, parts.length > 1 ? parts[1] : null, downloaded ? "author of " + id : null));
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
		entries.add(new Entry("t\"><b>", null, "<script>${link}alert(1)${/link}</script>"));
		entries.add(new Entry("a", "t\"><b>", "x"));
		final String html = inReplyTo(new ThreadIndex(entries).get(1));
		assertFalse(html, html.contains("<script") || html.contains("<b>"));
		assertTrue(html, html.contains("by &lt;script&gt;${link}alert(1)${/link}&lt;/script&gt;"));
	}
}
