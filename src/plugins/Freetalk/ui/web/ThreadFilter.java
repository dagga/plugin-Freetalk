/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import freenet.support.api.HTTPRequest;

/** Which threads of a board {@link BoardPage} shows. It is in the URI of the page, so it can be bookmarked and is kept by the buttons. */
final class ThreadFilter {

	enum View {
		All,
		/** The threads which contain an unread message. */
		Unread;

		static View parse(String name) {
			for(View view : values()) {
				if(view.name().equals(name))
					return view;
			}
			return All;
		}
	}

	final String mBoardName;
	final View mView;

	ThreadFilter(String boardName, View view) {
		mBoardName = boardName;
		mView = view;
	}

	/** The URI to which the buttons send their POST has the filter, too. */
	static ThreadFilter parse(String boardName, HTTPRequest request) {
		return new ThreadFilter(boardName, View.parse(request.getParam("View")));
	}

	ThreadFilter withView(View view) {
		return new ThreadFilter(mBoardName, view);
	}

	String getURI() {
		final StringBuilder uri = new StringBuilder(BoardPage.getURI(mBoardName));
		if(mView != View.All)
			uri.append("&View=").append(mView);
		return uri.toString();
	}

}
