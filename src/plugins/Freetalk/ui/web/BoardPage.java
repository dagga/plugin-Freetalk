/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardThreadLink;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotInTrustTreeException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

/**
 * Displays the content messages of a subscribed board.
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class BoardPage extends WebPageImpl {

	/** The number of threads on a page of the list. */
	static final int PAGE_SIZE = 50;

	private final SubscribedBoard mBoard;
	private final ThreadFilter mFilter;
    private final boolean mMarkAllThreadsAsRead;
    private final boolean mMarkAllThreadsAsUnread;
	
	public BoardPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) throws NoSuchBoardException {
		super(myWebInterface, viewer, request, _baseL10n);
		mBoard = mFreetalk.getMessageManager().getSubscription(viewer, request.getParam("name"));
		mFilter = ThreadFilter.parse(mBoard.getName(), request);
		mMarkAllThreadsAsRead = mRequest.isPartSet("MarkAllThreadsAsRead");
		mMarkAllThreadsAsUnread = mRequest.isPartSet("MarkAllThreadsAsUnread");
	}

	@Override public final void make() {
		makeBreadcrumbs();

		final HTMLNode threadsBox = addContentBox(l10n().getString("BoardPage.Threads.Header", "boardname" , mBoard.getName()));
		makeButtons(threadsBox);

		// TODO: We don't want to lock the identity manager here to make the displaying of the board FAST - it shouldn't wait until the lock
		// is available: Introduce a non-locking getIdentity() in the identity manager and use it - the locking one will cause deadlocks
		// if we do not lock the identity manager before the board.
		synchronized(mFreetalk.getIdentityManager()) {
		synchronized(mBoard) {
			// Independent of the filter
			if(mMarkAllThreadsAsRead) {
				for(BoardThreadLink thread : mBoard.getUnreadThreads())
					thread.markThreadAndRepliesAsReadAndCommit();
			} else if(mMarkAllThreadsAsUnread) {
				for(BoardThreadLink thread : mBoard.getThreads())
					thread.markThreadAndRepliesAsUnreadAndCommit();
			}

			final ObjectSet<BoardThreadLink> allThreads = mBoard.getThreads();
			final ObjectSet<BoardThreadLink> unreadThreads = mBoard.getUnreadThreads();
			HTMLNode unreadLink = null;
			if(!allThreads.isEmpty())
				unreadLink = addFilter(threadsBox, l10n(), mFilter, allThreads.size(), unreadThreads.size());

			final ObjectSet<BoardThreadLink> threads = mFilter.mView == ThreadFilter.View.Unread ? unreadThreads : allThreads;
			if(!threads.isEmpty()) {
				final int pageCount = PageLinks.getPageCount(threads.size(), PAGE_SIZE);
				final int page = Math.min(mFilter.mPage, pageCount);
				// Only the threads of the page are read from the database
				final List<BoardThreadLink> threadsOfPage = new ArrayList<BoardThreadLink>(PAGE_SIZE);
				for(int i = (page - 1) * PAGE_SIZE; i < threads.size() && threadsOfPage.size() < PAGE_SIZE; ++i)
					threadsOfPage.add(threads.get(i));

				PageLinks.add(threadsBox, l10n(), page, pageCount, number -> mFilter.withPage(number).getURI());
				final boolean hasUnread = makeThreadsTable(threadsBox, threadsOfPage);
				PageLinks.add(threadsBox, l10n(), page, pageCount, number -> mFilter.withPage(number).getURI());

				// Old links to the first unread thread do not know on which page it is
				if(!hasUnread && !unreadThreads.isEmpty())
					unreadLink.addAttribute("id", "FirstUnreadThread");
			} else
				threadsBox.addChild("p", l10n().getString(allThreads.isEmpty() ? "BoardPage.NoThreads" : "BoardPage.NoUnreadThreads"));
		}
		}

		threadsBox.addChild("p", "class", "secondary").addChild("a", "href", NotFetchedMessagesPage.getURI(mBoard),
			l10n().getString("BoardPage.ShowNotFetchedMessagesButton"));
	}

	private void makeButtons(HTMLNode parent) {
		final HTMLNode buttonRow = parent.addChild("div", "class", "button-row");

		final HTMLNode newThreadForm = addFormChild(buttonRow.addChild("div", "class", "new-thread-button"), Freetalk.PLUGIN_URI + "/NewThread",
			"NewThreadPage");
		newThreadForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "BoardName", mBoard.getName() });
		newThreadForm.addChild("input", new String[] { "type", "name", "value" },
			new String[] { "submit", "submit", l10n().getString("BoardPage.CreateNewThreadButton") });

		addMarkAllButton(buttonRow, "MarkAllThreadsAsRead");
		addMarkAllButton(buttonRow, "MarkAllThreadsAsUnread");
	}

	private void addMarkAllButton(HTMLNode buttonRow, String action) {
		final HTMLNode form = addFormChild(buttonRow.addChild("div", "class", "button-row-button"), mFilter.getURI(), "BoardPage");
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "name", mBoard.getName() });
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", action, "true" });
		form.addChild("input", new String[] { "type", "name", "value" },
			new String[] { "submit", "submit", l10n().getString("BoardPage." + action + "Button") });
	}

	/** @return The link to the unread threads. */
	static HTMLNode addFilter(HTMLNode parent, BaseL10n l10n, ThreadFilter filter, int threadCount, int unreadThreadCount) {
		final HTMLNode views = addFilterLinks(parent, l10n.getString("BoardPage.View"));
		HTMLNode link = null;
		for(ThreadFilter.View view : ThreadFilter.View.values()) {
			link = addFilterLink(views, l10n.getString("BoardPage.View." + view) + " (" + (view == ThreadFilter.View.All ? threadCount : unreadThreadCount) + ")",
				filter.withView(view).getURI(), view == filter.mView);
		}
		return link;
	}

	/**
	 * Must be called while synchronized on the identity manager and the board.
	 *
	 * @return True if one of the threads is unread.
	 */
	private boolean makeThreadsTable(HTMLNode parent, Iterable<BoardThreadLink> threads) {
		final HTMLNode body = addThreadsTable(parent, l10n());
		boolean firstUnread = true;

		for(BoardThreadLink thread : threads) {
			// The flag of the thread tells whether the replies need to be counted
			int unreadCount = 0;
			if(!thread.wasThreadRead())
				unreadCount = (thread.wasRead() ? 0 : 1) + mBoard.threadUnreadReplyCount(thread.getThreadID());

			final HTMLNode row = addThreadRow(body, l10n(), ThreadPage.getURI(mBoard, thread), ThreadPage.getFirstUnreadURI(mBoard, thread),
				thread.getMessageTitle(), getAuthorAndTrust(thread), mBoard.threadReplyCount(thread.getThreadID()), unreadCount,
				thread.getLastReplyDate());

			if(firstUnread && unreadCount > 0) {
				row.addAttribute("id", "FirstUnreadThread");
				firstUnread = false;
			}
		}
		return !firstUnread;
	}

	/** @return The name of the author and the trust in them, each of them is "?" if it is not known. */
	private String[] getAuthorAndTrust(BoardThreadLink thread) {
		// TODO: The author in the thread link is guessed from the ID if the thread was not downloaded...
		// we should display a warning that the fact "the original thread was written by X" might not be true because
		// thread-IDs can be spoofed - dunno how to do that in the table, maybe with colors?
		// TODO: Use a colored "unknown" if the author/score is unknown
		// TODO: Use a special color if author == yourself
		String name = "?"; // TODO: l10n
		String trust = "?";

		try {
			final Identity author = mFreetalk.getIdentityManager().getIdentity(thread.getAuthorID());
			name = author.getShortestUniqueName();

			// TODO: Get rid of the cast somehow, we should maybe call this WoTBoardPage :|
			final int score = ((WoTOwnIdentity)mOwnIdentity).getScoreFor((WoTIdentity)author);
			trust = score == Integer.MAX_VALUE ? l10n().getString("Common.WebOfTrust.Score.Infinite") : Integer.toString(score);
		} catch(NoSuchIdentityException e) {
		} catch(NotInTrustTreeException e) {
			trust = l10n().getString("Common.WebOfTrust.ScoreNull");
		} catch(NotFetchedFromWoTYetException e) {
			// Shown as "?": Being fetched in the background, it must not be fetched while holding the locks.
		} catch(Exception e) {
			Logger.error(this, "getScoreFor() failed", e);
		}
		return new String[] { name, trust };
	}

	/** @return The body of the table, for {@link #addThreadRow}. */
	static HTMLNode addThreadsTable(HTMLNode parent, BaseL10n l10n) {
		final HTMLNode table = parent.addChild("table", "class", "list-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n.getString("BoardPage.ThreadTableHeader.Title"));
		header.addChild("th", "class", "author-cell", l10n.getString("BoardPage.ThreadTableHeader.Author"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardPage.ThreadTableHeader.Trust"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardPage.ThreadTableHeader.Replies"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardPage.ThreadTableHeader.Unread"));
		header.addChild("th", "class", "date-cell", l10n.getString("BoardPage.ThreadTableHeader.Date"));
		return table.addChild("tbody");
	}

	/**
	 * @param authorAndTrust See {@link #getAuthorAndTrust(BoardThreadLink)}.
	 * @param unreadCount The number of unread messages, including the first message of the thread.
	 */
	static HTMLNode addThreadRow(HTMLNode body, BaseL10n l10n, String uri, String firstUnreadURI, String title, String[] authorAndTrust,
			int replyCount, int unreadCount, Date latestDate) {
		final HTMLNode row = body.addChild("tr", "class", "thread-row");

		final HTMLNode titleCell = row.addChild("td", "class", "main-cell");
		if(unreadCount > 0) {
			final String text = l10n.getString("BoardPage.ThreadTableHeader.GoToFirstUnreadMessage");
			final HTMLNode marker = addUnreadMarker(titleCell.addChild("a", new String[] { "class", "href" },
				new String[] { "first-unread", firstUnreadURI }), l10n);
			marker.addAttribute("title", text);
			marker.addAttribute("aria-label", text);
			titleCell.addChild("#", " ");
		}
		titleCell.addChild("a", new String[] { "class", "href" }, new String[] { unreadCount > 0 ? "name unread" : "name", uri }, title);

		setColumnLabel(row.addChild("td", "class", "author-cell", authorAndTrust[0]), l10n.getString("BoardPage.ThreadTableHeader.Author"));
		setColumnLabel(row.addChild("td", "class", "number-cell author-score", authorAndTrust[1]),
			l10n.getString("BoardPage.ThreadTableHeader.Trust"));
		setColumnLabel(row.addChild("td", "class", "number-cell", Integer.toString(replyCount)),
			l10n.getString("BoardPage.ThreadTableHeader.Replies"));
		setColumnLabel(row.addChild("td", "class", unreadCount > 0 ? "number-cell unread" : "number-cell", Integer.toString(unreadCount)),
			l10n.getString("BoardPage.ThreadTableHeader.Unread"));
		addDate(setColumnLabel(row.addChild("td", "class", "date-cell"), l10n.getString("BoardPage.ThreadTableHeader.Date")), latestDate);
		return row;
	}

	private void makeBreadcrumbs() {
		BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		Welcome.addBreadcrumb(trail);
		BoardsPage.addBreadcrumb(trail);
		BoardPage.addBreadcrumb(trail, mBoard);
		mContentNode.addChild(trail.getHTMLNode());
	}

	public static void addBreadcrumb(BreadcrumbTrail trail, Board board) {
		trail.addBreadcrumbInfo(board.getName(), getURI(board));
	}
	
	public static void addBreadcrumb(BreadcrumbTrail trail, String boardName) {
		trail.addBreadcrumbInfo(boardName, getURI(boardName));
	}
	
	public static String getURI(Board board) {
		return getURI(board.getName());
	}
	
	public static String getURI(String boardName) {
		return Freetalk.PLUGIN_URI + "/showBoard?name=" + boardName;
	}
	
	public static String getFirstUnreadURI(String boardName) {
		// The first unread thread may be on any page of the list of all threads
		return new ThreadFilter(boardName, ThreadFilter.View.Unread, 1).getURI() + "#FirstUnreadThread";
	}
}
