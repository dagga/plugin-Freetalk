/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import plugins.Freetalk.Board;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.support.api.HTTPRequest;

/** Which boards {@link SelectBoardsPage} shows, and in which order. It is in the URI of the page, so it can be bookmarked and is kept by the buttons. */
final class BoardFilter {

	enum View {
		/** The default: Most boards have only messages which nobody can fetch anymore. */
		WithMessages,
		All,
		Subscribed,
		New;

		static View parse(String name) {
			for(View view : values()) {
				if(view.name().equals(name))
					return view;
			}
			return WithMessages;
		}
	}

	enum Sort {
		/** Grouped by hierarchy. The others are one list, they compare all boards. */
		Name,
		Messages,
		Latest;

		static Sort parse(String name) {
			for(Sort sort : values()) {
				if(sort.name().equals(name))
					return sort;
			}
			return Name;
		}
	}

	/** How long a board is new, in days since Freetalk found it. */
	static final int NEW_DAYS = 7;

	/** The first part of the name of the boards, for example "eng". Empty for all. */
	final String mLanguage;
	final View mView;
	/** The user searches for it in the names and descriptions. Empty for all. */
	final String mText;
	final Sort mSort;

	BoardFilter(String language, View view, String text, Sort sort) {
		mLanguage = language;
		mView = view;
		mSort = sort;
		mText = text.trim();
	}

	static BoardFilter parse(HTTPRequest request) {
		final String language = get(request, "BoardLanguage", Board.MAX_BOARDNAME_TEXT_LENGTH);
		return new BoardFilter(Board.getAllowedLanguages().containsKey(language) ? language : "",
			View.parse(get(request, "View", 32)), get(request, "Search", 128), Sort.parse(get(request, "Sort", 32)));
	}

	/** Buttons send a POST, whose URI has the filter, too. */
	private static String get(HTTPRequest request, String name, int maxLength) {
		final String parameter = request.getParam(name);
		if(parameter.length() == 0)
			return request.getPartAsStringFailsafe(name, maxLength);
		return parameter.length() <= maxLength ? parameter : parameter.substring(0, maxLength);
	}

	BoardFilter withLanguage(String language) {
		return new BoardFilter(language, mView, mText, mSort);
	}

	BoardFilter withView(View view) {
		return new BoardFilter(mLanguage, view, mText, mSort);
	}

	BoardFilter withSort(Sort sort) {
		return new BoardFilter(mLanguage, mView, mText, sort);
	}

	boolean isActive() {
		return !mLanguage.isEmpty() || mView != View.WithMessages || !mText.isEmpty();
	}

	boolean matchesLanguage(BoardListEntry board) {
		return mLanguage.isEmpty() || mLanguage.equals(board.mLanguage);
	}

	boolean matchesView(BoardListEntry board) {
		switch(mView) {
			case WithMessages:
				return board.mMessageCount > 0;
			case Subscribed:
				return board.mIsSubscribed;
			case New:
				return board.mFirstSeen.getTime() >= CurrentTimeUTC.getInMillis() - TimeUnit.DAYS.toMillis(NEW_DAYS);
			default:
				return true;
		}
	}

	boolean matchesText(BoardListEntry board) {
		final String text = (board.mName + ' ' + (board.mDescription != null ? board.mDescription : "")).toLowerCase(Locale.ROOT);
		for(String word : mText.toLowerCase(Locale.ROOT).split("\\s+")) {
			if(!text.contains(word))
				return false;
		}
		return true;
	}

	/** Most messages or latest message first. Boards which are equal in this are sorted by name. */
	Comparator<BoardListEntry> getComparator() {
		final Comparator<BoardListEntry> byName = Comparator.comparing(board -> board.mName);
		switch(mSort) {
			case Messages:
				return Comparator.<BoardListEntry>comparingInt(board -> board.mMessageCount).reversed().thenComparing(byName);
			case Latest:
				return Comparator.<BoardListEntry>comparingLong(board -> board.mLatestMessage != null ? board.mLatestMessage.getTime() : Long.MIN_VALUE)
					.reversed().thenComparing(byName);
			default:
				// The boards of a hierarchy are together
				return Comparator.<BoardListEntry, String>comparing(board -> board.mLanguage).thenComparing(byName);
		}
	}

	String getURI() {
		final StringBuilder uri = new StringBuilder(SelectBoardsPage.getURI());
		char separator = '?';
		if(!mLanguage.isEmpty()) {
			uri.append(separator).append("BoardLanguage=").append(encode(mLanguage));
			separator = '&';
		}
		if(mView != View.WithMessages) {
			uri.append(separator).append("View=").append(mView);
			separator = '&';
		}
		if(!mText.isEmpty()) {
			uri.append(separator).append("Search=").append(encode(mText));
			separator = '&';
		}
		if(mSort != Sort.Name)
			uri.append(separator).append("Sort=").append(mSort);
		return uri.toString();
	}

	private static String encode(String value) {
		try {
			return URLEncoder.encode(value, "UTF-8");
		} catch(UnsupportedEncodingException e) {
			throw new Error(e);
		}
	}

}
