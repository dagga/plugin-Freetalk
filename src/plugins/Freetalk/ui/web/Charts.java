/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/**
 * Charts for {@link StatisticsPage}, drawn in the page as {@link Icon}s are: no script, no file to load. All have one colour, and the
 * numbers beside them or in a table: The chart itself is hidden from screen readers.
 */
final class Charts {

	/** A label and its number. */
	static final class Bar {
		final String mLabel;
		/** Null if there is no link. */
		final String mURI;
		final int mCount;

		Bar(String label, String uri, int count) {
			mLabel = label;
			mURI = uri;
			mCount = count;
		}
	}

	/** The length of the longest bar. */
	private static final int LENGTH = 1000;

	private Charts() { }

	/** @return The length of a bar. The smallest number which is not 0 can be seen, too. */
	static int getLength(int count, int maximum) {
		return count <= 0 ? 0 : Math.max(LENGTH / 100, (int)((long)count * LENGTH / maximum));
	}

	/** Adds a table with a horizontal bar in each row. Adds nothing if there are no bars. */
	static void addBars(HTMLNode parent, String title, String labelHeader, String countHeader, List<Bar> bars) {
		if(bars.isEmpty())
			return;
		int maximum = 1;
		for(Bar bar : bars)
			maximum = Math.max(maximum, bar.mCount);

		final HTMLNode table = parent.addChild("table", "class", "bar-chart");
		table.addChild("caption", title);
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", labelHeader);
		header.addChild("th", "colspan", "2", countHeader);
		final HTMLNode body = table.addChild("tbody");
		for(Bar bar : bars) {
			final HTMLNode row = body.addChild("tr");
			final HTMLNode label = row.addChild("th", "scope", "row");
			if(bar.mURI != null)
				label.addChild("a", "href", bar.mURI, bar.mLabel);
			else
				label.addChild("#", bar.mLabel);
			row.addChild("td", "class", "number-cell", Integer.toString(bar.mCount));
			addShape(row.addChild("td", "class", "bar-cell"), "bar", LENGTH + " 1", "M0 0h" + getLength(bar.mCount, maximum) + "v1H0z");
		}
	}

	/** @return The last months until the given one, also those without messages: A gap in the use must be visible. */
	static List<YearMonth> getMonths(YearMonth last, int count) {
		final List<YearMonth> result = new ArrayList<YearMonth>(count);
		for(int i = count - 1; i >= 0; --i)
			result.add(last.minusMonths(i));
		return result;
	}

	/** Adds a column for each of the last months, and all numbers in a table which can be opened. */
	static void addMonths(HTMLNode parent, BaseL10n l10n, String title, Map<YearMonth, Integer> counts, YearMonth last, int monthCount) {
		final List<YearMonth> months = getMonths(last, monthCount);
		int maximum = 0;
		for(YearMonth month : months)
			maximum = Math.max(maximum, counts.getOrDefault(month, 0));

		final HTMLNode figure = parent.addChild("figure", "class", "month-chart");
		figure.addChild("figcaption", title);
		if(maximum == 0) {
			figure.addChild("p", l10n.getString("StatisticsPage.Charts.NoMessages"));
			return;
		}

		final HTMLNode columns = figure.addChild("div", new String[] { "class", "aria-hidden" }, new String[] { "columns", "true" });
		boolean isMaximumLabelled = false;
		for(YearMonth month : months) {
			final int count = counts.getOrDefault(month, 0);
			final HTMLNode column = columns.addChild("div", new String[] { "class", "title" }, new String[] { "column", month + ": " + count });
			// Only the highest and the last one: The others are in the tooltip and in the table
			final boolean isLabelled = month.equals(last) || (count == maximum && !isMaximumLabelled);
			isMaximumLabelled |= count == maximum;
			column.addChild("span", "class", "count", isLabelled ? Integer.toString(count) : "\u00a0");
			addShape(column, "bar", "1 " + LENGTH, "M0 " + LENGTH + "v-" + getLength(count, maximum) + "h1V" + LENGTH + "z");
			column.addChild("span", "class", "month", String.format(Locale.ROOT, "%02d", month.getMonthValue()));
			// Each year once, below its first month
			column.addChild("span", "class", "year", month.getMonthValue() == 1 || month.equals(months.get(0)) ? Integer.toString(month.getYear()) : "\u00a0");
		}

		final HTMLNode details = figure.addChild("details");
		details.addChild("summary", l10n.getString("StatisticsPage.Charts.Numbers"));
		final HTMLNode table = details.addChild("table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", l10n.getString("StatisticsPage.Charts.Month"));
		header.addChild("th", "class", "number-cell", l10n.getString("SelectBoardsPage.BoardTableHeader.Messages"));
		final HTMLNode body = table.addChild("tbody");
		for(YearMonth month : months) {
			final HTMLNode row = body.addChild("tr");
			row.addChild("th", "scope", "row", month.toString());
			row.addChild("td", "class", "number-cell", Integer.toString(counts.getOrDefault(month, 0)));
		}
	}

	/** The stylesheet gives the size, to which the shape is stretched. */
	private static void addShape(HTMLNode parent, String cssClass, String size, String path) {
		parent.addChild("svg", new String[] { "class", "viewBox", "preserveAspectRatio", "aria-hidden", "focusable" },
			new String[] { cssClass, "0 0 " + size, "none", "true", "false" }).addChild("path", "d", path);
	}

}
