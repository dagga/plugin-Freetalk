/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import freenet.support.HTMLNode;
import plugins.Freetalk.ui.web.ThreadFilter.View;

/** Tests the links to the pages of a long list, and that the URIs of {@link BoardPage} keep the page. */
public final class PageLinksTest {

	/** @return The nav, or null if there is none. */
	private static HTMLNode links(int page, int pageCount) {
		final HTMLNode parent = new HTMLNode("div");
		PageLinks.add(parent, NewReplyPageTest.english(), page, pageCount, number -> "/list?Page=" + number);
		assertTrue(parent.getChildren().size() <= 1);
		return parent.getChildren().isEmpty() ? null : parent.getChildren().get(0);
	}

	/** @return Text and target of each link. */
	private static List<String> getTargets(HTMLNode nav) {
		final List<String> result = new ArrayList<String>();
		for(HTMLNode node : nav.getChildren()) {
			if("a".equals(node.getFirstTag()))
				result.add(node.generate().replaceAll("<[^>]*>", "").trim() + " " + node.getAttribute("href").replace("/list?Page=", ""));
		}
		return result;
	}

	@Test public void testParse() {
		assertEquals(7, PageLinks.parse("7"));
		for(String wrong : new String[] { "", "0", "-3", "abc", "1.5", " 2" })
			assertEquals(wrong, 1, PageLinks.parse(wrong));
		assertEquals("Leads to the last page", Integer.MAX_VALUE, PageLinks.parse("99999999999999999999"));
	}

	@Test public void testPageCount() {
		assertEquals(1, PageLinks.getPageCount(0, 50));
		assertEquals(1, PageLinks.getPageCount(50, 50));
		assertEquals(2, PageLinks.getPageCount(51, 50));
		assertEquals(24, PageLinks.getPageCount(1200, 50));
	}

	@Test public void testVisiblePages() {
		assertEquals(Arrays.asList(1, 2, 3), PageLinks.getVisiblePages(2, 3));
		assertEquals(Arrays.asList(1, 2, 3, 0, 24), PageLinks.getVisiblePages(1, 24));
		assertEquals(Arrays.asList(1, 0, 8, 9, 10, 11, 12, 0, 24), PageLinks.getVisiblePages(10, 24));
		assertEquals(Arrays.asList(1, 0, 22, 23, 24), PageLinks.getVisiblePages(24, 24));
		assertEquals("A gap of one page is not worth it", Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9), PageLinks.getVisiblePages(5, 9));
	}

	@Test public void testLinks() {
		assertNull("Only one page", links(1, 1));

		final HTMLNode nav = links(2, 3);
		assertEquals("nav", nav.getFirstTag());
		assertEquals("Pages:", nav.getAttribute("aria-label"));
		assertEquals(Arrays.asList("Previous 1", "1 1", "2 2", "3 3", "Next 3"), getTargets(nav));
		int current = 0;
		for(HTMLNode node : nav.getChildren()) {
			if("page".equals(node.getAttribute("aria-current"))) {
				++current;
				assertEquals("/list?Page=2", node.getAttribute("href"));
			}
		}
		assertEquals(1, current);

		assertEquals("No previous page", Arrays.asList("1 1", "2 2", "Next 2"), getTargets(links(1, 2)));
		assertEquals("No next page", Arrays.asList("Previous 1", "1 1", "2 2"), getTargets(links(2, 2)));
	}

	@Test public void testURI() {
		final ThreadFilter unread = new ThreadFilter("eng.test", View.Unread, 3);
		assertEquals("/Freetalk/showBoard?name=eng.test&View=Unread&Page=3", unread.getURI());
		assertEquals("/Freetalk/showBoard?name=eng.test&View=Unread", unread.withPage(1).getURI());
		assertEquals("The other view has other pages", "/Freetalk/showBoard?name=eng.test", unread.withView(View.All).getURI());
		assertEquals("The URI which existed before is the first page", BoardPage.getURI("eng.test"), new ThreadFilter("eng.test", View.All, 1).getURI());
		assertEquals("/Freetalk/showBoard?name=eng.test&View=Unread#FirstUnreadThread", BoardPage.getFirstUnreadURI("eng.test"));
	}

}
