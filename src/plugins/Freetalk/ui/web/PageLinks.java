/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/** The links to the pages of a long list. The number of the first page is 1. */
final class PageLinks {

	/** How many pages before and after the current one are linked. */
	private static final int NEIGHBOURS = 2;

	private PageLinks() { }

	/** @return The number of the page in the parameter of a URI: 1 if it is no positive number. It may be larger than the last page. */
	static int parse(String number) {
		if(!number.matches("[0-9]+"))
			return 1;
		try {
			return Math.max(1, Integer.parseInt(number));
		} catch(NumberFormatException e) {
			return Integer.MAX_VALUE;
		}
	}

	/** @return The number of pages, at least 1. */
	static int getPageCount(int itemCount, int pageSize) {
		return Math.max(1, (itemCount + pageSize - 1) / pageSize);
	}

	/** @return The first and the last page, the current one and its neighbours. 0 stands for the pages which are left out in between. */
	static List<Integer> getVisiblePages(int page, int pageCount) {
		final List<Integer> result = new ArrayList<Integer>();
		int previous = 0;
		for(int i = 1; i <= pageCount; ++i) {
			if(i != 1 && i != pageCount && Math.abs(i - page) > NEIGHBOURS)
				continue;
			if(i - previous == 2)
				result.add(i - 1); // Not longer than the gap
			else if(i - previous > 2)
				result.add(0);
			result.add(i);
			previous = i;
		}
		return result;
	}

	/** Adds nothing if there is only one page. */
	static void add(HTMLNode parent, BaseL10n l10n, int page, int pageCount, IntFunction<String> uris) {
		if(pageCount <= 1)
			return;

		final String label = l10n.getString("Common.Pages");
		final HTMLNode links = parent.addChild("nav", new String[] { "class", "aria-label" }, new String[] { "page-links", label });
		links.addChild("span", "class", "filter-label", label);
		if(page > 1)
			addLink(links, l10n.getString("Common.Pages.Previous"), uris.apply(page - 1)).addAttribute("rel", "prev");
		for(int number : getVisiblePages(page, pageCount)) {
			if(number == 0) {
				links.addChild("#", " \u2026");
				continue;
			}
			final HTMLNode link = addLink(links, Integer.toString(number), uris.apply(number));
			if(number == page)
				link.addAttribute("aria-current", "page");
		}
		if(page < pageCount)
			addLink(links, l10n.getString("Common.Pages.Next"), uris.apply(page + 1)).addAttribute("rel", "next");
	}

	private static HTMLNode addLink(HTMLNode links, String text, String uri) {
		links.addChild("#", " ");
		return links.addChild("a", "href", uri, text);
	}

}
