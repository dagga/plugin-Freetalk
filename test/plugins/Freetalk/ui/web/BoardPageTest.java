/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Date;
import java.util.List;

import org.junit.Test;

import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import plugins.Freetalk.ui.web.ThreadFilter.View;

/** Tests the list of threads of {@link BoardPage}. */
public final class BoardPageTest {

	private static final BaseL10n L10N = NewReplyPageTest.english();

	/** @return The cells of the row. */
	private static List<HTMLNode> row(int replyCount, int unreadCount) {
		return BoardPage.addThreadRow(new HTMLNode("tbody"), L10N, "/thread", "/thread#FirstUnreadMessage", "Subject <b>",
			new String[] { "alice", "42" }, replyCount, unreadCount, new Date(0)).getChildren();
	}

	/** @return The text, without the HTML and the spaces around it. */
	private static String text(HTMLNode node) {
		return node.generate().replaceAll("<[^>]*>", "").trim();
	}

	@Test public void testReadThread() {
		final List<HTMLNode> cells = row(7, 0);
		assertEquals("Subject &lt;b&gt;", text(cells.get(0)));
		assertEquals("alice", text(cells.get(1)));
		assertEquals("42", text(cells.get(2)));
		assertEquals("7", text(cells.get(3)));
		assertEquals("0", text(cells.get(4)));
		assertEquals(WebPageImpl.formatDate(new Date(0)), text(cells.get(5)));

		assertEquals("Only the link to the thread", 1, cells.get(0).getChildren().size());
		final HTMLNode link = cells.get(0).getChildren().get(0);
		assertEquals("/thread", link.getAttribute("href"));
		assertEquals("name", link.getAttribute("class"));
	}

	/** The marker is a link to the first unread message, whose name tells this to a screen reader. */
	@Test public void testUnreadThread() {
		final List<HTMLNode> cells = row(7, 3);
		assertEquals("3", text(cells.get(4)));
		assertEquals("number-cell unread", cells.get(4).getAttribute("class"));

		final List<HTMLNode> title = cells.get(0).getChildren();
		assertEquals("/thread#FirstUnreadMessage", title.get(0).getAttribute("href"));
		assertEquals("Go to first unread message", title.get(0).getChildren().get(0).getAttribute("aria-label"));
		final HTMLNode link = title.get(title.size() - 1);
		assertEquals("/thread", link.getAttribute("href"));
		assertEquals("name unread", link.getAttribute("class"));
	}

	/** On a small screen the header is hidden, and each cell except the subject shows the header of its column. */
	@Test public void testColumns() {
		final HTMLNode box = new HTMLNode("div");
		final HTMLNode body = BoardPage.addThreadsTable(box, L10N);
		final List<HTMLNode> cells = BoardPage.addThreadRow(body, L10N, "/", "/", "", new String[] { "", "" }, 0, 0, new Date(0)).getChildren();
		final List<HTMLNode> headers = box.getChildren().get(0).getChildren().get(0).getChildren().get(0).getChildren();

		assertEquals(headers.size(), cells.size());
		assertEquals("main-cell", cells.get(0).getAttribute("class"));
		for(int i = 1; i < cells.size(); ++i)
			assertEquals(text(headers.get(i)), cells.get(i).getAttribute("data-label"));
	}

	/** The link to the view which is shown is marked, the numbers tell whether the other one is worth a click. */
	@Test public void testFilterLinks() {
		final HTMLNode box = new HTMLNode("div");
		BoardPage.addFilter(box, L10N, new ThreadFilter("eng.test", View.Unread, 3), 1200, 34);
		final HTMLNode group = box.getChildren().get(0);
		assertEquals("group", group.getAttribute("role"));
		assertEquals("Show:", group.getAttribute("aria-label"));

		// The label and one element with all links: the columns of WebPageImpl.addFilterBox()
		assertEquals(2, group.getChildren().size());
		assertEquals("filter-label", group.getChildren().get(0).getAttribute("class"));
		final HTMLNode links = group.getChildren().get(1);
		assertEquals("filter-controls", links.getAttribute("class"));

		final HTMLNode all = links.getChildren().get(1), unread = links.getChildren().get(3);
		assertEquals("All (1200)", text(all));
		assertEquals("/Freetalk/showBoard?name=eng.test", all.getAttribute("href"));
		assertNull(all.getAttribute("aria-current"));
		assertEquals("Unread (34)", text(unread));
		assertEquals("/Freetalk/showBoard?name=eng.test&View=Unread", unread.getAttribute("href"));
		assertEquals("true", unread.getAttribute("aria-current"));
	}

	@Test public void testWrongViewShowsAllThreads() {
		assertEquals(View.Unread, View.parse("Unread"));
		assertEquals(View.All, View.parse(""));
		assertEquals(View.All, View.parse("<script>"));
	}

}
