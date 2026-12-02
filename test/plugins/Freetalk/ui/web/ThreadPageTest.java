package plugins.Freetalk.ui.web;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** Tests {@link ThreadPage#getDisplayOrder(List, List)}. */
public final class ThreadPageTest {

	private static List<Integer> order(List<String> ids, List<String> parentIDs) {
		return ThreadPage.getDisplayOrder(ids, parentIDs);
	}

	/** Replies in date order which come after their parents keep their order. */
	@Test public void testDateOrderIsKept() {
		assertEquals(Arrays.asList(0, 1, 2),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("thread", "a", null)));
	}

	/** "b" replies to "c" but is dated before it, e.g. because the clock of its author was wrong. */
	@Test public void testReplyDatedBeforeItsParent() {
		assertEquals(Arrays.asList(0, 2, 1),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("thread", "c", "a")));
	}

	/** A chain: "a" replies to "b" which replies to "c", all dated before their parent. */
	@Test public void testChain() {
		assertEquals(Arrays.asList(2, 1, 0),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("b", "c", "thread")));
	}

	/** A parent which is not in the list (not downloaded, or the thread) does not hold back the reply. */
	@Test public void testParentNotInList() {
		assertEquals(Arrays.asList(0, 1),
			order(Arrays.asList("a", "b"), Arrays.asList("missing", null)));
	}

	/** A cycle of parents, which only invalid messages can create: all replies are still shown. */
	@Test public void testCycle() {
		assertEquals(Arrays.asList(0, 1),
			order(Arrays.asList("a", "b"), Arrays.asList("b", "a")));
	}
}
