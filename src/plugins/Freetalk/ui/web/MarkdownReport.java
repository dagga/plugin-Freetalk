/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.List;

/** The numbers of the {@link StatisticsPage} as Markdown, which the user can copy to a message, for example to report a problem. */
final class MarkdownReport {

	private final StringBuilder mText = new StringBuilder();

	/** True if the last line belongs to a list, which the next one continues. */
	private boolean mIsInList = false;

	/** Must only contain ASCII punctuation: Other characters cannot be escaped. */
	private static final String ESCAPED = "\\`*_[]<>&|~#";

	/** Escapes the characters which could be markup, for example in the nickname of an author. */
	static String escape(String text) {
		final StringBuilder result = new StringBuilder(text.length() + 8);
		for(int i = 0; i < text.length(); ++i) {
			final char c = text.charAt(i);
			if(ESCAPED.indexOf(c) != -1)
				result.append('\\');
			result.append(c == '\n' || c == '\r' ? ' ' : c);
		}
		return result.toString();
	}

	private void beginBlock() {
		if(mText.length() > 0)
			mText.append('\n');
		mIsInList = false;
	}

	void addParagraph(String text) {
		beginBlock();
		mText.append(escape(text)).append('\n');
	}

	void addHeading(String text) {
		beginBlock();
		mText.append("## ").append(escape(text)).append('\n');
	}

	/** @param label Ends with a colon, like the labels of the page. */
	void addNumber(String label, long number) {
		if(!mIsInList)
			beginBlock();
		mIsInList = true;
		mText.append("- ").append(escape(label)).append(' ').append(number).append('\n');
	}

	/** Adds a table with its title. Adds nothing if there are no rows. */
	void addTable(String title, String labelHeader, String countHeader, List<Charts.Bar> rows) {
		if(rows.isEmpty())
			return;

		beginBlock();
		mText.append("**").append(escape(title)).append("**\n\n| ").append(escape(labelHeader)).append(" | ").append(escape(countHeader))
			.append(" |\n|---|---:|\n");
		for(final Charts.Bar row : rows)
			mText.append("| ").append(escape(row.mLabel)).append(" | ").append(row.mCount).append(" |\n");
	}

	@Override public String toString() {
		return mText.toString();
	}

}
