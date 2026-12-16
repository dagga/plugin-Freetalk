/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.text.DateFormat;

import plugins.Freetalk.Freetalk;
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
		HTMLNode boardsBox = addContentBox(l10n().getString("BoardsPage.BoardList.Header"));
		boardsBox = boardsBox.addChild("div", "class", "boards");

		// TODO: Use GET, not POST
		HTMLNode selectBoardsForm = addFormChild(boardsBox, SelectBoardsPage.getURI(), "SelectBoardsPage");
		selectBoardsForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit", l10n().getString("BoardsPage.SelectBoardsButton")});

		final String languageHeader = l10n().getString("BoardsPage.BoardTableHeader.Language");
		final String messagesHeader = l10n().getString("BoardsPage.BoardTableHeader.Messages");
		final String unreadHeader = l10n().getString("BoardsPage.BoardTableHeader.UnreadMessages");
		final String latestHeader = l10n().getString("BoardsPage.BoardTableHeader.LatestMessage");

		HTMLNode boardsTable = boardsBox.addChild("table", "class", "boards-table");
		HTMLNode row = boardsTable.addChild("thead").addChild("tr");
		row.addChild("th", languageHeader);
		row.addChild("th", l10n().getString("BoardsPage.BoardTableHeader.Name"));
		// row.addChild("th", l10n().getString("BoardsPage.BoardTableHeader.Description"));
		row.addChild("th", messagesHeader);
        row.addChild("th", unreadHeader);
		row.addChild("th", latestHeader);
		final HTMLNode boardsTableBody = boardsTable.addChild("tbody");
		
		final DateFormat dateFormat = DateFormat.getDateTimeInstance();
		
		int boardCount = 0;
		
		synchronized(mFreetalk.getMessageManager()) {
			for(final SubscribedBoard board : mFreetalk.getMessageManager().subscribedBoardIteratorSortedByName(mOwnIdentity)) { 
				++boardCount;
				
				final int unreadMessageCount = board.getUnreadMessageCount();
				
				row = boardsTableBody.addChild("tr");
				
				/* Language */
				setColumnLabel(row.addChild("td", "class", "language-cell", board.getLanguage().referenceName), languageHeader);

				/* Name */
				
				HTMLNode nameCell = row.addChild(unreadMessageCount>0 ? "th" : "td", "class", "name-cell");
				nameCell.addChild(new HTMLNode("a", "href", BoardPage.getURI(board), board.getName()));

				/* Description - disabled because it makes more sense on the SelectBoardsPage. TODO: Allow enabling in configuration. */
				// row.addChild("td", new String[] { "align" }, new String[] { "center" },  board.getDescription());

				/* Message count */
				setColumnLabel(row.addChild("td", "class", "message-count-cell", Integer.toString(board.messageCount())), messagesHeader);
				

				// Find latest message date
				BoardMessageLink latestMessage;
				String latestMessageDateString;
				
				try {
					latestMessage = board.getLatestMessage();
					latestMessageDateString = dateFormat.format(latestMessage.getMessageDate());
				} catch (NoSuchMessageException e) {
					latestMessage = null;
			        latestMessageDateString = "-";
				} 
				
				// TODO: This should always be a td, use a CSS class instead with font-weight:bold
				
			    /* Unread messages count, bold when there are unread messages & linked to first unread message then */
	            if(unreadMessageCount > 0)
	            	setColumnLabel(row.addChild("th", "class", "unread-count-cell"), unreadHeader)
	            		.addChild("a", "href", BoardPage.getFirstUnreadURI(board.getName()), Integer.toString(unreadMessageCount));
				else
					setColumnLabel(row.addChild("td", "class", "unread-count-0-cell", Integer.toString(unreadMessageCount)), unreadHeader);

			    /* Latest message date, bold when the latest message is unread */
				setColumnLabel(row.addChild((latestMessage == null || latestMessage.wasRead()) ? "td" : "th", "class", "latest-message-cell",
						latestMessageDateString), latestHeader);
			}
		}

		if(boardCount == 0) {
		final String[] l10nLinkSubstitutionInput = new String[] { "link" };
		// TODO: Create SelectBoardsPage.getURI with the code below... own identity can be removed, its stored in the session cookie
		final HTMLNode[] l10nLinkSubstitutionOutput = new HTMLNode[] { HTMLNode.link(SelectBoardsPage.getURI()) };
		HTMLNode aChild = boardsBox.addChild("p");
		
            l10n().addL10nSubstitution(aChild, "BoardsPage.NoBoardSubscribed", l10nLinkSubstitutionInput, l10nLinkSubstitutionOutput);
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
