/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageStatistics;
import freenet.support.api.HTTPRequest;

/** Which of the known identities {@link IdentityEditor} shows, and in which order. It is in the URI of the page, so it can be bookmarked. */
final class IdentityFilter {

	/** An identity as the page shows it. */
	static final class Entry {
		final String mID;
		final String mNickname;
		final int mMessageCount;
		/** Null if there is no message. */
		final Date mLatestMessage;

		/** @param messages Null if there are none. */
		Entry(String id, String nickname, MessageStatistics.Author messages) {
			mID = id;
			mNickname = nickname;
			mMessageCount = messages != null ? messages.getMessageCount() : 0;
			mLatestMessage = messages != null ? messages.getLatestMessage() : null;
		}
	}

	enum View {
		/** The default: Most of the thousands of identities never wrote a message which this node has. */
		WithMessages,
		All
	}

	enum Sort {
		/** The default */
		Latest,
		Messages,
		Name
	}

	final View mView;
	final Sort mSort;
	/** The user searches for it in the nickname and the ID. Empty for all. */
	final String mText;
	/** The number of the page of the list, the first is 1. May be larger than the last page. */
	final int mPage;

	IdentityFilter(View view, Sort sort, String text, int page) {
		mView = view;
		mSort = sort;
		mText = text.trim();
		mPage = page;
	}

	static IdentityFilter parse(HTTPRequest request) {
		final String text = request.getParam("Search");
		return new IdentityFilter(parse(View.values(), request.getParam("View")), parse(Sort.values(), request.getParam("Sort")),
			text.length() <= 128 ? text : text.substring(0, 128), PageLinks.parse(request.getParam("Page")));
	}

	/** @return The value with the given name, or the first one, which is the default. */
	private static <T extends Enum<T>> T parse(T[] values, String name) {
		for(T value : values) {
			if(value.name().equals(name))
				return value;
		}
		return values[0];
	}

	/** Like the other ones, starts at the first page: The other list has other pages. */
	IdentityFilter withView(View view) {
		return new IdentityFilter(view, mSort, mText, 1);
	}

	IdentityFilter withSort(Sort sort) {
		return new IdentityFilter(mView, sort, mText, 1);
	}

	IdentityFilter withPage(int page) {
		return new IdentityFilter(mView, mSort, mText, page);
	}

	boolean matchesView(Entry identity) {
		return mView == View.All || identity.mMessageCount > 0;
	}

	/** @return True if each word is in the nickname or the ID. */
	boolean matchesText(Entry identity) {
		final String text = (identity.mNickname + '@' + identity.mID).toLowerCase(Locale.ROOT);
		for(String word : mText.toLowerCase(Locale.ROOT).split("\\s+")) {
			if(!text.contains(word))
				return false;
		}
		return true;
	}

	/** Never says that two identities are equal: Else one could be on two pages, and another one on none. */
	Comparator<Entry> getComparator() {
		final Comparator<Entry> byName = Comparator.<Entry, String>comparing(identity -> identity.mNickname, String.CASE_INSENSITIVE_ORDER)
			.thenComparing(identity -> identity.mID);
		switch(mSort) {
			case Messages:
				return Comparator.<Entry>comparingInt(identity -> identity.mMessageCount).reversed().thenComparing(byName);
			case Latest:
				return Comparator.<Entry>comparingLong(identity -> identity.mLatestMessage != null ? identity.mLatestMessage.getTime() : Long.MIN_VALUE)
					.reversed().thenComparing(byName);
			default:
				return byName;
		}
	}

	String getURI() {
		final StringBuilder uri = new StringBuilder();
		if(mView != View.WithMessages)
			uri.append("&View=").append(mView);
		if(!mText.isEmpty()) {
			try {
				uri.append("&Search=").append(URLEncoder.encode(mText, "UTF-8"));
			} catch(UnsupportedEncodingException e) {
				throw new Error(e);
			}
		}
		if(mSort != Sort.Latest)
			uri.append("&Sort=").append(mSort);
		if(mPage != 1)
			uri.append("&Page=").append(mPage);
		return Freetalk.PLUGIN_URI + "/identities" + (uri.length() > 0 ? "?" + uri.substring(1) : "");
	}

}
