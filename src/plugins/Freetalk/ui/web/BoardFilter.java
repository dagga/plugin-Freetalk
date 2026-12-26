/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import plugins.Freetalk.Board;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.support.api.HTTPRequest;

/** Which boards {@link SelectBoardsPage} shows. It is in the URI of the page, so it can be bookmarked and is kept by the buttons. */
final class BoardFilter {

	enum View {
		All,
		Subscribed,
		New;

		static View parse(String name) {
			for(View view : values()) {
				if(view.name().equals(name))
					return view;
			}
			return All;
		}
	}

	/** How long a board is new, in days since Freetalk found it. */
	static final int NEW_DAYS = 7;

	/** The first part of the name of the boards, for example "eng". Empty for all. */
	final String mLanguage;
	final View mView;
	/** The user searches for it in the names and descriptions. Empty for all. */
	final String mText;

	BoardFilter(String language, View view, String text) {
		mLanguage = language;
		mView = view;
		mText = text.trim();
	}

	static BoardFilter parse(HTTPRequest request) {
		final String language = get(request, "BoardLanguage", Board.MAX_BOARDNAME_TEXT_LENGTH);
		return new BoardFilter(Board.getAllowedLanguages().containsKey(language) ? language : "",
			View.parse(get(request, "View", 32)), get(request, "Search", 128));
	}

	/** Buttons send a POST, whose URI has the filter, too. */
	private static String get(HTTPRequest request, String name, int maxLength) {
		final String parameter = request.getParam(name);
		if(parameter.length() == 0)
			return request.getPartAsStringFailsafe(name, maxLength);
		return parameter.length() <= maxLength ? parameter : parameter.substring(0, maxLength);
	}

	BoardFilter withLanguage(String language) {
		return new BoardFilter(language, mView, mText);
	}

	BoardFilter withView(View view) {
		return new BoardFilter(mLanguage, view, mText);
	}

	boolean isActive() {
		return !mLanguage.isEmpty() || mView != View.All || !mText.isEmpty();
	}

	/** Without the language: The page shows how many boards each language has. */
	boolean matchesExceptLanguage(String name, String description, Date firstSeen, boolean isSubscribed) {
		if(mView == View.Subscribed && !isSubscribed)
			return false;
		if(mView == View.New && firstSeen.getTime() < CurrentTimeUTC.getInMillis() - TimeUnit.DAYS.toMillis(NEW_DAYS))
			return false;

		final String text = (name + ' ' + (description != null ? description : "")).toLowerCase(Locale.ROOT);
		for(String word : mText.toLowerCase(Locale.ROOT).split("\\s+")) {
			if(!text.contains(word))
				return false;
		}
		return true;
	}

	String getURI() {
		final StringBuilder uri = new StringBuilder(SelectBoardsPage.getURI());
		char separator = '?';
		if(!mLanguage.isEmpty()) {
			uri.append(separator).append("BoardLanguage=").append(encode(mLanguage));
			separator = '&';
		}
		if(mView != View.All) {
			uri.append(separator).append("View=").append(mView);
			separator = '&';
		}
		if(!mText.isEmpty())
			uri.append(separator).append("Search=").append(encode(mText));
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
