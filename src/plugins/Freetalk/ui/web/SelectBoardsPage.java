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

		final List<BoardListEntry> allBoards = readBoards();
		BoardFilter filter = BoardFilter.parse(mRequest);
		// After the installation no message is known yet: The user must be able to choose boards nevertheless
		if(filter.mView == BoardFilter.View.WithMessages && !allBoards.stream().anyMatch(filter::matchesView))
			filter = filter.withView(BoardFilter.View.All);

		makeFilter(boardsBox, filter, allBoards);

		final List<BoardListEntry> boards = new ArrayList<BoardListEntry>();
		int hiddenCount = 0;
		for(BoardListEntry board : allBoards) {
			if(!filter.matchesText(board) || !filter.matchesLanguage(board))
				continue;
			if(filter.matchesView(board))
				boards.add(board);
			else
				++hiddenCount;
		}
		Collections.sort(boards, filter.getComparator());

		if(!boards.isEmpty())
			makeBoardsTable(boardsBox, filter, boards);
		else if(!allBoards.isEmpty())
			boardsBox.addChild("p", l10n().getString("SelectBoardsPage.NoMatch"));

		if(filter.mView == BoardFilter.View.WithMessages && hiddenCount > 0) {
			l10n().addL10nSubstitution(boardsBox.addChild("p"), "SelectBoardsPage.HiddenBoards", new String[] { "count", "link" },
				new HTMLNode[] { HTMLNode.text(hiddenCount), HTMLNode.link(filter.withView(BoardFilter.View.All).getURI()) });
		}

		boardsBox.addChild("p", "class", "secondary", l10n().getString("SelectBoardsPage.SelectBoardsBox.Text"));

		final HTMLNode buttonRow = boardsBox.addChild("div", "class", "button-row");
		addButton(buttonRow, Freetalk.PLUGIN_URI + "/NewBoard", "NewBoardPage", "SelectBoardsPage.NewBoardButton");
		addButton(buttonRow, Freetalk.PLUGIN_URI + "/DeleteEmptyBoards", "DeleteEmptyBoards",
			"SelectBoardsPage.SelectBoardsBox.DeleteEmptyBoardsButton");
	}

	private List<BoardListEntry> readBoards() {
		final List<BoardListEntry> result = new ArrayList<BoardListEntry>();
		final MessageManager messageManager = mFreetalk.getMessageManager();
		synchronized(messageManager) {
			final Map<String, SubscribedBoard> subscriptions = new HashMap<String, SubscribedBoard>();
			for(final SubscribedBoard board : messageManager.subscribedBoardIteratorSortedByName(mOwnIdentity))
				subscriptions.put(board.getName(), board);

			for(final Board board : messageManager.boardIteratorSortedByName()) {
				final SubscribedBoard subscription = subscriptions.get(board.getName());
				result.add(subscription != null ? BoardListEntry.ofSubscribed(board, subscription, mOwnIdentity)
					: BoardListEntry.ofNotSubscribed(board, messageManager.estimateMessages(board), mOwnIdentity));
			}
		}
		return result;
	}

	private void addButton(HTMLNode buttonRow, String uri, String formName, String l10nKey) {
		final HTMLNode form = addFormChild(buttonRow.addChild("div", "class", "button-row-button"), uri, formName);
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit", l10n().getString(l10nKey)});
	}

	/** Search, which boards to show, the languages, only those which have boards, not all of the world, and the order. */
	private void makeFilter(HTMLNode parent, BoardFilter filter, List<BoardListEntry> allBoards) {
		// GET, so the result can be bookmarked. It does not change anything, so it needs no form password.
		final HTMLNode form = parent.addChild("form", new String[] { "class", "action", "method", "role" },
			new String[] { "filter", getURI(), "get", "search" });
		if(!filter.mLanguage.isEmpty())
			addHiddenInput(form, "BoardLanguage", filter.mLanguage);
		if(filter.mView != BoardFilter.View.WithMessages)
			addHiddenInput(form, "View", filter.mView.name());
		if(filter.mSort != BoardFilter.Sort.Name)
			addHiddenInput(form, "Sort", filter.mSort.name());
		final HTMLNode label = form.addChild("label", "for", "Search");
		Icon.Search.addTo(label);
		label.addChild("#", l10n().getString("SelectBoardsPage.Search") + " ");
		form.addChild("input", new String[] { "type", "name", "id", "size", "maxlength", "value" },
			new String[] { "text", "Search", "Search", "30", "128", filter.mText });
		form.addChild("#", " ");
		form.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n().getString("SelectBoardsPage.SearchButton") });
		if(filter.isActive()) {
			form.addChild("#", " ");
			form.addChild("a", "href", getURI(), l10n().getString("SelectBoardsPage.Reset"));
		}

		// The number at each link is what the user gets with it
		final HTMLNode views = addFilterLinks(parent, "SelectBoardsPage.View");
		for(BoardFilter.View view : BoardFilter.View.values()) {
			final BoardFilter target = filter.withView(view);
			int count = 0;
			for(BoardListEntry board : allBoards) {
				if(target.matchesText(board) && target.matchesLanguage(board) && target.matchesView(board))
					++count;
			}
			addFilterLink(views, l10n().getString("SelectBoardsPage.View." + view) + " (" + count + ")", target.getURI(), view == filter.mView);
		}

		int count = 0;
		final SortedMap<String, Integer> countOfLanguage = new TreeMap<String, Integer>();
		for(BoardListEntry board : allBoards) {
			if(filter.matchesText(board) && filter.matchesView(board)) {
				++count;
				countOfLanguage.merge(board.mLanguage, 1, Integer::sum);
			}
		}
		final HTMLNode languages = addFilterLinks(parent, "SelectBoardsPage.Language");
		addFilterLink(languages, l10n().getString("SelectBoardsPage.AllLanguages") + " (" + count + ")", filter.withLanguage("").getURI(),
			filter.mLanguage.isEmpty());
		final LanguageNames names = new LanguageNames(l10n());
		for(Map.Entry<String, Integer> language : countOfLanguage.entrySet()) {
			addFilterLink(languages, names.get(Board.getAllowedLanguages().get(language.getKey())) + " (" + language.getValue() + ")",
				filter.withLanguage(language.getKey()).getURI(), language.getKey().equals(filter.mLanguage));
		}

		// Not in the header of the table, which small screens do not show
		final HTMLNode sorts = addFilterLinks(parent, "SelectBoardsPage.Sort");
		for(BoardFilter.Sort sort : BoardFilter.Sort.values())
			addFilterLink(sorts, l10n().getString("SelectBoardsPage.Sort." + sort), filter.withSort(sort).getURI(), sort == filter.mSort);
	}

	private static void addHiddenInput(HTMLNode form, String name, String value) {
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", name, value });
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

	/** Like the list of newsgroups of a newsreader: Each hierarchy has its own heading, if the boards are sorted by name. */
	private void makeBoardsTable(HTMLNode parent, BoardFilter filter, List<BoardListEntry> boards) {
		final String messagesHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.Messages");
		final String latestHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.LatestMessage");

		final HTMLNode table = parent.addChild("table", "class", "list-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n().getString("SelectBoardsPage.BoardTableHeader.Name"));
		header.addChild("th", "class", "number-cell", messagesHeader);
		header.addChild("th", "class", "date-cell", latestHeader);
		header.addChild("th", "class", "action-cell", l10n().getString("SelectBoardsPage.BoardTableHeader.Subscribe"));

		final LanguageNames names = new LanguageNames(l10n());
		HTMLNode body = null;
		String hierarchy = null;
		for(BoardListEntry board : boards) {
			if(body == null || filter.mSort == BoardFilter.Sort.Name && !board.mLanguage.equals(hierarchy)) {
				hierarchy = board.mLanguage;
				body = table.addChild("tbody");
				if(filter.mSort == BoardFilter.Sort.Name) {
					body.addChild("tr", "class", "group-row").addChild("th", new String[] { "colspan", "scope" }, new String[] { "4", "rowgroup" },
						hierarchy + ".* \u2013 " + names.get(Board.getAllowedLanguages().get(hierarchy)));
				}
			}
			addBoardRow(body, filter, board, messagesHeader, latestHeader);
		}
	}

	private void addBoardRow(HTMLNode body, BoardFilter filter, BoardListEntry board, String messagesHeader, String latestHeader) {
		final HTMLNode row = body.addChild("tr", "id", board.mName);

		final HTMLNode nameCell = row.addChild("td", "class", "main-cell");
		if(board.mHasUnreadMessages) {
			addUnreadMarker(nameCell, l10n());
			nameCell.addChild("#", " ");
		}
		nameCell.addChild("a", new String[] { "class", "href", "title" }, new String[] { board.mHasUnreadMessages ? "name unread" : "name",
			board.mIsSubscribed ? BoardPage.getURI(board.mName) : NotFetchedMessagesPage.getURI(board.mName),
			l10n().getString("SelectBoardsPage.BoardTableHeader.FirstSeen") + ": " + formatDate(board.mFirstSeen) }, board.mName);
		if(board.mDescription != null && !board.mDescription.isEmpty())
			nameCell.addChild("div", "class", "secondary", board.mDescription);

		final HTMLNode messagesCell = setColumnLabel(row.addChild("td", "class", "number-cell"), messagesHeader);
		messagesCell.addChild("#", (board.mIsSubscribed || board.mMessageCount == 0 ? "" : l10n().getString("Common.EstimationPrefix") + " ")
			+ board.mMessageCount);
		if(board.mLostCount > 0) {
			messagesCell.addChild("#", " ");
			messagesCell.addChild("span", "class", "secondary",
				l10n().getString("SelectBoardsPage.LostMessages", "count", Integer.toString(board.mLostCount)));
		}

		final HTMLNode latestCell = setColumnLabel(row.addChild("td", "class", "date-cell"), latestHeader);
		if(board.mLatestMessage == null)
			latestCell.addChild("#", "\u2013");
		else if(board.mIsSubscribed)
			addDate(latestCell, board.mLatestMessage);
		else
			addDay(latestCell, board.mLatestMessage);

		final String action = board.mIsSubscribed ? "Unsubscribe" : "Subscribe";
		final HTMLNode form = addFormChild(row.addChild("td", "class", "action-cell"), filter.getURI() + "#" + board.mName, action);
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] { "hidden", "OwnIdentityID", mOwnIdentity.getID()});
		form.addChild("input", new String[] {"type", "name", "value"}, new String[] { "hidden", "BoardName", board.mName});
		// The label contains the name of the board for screen readers, which can list the buttons of a page
		final String text = l10n().getString("SelectBoardsPage.BoardTable." + action + "Button");
		form.addChild("input", new String[] {"type", "name", "value", "aria-label"}, new String[] { "submit", action, text, text + ": " + board.mName });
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
