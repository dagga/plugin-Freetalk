/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * Shows the boards to which the logged-in {@link OwnIdentity} has subscribed to.
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class BoardsPage extends WebPageImpl {

	/** Longer subjects of the latest messages are cut: The list shows many boards. */
	private static final int MAX_SUBJECT_LENGTH = 70;

	public BoardsPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);
	}

	@Override public final void make() throws RedirectException {
		if(mOwnIdentity == null)
			throw new RedirectException(logIn);

		makeBreadcrumbs();
		makeBoardsList();
	}

	private void makeBoardsList() {
		final HTMLNode boardsBox = addContentBox(l10n().getString("BoardsPage.BoardList.Header"));
		addBoards(boardsBox, mFreetalk.getMessageManager(), mOwnIdentity, l10n());
		addSelectBoardsButton(boardsBox, l10n());
	}

	/** Adds the button to the page on which the user chooses the boards. */
	static void addSelectBoardsButton(HTMLNode parent, BaseL10n l10n) {
		// GET: It only shows a page, so it needs no form password.
		final HTMLNode form = parent.addChild("div", "class", "button-row").addChild("form", new String[] { "action", "method" },
			new String[] { SelectBoardsPage.getURI(), "get" });
		form.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n.getString("BoardsPage.SelectBoardsButton") });
	}

	/** Adds the list of the boards to which the given identity has subscribed, or a link to choose some if there are none. */
	static void addBoards(HTMLNode parent, MessageManager messageManager, OwnIdentity viewer, BaseL10n l10n) {
		HTMLNode body = null;

		synchronized(messageManager) {
			// Sorted by name, so the boards of a hierarchy such as "eng.*" are together. They have no headings like on the SelectBoardsPage:
			// Most users have few boards, there would be almost as many headings as boards.
			for(final SubscribedBoard board : messageManager.subscribedBoardIteratorSortedByName(viewer)) {
				if(body == null)
					body = addTable(parent, l10n);
				addBoardRow(body, board, viewer, l10n);
			}
		}

		if(body == null) {
			l10n.addL10nSubstitution(parent.addChild("p"), "BoardsPage.NoBoardSubscribed", new String[] { "link" },
				new HTMLNode[] { HTMLNode.link(SelectBoardsPage.getURI()) });
		}
	}

	/** @return The body of the table. */
	private static HTMLNode addTable(HTMLNode parent, BaseL10n l10n) {
		final HTMLNode table = parent.addChild("table", new String[] { "class", "aria-label" },
			new String[] { "list-table", l10n.getString("BoardsPage.BoardList.Header") });
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n.getString("BoardsPage.BoardTableHeader.Name"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardsPage.BoardTableHeader.Messages"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardsPage.BoardTableHeader.UnreadMessages"));
		header.addChild("th", "class", "latest-cell", l10n.getString("BoardsPage.BoardTableHeader.LatestMessage"));
		return table.addChild("tbody");
	}

	private static void addBoardRow(HTMLNode body, SubscribedBoard board, OwnIdentity viewer, BaseL10n l10n) {
		final int unreadCount = board.getUnreadMessageCount();
		final HTMLNode row = body.addChild("tr");

		final HTMLNode nameCell = row.addChild("td", "class", "main-cell");
		if(unreadCount > 0) {
			addUnreadMarker(nameCell, l10n);
			nameCell.addChild("#", " ");
		}
		nameCell.addChild("a", new String[] { "class", "href" }, new String[] { unreadCount > 0 ? "name unread" : "name", BoardPage.getURI(board) },
			board.getName());
		final String description = board.getDescription(viewer);
		if(description != null && !description.isEmpty())
			nameCell.addChild("div", "class", "secondary", description);

		setColumnLabel(row.addChild("td", "class", "number-cell", Integer.toString(board.messageCount())),
			l10n.getString("BoardsPage.BoardTableHeader.Messages"));

		final HTMLNode unreadCell = setColumnLabel(row.addChild("td", "class", "number-cell"),
			l10n.getString("BoardsPage.BoardTableHeader.UnreadMessages"));
		if(unreadCount > 0) {
			// Screen readers can list the links of a page: The number alone would say nothing there
			final String text = l10n.getString("BoardsPage.BoardTable.UnreadLink", new String[] { "count", "boardname" },
				new String[] { Integer.toString(unreadCount), board.getName() });
			unreadCell.addChild("a", new String[] { "class", "href", "aria-label", "title" },
				new String[] { "unread", BoardPage.getFirstUnreadURI(board.getName()), text, text }, Integer.toString(unreadCount));
		} else
			unreadCell.addChild("#", "0");

		addLatestMessage(setColumnLabel(row.addChild("td", "class", "latest-cell"), l10n.getString("BoardsPage.BoardTableHeader.LatestMessage")),
			board, l10n);
	}

	/** Adds the date, and below it the subject and the author of the latest message. */
	private static void addLatestMessage(HTMLNode cell, SubscribedBoard board, BaseL10n l10n) {
		try {
			final BoardMessageLink link = board.getLatestMessage();
			final Message message = link.getMessage();
			final String subject = message.getTitle();

			addDate(cell, link.getMessageDate());
			final HTMLNode div = cell.addChild("div");
			div.addChild("a", new String[] { "class", "href", "title" }, new String[] { link.wasRead() ? "subject" : "subject unread",
				ThreadPage.getURI(board.getName(), link.getThreadID(), link.getMessageID()).toString(), subject },
				maxLength(subject, MAX_SUBJECT_LENGTH));
			// This does not lock the identity manager, which must not be locked after the message manager.
			div.addChild("#", " ");
			div.addChild("span", "class", "secondary",
				l10n.getString("BoardsPage.BoardTable.Author", "author", message.getAuthor().getShortestUniqueName()));
		} catch(NoSuchMessageException e) {
			cell.addChild("#", "\u2013");
		}
	}

	private void makeBreadcrumbs() {
		BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		Welcome.addBreadcrumb(trail);
		BoardsPage.addBreadcrumb(trail);
		mContentNode.addChild(trail.getHTMLNode());
	}

	public static void addBreadcrumb(BreadcrumbTrail trail) {
		trail.addBreadcrumbInfo(trail.getL10n().getString("Breadcrumb.Boards"), Freetalk.PLUGIN_URI + "/SubscribedBoards");
	}
}
