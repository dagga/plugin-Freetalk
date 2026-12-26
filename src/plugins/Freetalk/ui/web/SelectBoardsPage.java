package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

/**
 * Shows a list of all known boards and allows the user to subscribe to them or unsubscribe from subscribed boards. 
 * 
 * @author xor (xor@freenetproject.org)
 */
public class SelectBoardsPage extends WebPageImpl {

	public SelectBoardsPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);
	}

	@Override public void make() throws RedirectException {
		if(mOwnIdentity == null) {
			throw new RedirectException(logIn);
		}

		makeBreadcrumbs();
		
		boolean subscribe = mRequest.isPartSet("Subscribe");
		boolean unsubscribe = mRequest.isPartSet("Unsubscribe");
		
		if((subscribe ^ unsubscribe) && mRequest.getMethod().equals("POST")) {
			String boardName = mRequest.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH);
		
			try {
				MessageManager messageManager = mFreetalk.getMessageManager();
				
				if(subscribe) {
					SubscribedBoard board = messageManager.subscribeToBoard(mOwnIdentity, boardName);

					HTMLNode successBox = addContentBox(l10n().getString("SelectBoardsPage.SubscriptionSucceededBox.Header"));
	                l10n().addL10nSubstitution(
	                        successBox.addChild("div"), 
	                        "SelectBoardsPage.SubscriptionSucceededBox.Text",
	                        new String[] { "link", "boardname" }, 
	                        new HTMLNode[] { HTMLNode.link(BoardPage.getURI(board)), HTMLNode.text(board.getName()) });
				}
				else if(unsubscribe) {
					messageManager.unsubscribeFromBoard(mOwnIdentity, boardName);
					
                    HTMLNode successBox = addContentBox(l10n().getString("SelectBoardsPage.UnsubscriptionSucceededBox.Header"));
                    l10n().addL10nSubstitution(
                        successBox.addChild("div"), 
                        "SelectBoardsPage.UnsubscriptionSucceededBox.Text",
                        new String[] { "boardname" }, 
                        new HTMLNode[] { HTMLNode.text(boardName) });
				}	
			} catch(Exception e) {
				HTMLNode alertBox = addAlertBox(subscribe ? l10n().getString("SelectBoardsPage.SubscribeFailed") : l10n().getString("SelectBoardsPage.UnsubscribeFailed"));
				alertBox.addChild("div", e.getMessage());
				
				Logger.error(this, subscribe ? "subscribe failed" : "unsubscribe failed", e);
			}
		}
		
		makeBoardsList();
	}
	
	private void makeBoardsList() {
		HTMLNode boardsBox = addContentBox(l10n().getString("SelectBoardsPage.SelectBoardsBox.Header"));
		boardsBox = boardsBox.addChild("div", "class", "select-boards");

		final BoardFilter filter = BoardFilter.parse(mRequest);
		final MessageManager messageManager = mFreetalk.getMessageManager();

		synchronized(messageManager) {
			final Map<String, SubscribedBoard> subscriptions = new HashMap<String, SubscribedBoard>();
			for(final SubscribedBoard board : messageManager.subscribedBoardIteratorSortedByName(mOwnIdentity))
				subscriptions.put(board.getName(), board);

			int totalCount = 0;
			// Sorted by the first part of the name of the boards, which is the language: "deu", "eng", ...
			final SortedMap<String, List<Board>> hierarchies = new TreeMap<String, List<Board>>();
			for(final Board board : messageManager.boardIteratorSortedByName()) {
				++totalCount;
				if(!filter.matchesExceptLanguage(board.getName(), board.getDescription(mOwnIdentity), board.getFirstSeenDate(),
						subscriptions.containsKey(board.getName())))
					continue;

				final String language = board.getLanguage().id;
				List<Board> boards = hierarchies.get(language);
				if(boards == null)
					hierarchies.put(language, boards = new ArrayList<Board>());
				boards.add(board);
			}

			makeFilter(boardsBox, filter, hierarchies, subscriptions.size());

			if(!filter.mLanguage.isEmpty())
				hierarchies.keySet().retainAll(Collections.singleton(filter.mLanguage));

			if(!hierarchies.isEmpty())
				makeBoardsTable(boardsBox, filter, hierarchies, subscriptions);
			else if(totalCount > 0)
				boardsBox.addChild("p", l10n().getString("SelectBoardsPage.NoMatch"));
		}

		boardsBox.addChild("p", "class", "secondary", l10n().getString("SelectBoardsPage.SelectBoardsBox.Text"));

		final HTMLNode buttonRow = boardsBox.addChild("div", "class", "button-row");
		addButton(buttonRow, Freetalk.PLUGIN_URI + "/NewBoard", "NewBoardPage", "SelectBoardsPage.NewBoardButton");
		addButton(buttonRow, Freetalk.PLUGIN_URI + "/DeleteEmptyBoards", "DeleteEmptyBoards",
			"SelectBoardsPage.SelectBoardsBox.DeleteEmptyBoardsButton");
	}

	private void addButton(HTMLNode buttonRow, String uri, String formName, String l10nKey) {
		final HTMLNode form = addFormChild(buttonRow.addChild("div", "class", "button-row-button"), uri, formName);
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit", l10n().getString(l10nKey)});
	}

	/** Search, which boards to show, and the languages: only those which have boards, not all of the world. */
	private void makeFilter(HTMLNode parent, BoardFilter filter, SortedMap<String, List<Board>> hierarchies, int subscriptionCount) {
		// GET, so the result can be bookmarked. It does not change anything, so it needs no form password.
		final HTMLNode form = parent.addChild("form", new String[] { "class", "action", "method", "role" },
			new String[] { "filter", getURI(), "get", "search" });
		if(!filter.mLanguage.isEmpty())
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "BoardLanguage", filter.mLanguage });
		if(filter.mView != BoardFilter.View.All)
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "View", filter.mView.name() });
		form.addChild("label", "for", "Search", l10n().getString("SelectBoardsPage.Search") + " ");
		form.addChild("input", new String[] { "type", "name", "id", "size", "maxlength", "value" },
			new String[] { "text", "Search", "Search", "30", "128", filter.mText });
		form.addChild("#", " ");
		form.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n().getString("SelectBoardsPage.SearchButton") });
		if(filter.isActive()) {
			form.addChild("#", " ");
			form.addChild("a", "href", getURI(), l10n().getString("SelectBoardsPage.ShowAll"));
		}

		final HTMLNode views = addFilterLinks(parent, "SelectBoardsPage.View");
		for(BoardFilter.View view : BoardFilter.View.values()) {
			String text = l10n().getString("SelectBoardsPage.View." + view);
			if(view == BoardFilter.View.Subscribed)
				text += " (" + subscriptionCount + ")";
			addFilterLink(views, text, filter.withView(view).getURI(), view == filter.mView);
		}

		int count = 0;
		for(List<Board> boards : hierarchies.values())
			count += boards.size();
		final HTMLNode languages = addFilterLinks(parent, "SelectBoardsPage.Language");
		addFilterLink(languages, l10n().getString("SelectBoardsPage.AllLanguages") + " (" + count + ")", filter.withLanguage("").getURI(),
			filter.mLanguage.isEmpty());
		final LanguageNames names = new LanguageNames(l10n());
		for(Map.Entry<String, List<Board>> hierarchy : hierarchies.entrySet()) {
			final String language = hierarchy.getKey();
			addFilterLink(languages, names.get(Board.getAllowedLanguages().get(language)) + " (" + hierarchy.getValue().size() + ")",
				filter.withLanguage(language).getURI(), language.equals(filter.mLanguage));
		}
	}

	private HTMLNode addFilterLinks(HTMLNode parent, String l10nKey) {
		final String label = l10n().getString(l10nKey);
		final HTMLNode links = parent.addChild("div", new String[] { "class", "role", "aria-label" }, new String[] { "filter-links", "group", label });
		links.addChild("span", "class", "filter-label", label);
		return links;
	}

	private static void addFilterLink(HTMLNode links, String text, String uri, boolean isCurrent) {
		links.addChild("#", " ");
		final HTMLNode link = links.addChild("a", "href", uri, text);
		if(isCurrent)
			link.addAttribute("aria-current", "true");
	}

	/** Like the list of newsgroups of a newsreader: Each hierarchy has its own heading. */
	private void makeBoardsTable(HTMLNode parent, BoardFilter filter, SortedMap<String, List<Board>> hierarchies,
			Map<String, SubscribedBoard> subscriptions) {
		final String messagesHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.Messages");
		final String latestHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.LatestMessage");

		final HTMLNode table = parent.addChild("table", "class", "list-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n().getString("SelectBoardsPage.BoardTableHeader.Name"));
		header.addChild("th", "class", "number-cell", messagesHeader);
		header.addChild("th", "class", "date-cell", latestHeader);
		header.addChild("th", "class", "action-cell", l10n().getString("SelectBoardsPage.BoardTableHeader.Subscribe"));

		final LanguageNames names = new LanguageNames(l10n());
		for(Map.Entry<String, List<Board>> hierarchy : hierarchies.entrySet()) {
			final HTMLNode body = table.addChild("tbody");
			body.addChild("tr", "class", "group-row").addChild("th", new String[] { "colspan", "scope" }, new String[] { "4", "rowgroup" },
				hierarchy.getKey() + ".* \u2013 " + names.get(Board.getAllowedLanguages().get(hierarchy.getKey())));

			for(Board board : hierarchy.getValue())
				addBoardRow(body, filter, board, subscriptions.get(board.getName()), messagesHeader, latestHeader);
		}
	}

	/** @param subscription Null if the board is not subscribed. */
	private void addBoardRow(HTMLNode body, BoardFilter filter, Board board, SubscribedBoard subscription, String messagesHeader, String latestHeader) {
		final HTMLNode row = body.addChild("tr", "id", board.getName());

		final HTMLNode nameCell = row.addChild("td", "class", "main-cell");
		if(subscription != null && subscription.getUnreadMessageCount() > 0) {
			addUnreadMarker(nameCell, l10n());
			nameCell.addChild("#", " ");
		}
		nameCell.addChild("a", new String[] { "class", "href", "title" }, new String[] { subscription != null ? "name subscribed" : "name",
			subscription != null ? BoardPage.getURI(board) : NotFetchedMessagesPage.getURI(board),
			l10n().getString("SelectBoardsPage.BoardTableHeader.FirstSeen") + ": " + formatDate(board.getFirstSeenDate()) }, board.getName());
		final String description = board.getDescription(mOwnIdentity);
		if(description != null && !description.isEmpty())
			nameCell.addChild("div", "class", "secondary", description);

		final HTMLNode messagesCell = setColumnLabel(row.addChild("td", "class", "number-cell"), messagesHeader);
		final HTMLNode latestCell = setColumnLabel(row.addChild("td", "class", "date-cell"), latestHeader);
		if(subscription != null) {
			messagesCell.addChild("#", Integer.toString(subscription.messageCount()));
			try {
				addDate(latestCell, subscription.getLatestMessage().getMessageDate());
			} catch(NoSuchMessageException e) {
				latestCell.addChild("#", "\u2013");
			}
		} else {
			// The messages of the board are not downloaded, only the message lists tell about them.
			final MessageManager.BoardEstimate estimate = mFreetalk.getMessageManager().estimateMessages(board);
			messagesCell.addChild("#", estimate.mAvailableCount > 0
				? l10n().getString("Common.EstimationPrefix") + " " + estimate.mAvailableCount : "0");
			final int lostCount = estimate.mKnownCount - estimate.mAvailableCount;
			if(lostCount > 0) {
				messagesCell.addChild("#", " ");
				messagesCell.addChild("span", "class", "secondary",
					l10n().getString("SelectBoardsPage.LostMessages", "count", Integer.toString(lostCount)));
			}
			if(estimate.mNewestDate != null)
				addDay(latestCell, estimate.mNewestDate);
			else
				latestCell.addChild("#", "\u2013");
		}

		final String action = subscription != null ? "Unsubscribe" : "Subscribe";
		final HTMLNode form = addFormChild(row.addChild("td", "class", "action-cell"), filter.getURI() + "#" + board.getName(), action);
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] { "hidden", "OwnIdentityID", mOwnIdentity.getID()});
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] { "hidden", "BoardName", board.getName()});
		// The label contains the name of the board for screen readers, which can list the buttons of a page
		final String text = l10n().getString("SelectBoardsPage.BoardTable." + action + "Button");
		form.addChild("input", new String[] {"type", "name", "value", "aria-label"}, new String[] { "submit", action, text, text + ": " + board.getName() });
	}

	private void makeBreadcrumbs() {
		BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		Welcome.addBreadcrumb(trail);
		BoardsPage.addBreadcrumb(trail);
		SelectBoardsPage.addBreadcrumb(trail);
		mContentNode.addChild(trail.getHTMLNode());
	}

	public static void addBreadcrumb(BreadcrumbTrail trail) {
		trail.addBreadcrumbInfo(trail.getL10n().getString("Breadcrumb.SelectBoards"), Freetalk.PLUGIN_URI + "/SelectBoards");
	}
	
	public static String getURI() {
		return Freetalk.PLUGIN_URI + "/SelectBoards";
	}
}
