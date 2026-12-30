/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.MessageSearch;
import plugins.Freetalk.MessageSearch.FoundMessage;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SearchText;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.ui.web.SearchQueue.BusyException;
import freenet.clients.http.PageMaker;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * The search in the messages: the form with all criteria, and below it the messages which were found. Everything is in the URI, see
 * {@link SearchFilter}. Any URI gives a normal page: What is wrong in it is explained at the control of the form, and then nothing is searched.
 */
public final class SearchPage extends WebPageImpl {

	/** See {@link SearchQueue}. In ms. */
	static final long MAX_WAITING_TIME = 10 * 1000;

	/** What the syntax can do, the keys of its explanation. The examples only have words which are the same in all languages. */
	private static final String[][] SYNTAX = {
		{ "AllWords", "freenet windows" },
		{ "Phrase", "\"windows 11\"" },
		{ "Not", "freenet -windows", "freenet NOT windows" },
		{ "Or", "windows OR linux java" },
		{ "OperatorInPhrase", "\"java or linux\"" },
		{ "OperatorAsWord", "freenet \"or\" java" }
	};

	public SearchPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request) {
		super(myWebInterface, viewer, request);
	}

	@Override public final void make() throws RedirectException {
		if(mOwnIdentity == null)
			throw new RedirectException(logIn);
		final BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		BoardsPage.addBreadcrumb(trail);
		trail.addBreadcrumbInfo(l10n().getString("Breadcrumb.Search"), getURI());
		mContentNode.addChild(trail.getHTMLNode());
		addContent(mContentNode, mPM, l10n(), mFreetalk, mOwnIdentity, SearchFilter.parse(mRequest), mWebInterface.getSearchQueue());
	}

	/** Must be called without holding any lock, see {@link MessageSearch}. */
	static void addContent(HTMLNode parent, PageMaker pageMaker, BaseL10n l10n, Freetalk freetalk, OwnIdentity viewer, SearchFilter filter,
			SearchQueue<MessageSearch.Result> queue) {
		final List<SubscribedBoard> boards;
		final MessageManager messageManager = freetalk.getMessageManager();
		synchronized(messageManager) {
			boards = new ArrayList<SubscribedBoard>(messageManager.subscribedBoardIteratorSortedByName(viewer).toList());
		}

		final Criteria criteria = new Criteria(filter, boards);
		addForm(addInfobox(parent, getInfobox(pageMaker, l10n.getString("SearchPage.Header"), BOX_HEADING_LEVEL)), l10n, criteria, boards);
		if(!filter.hasCriterion() || criteria.hasError())
			return;

		final HTMLNode box = addInfobox(parent, getInfobox(pageMaker, l10n.getString("SearchPage.Results.Header"), BOX_HEADING_LEVEL));
		try {
			addResults(box, l10n, filter, queue.run(viewer.getID() + ' ' + filter.getURI(),
				() -> criteria.getSearch(freetalk, viewer).search(filter.getPage())));
		} catch(BusyException e) {
			l10n.addL10nSubstitution(box.addChild("p"), "SearchPage.Results.Busy", new String[] { "link" },
				new HTMLNode[] { HTMLNode.link(filter.getURI()) });
		}
	}

	/** What {@link SearchFilter} contains, checked. */
	private static final class Criteria {
		final SearchFilter mFilter;
		/** Null for all, like the days. */
		final SubscribedBoard mBoard;
		LocalDate mFrom = null;
		LocalDate mTo = null;
		/** What is wrong, by the name of the control: the key of the text. Null if nothing is. */
		String mBoardError = null;
		String mFromError = null;
		String mToError = null;

		Criteria(SearchFilter filter, List<SubscribedBoard> boards) {
			mFilter = filter;

			final String boardName = filter.get(SearchFilter.BOARD);
			SubscribedBoard board = null;
			for(SubscribedBoard subscribedBoard : boards) {
				if(subscribedBoard.getName().equalsIgnoreCase(boardName))
					board = subscribedBoard;
			}
			mBoard = board;
			if(board == null && !boardName.isEmpty())
				mBoardError = "SearchPage.Error.UnknownBoard";

			try {
				mFrom = filter.getDay(SearchFilter.FROM);
			} catch(DateTimeParseException e) {
				mFromError = "SearchPage.Error.InvalidDate";
			}
			try {
				mTo = filter.getDay(SearchFilter.TO);
			} catch(DateTimeParseException e) {
				mToError = "SearchPage.Error.InvalidDate";
			}
			if(mFrom != null && mTo != null && mTo.isBefore(mFrom))
				mToError = "SearchPage.Error.EndBeforeStart";
		}

		boolean hasError() {
			return mBoardError != null || mFromError != null || mToError != null
				|| mFilter.getSearchText().getProblems().contains(SearchText.Problem.NoWords);
		}

		MessageSearch getSearch(Freetalk freetalk, OwnIdentity viewer) {
			return new MessageSearch(freetalk, viewer)
				.setText(mFilter.getSearchText())
				.setSubject(mFilter.get(SearchFilter.SUBJECT))
				.setAuthorName(mFilter.get(SearchFilter.AUTHOR))
				.setBoard(mBoard)
				.setDays(mFrom, mTo, ZoneId.systemDefault()) // As WebPageImpl.formatDate()
				.setSort(mFilter.getSort(), mFilter.isDescending())
				.setArrivedUntil(mFilter.getArrivedUntil());
		}
	}


	private static void addForm(HTMLNode parent, BaseL10n l10n, Criteria criteria, List<SubscribedBoard> boards) {
		final SearchFilter filter = criteria.mFilter;
		// GET, so the result can be bookmarked. It does not change anything, so it needs no form password.
		final HTMLNode form = parent.addChild("form", new String[] { "class", "action", "method", "role" },
			new String[] { "search-form", getURI(), "get", "search" });
		filter.addHiddenInputs(form, SearchFilter.TEXT, SearchFilter.SUBJECT, SearchFilter.AUTHOR, SearchFilter.BOARD, SearchFilter.FROM, SearchFilter.TO,
			SearchFilter.UNTIL, SearchFilter.PAGE);

		final HTMLNode textField = addTextField(form, l10n, filter, SearchFilter.TEXT, SearchText.MAX_LENGTH);
		for(SearchText.Problem problem : filter.getSearchText().getProblems())
			addError(textField, SearchFilter.TEXT, l10n.getString("SearchPage.Error." + problem, "limit", Integer.toString(SearchText.MAX_LENGTH)));
		addSyntax(textField, l10n);

		addTextField(form, l10n, filter, SearchFilter.SUBJECT, Message.MAX_MESSAGE_TITLE_TEXT_LENGTH);
		addTextField(form, l10n, filter, SearchFilter.AUTHOR, SearchFilter.MAX_AUTHOR_LENGTH);

		final HTMLNode boardField = addField(form, l10n, SearchFilter.BOARD);
		final HTMLNode select = boardField.addChild("select", new String[] { "name", "id" }, new String[] { SearchFilter.BOARD, SearchFilter.BOARD });
		select.addChild("option", "value", "", l10n.getString("SearchPage.AllBoards"));
		for(SubscribedBoard board : boards) {
			final HTMLNode option = select.addChild("option", "value", board.getName(), board.getName());
			if(board == criteria.mBoard)
				option.addAttribute("selected", "selected");
		}
		if(criteria.mBoardError != null) {
			setInvalid(select, SearchFilter.BOARD);
			addError(boardField, SearchFilter.BOARD, l10n.getString(criteria.mBoardError, "board", filter.get(SearchFilter.BOARD)));
		}

		addDateField(form, l10n, filter, SearchFilter.FROM, criteria.mFromError);
		addDateField(form, l10n, filter, SearchFilter.TO, criteria.mToError);

		final HTMLNode buttons = form.addChild("div", "class", "field");
		buttons.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n.getString("SelectBoardsPage.SearchButton") });
		if(filter.hasCriterion()) {
			buttons.addChild("#", " ");
			buttons.addChild("a", "href", getURI(), l10n.getString("SelectBoardsPage.Reset"));
		}
		parent.addChild("p", "class", "secondary", l10n.getString("SearchPage.Explanation"));
	}

	/** @return The parent of the control, whose ID must be the given name. */
	private static HTMLNode addField(HTMLNode form, BaseL10n l10n, String name) {
		form.addChild("label", "for", name, l10n.getString("SearchPage." + name));
		return form.addChild("div", "class", "field");
	}

	/** @return The parent of the control. */
	private static HTMLNode addTextField(HTMLNode form, BaseL10n l10n, SearchFilter filter, String name, int maxLength) {
		final HTMLNode field = addField(form, l10n, name);
		final HTMLNode input = field.addChild("input", new String[] { "type", "name", "id", "size", "maxlength", "value" },
			new String[] { "text", name, name, "60", Integer.toString(maxLength), filter.get(name) });
		if(name.equals(SearchFilter.TEXT) && !filter.getSearchText().getProblems().isEmpty())
			setInvalid(input, name);
		return field;
	}

	/** @param error The key of the text, null if there is no error. */
	private static void addDateField(HTMLNode form, BaseL10n l10n, SearchFilter filter, String name, String error) {
		final HTMLNode field = addField(form, l10n, name);
		// A browser which does not know dates shows a text input
		final HTMLNode input = field.addChild("input", new String[] { "type", "name", "id", "value" },
			new String[] { "date", name, name, filter.get(name).trim() });
		if(error != null) {
			setInvalid(input, name);
			// The browser does not show an invalid date in the control
			addError(field, name, l10n.getString(error, "date", filter.get(name)));
		}
	}

	/** Screen readers read the error with the control. */
	private static void setInvalid(HTMLNode control, String name) {
		control.addAttribute("aria-invalid", "true");
		control.addAttribute("aria-describedby", name + "Error");
	}

	/** Must be called once per control. */
	private static void addError(HTMLNode field, String name, String text) {
		field.addChild("p", new String[] { "class", "id" }, new String[] { "form-error", name + "Error" }, text);
	}

	private static void addSyntax(HTMLNode parent, BaseL10n l10n) {
		final HTMLNode details = parent.addChild("details", "class", "search-syntax");
		details.addChild("summary", l10n.getString("SearchPage.Syntax"));
		final HTMLNode list = details.addChild("dl");
		for(String[] entry : SYNTAX) {
			final HTMLNode examples = list.addChild("dt");
			for(int i = 1; i < entry.length; ++i) {
				if(i > 1)
					examples.addChild("#", ", ");
				examples.addChild("code", entry[i]);
			}
			list.addChild("dd", l10n.getString("SearchPage.Syntax." + entry[0]));
		}
		details.addChild("p", l10n.getString("SearchPage.Syntax.Rules"));
	}


	static void addResults(HTMLNode parent, BaseL10n l10n, SearchFilter filter, MessageSearch.Result result) {
		if(result.getCount() == 0) {
			parent.addChild("p", l10n.getString("SearchPage.Results.None"));
			return;
		}

		final HTMLNode filters = addFilterBox(parent);
		filters.addChild("p", l10n.getString("SearchPage.Results.Count", "count", Integer.toString(result.getCount())));
		final HTMLNode sorts = addFilterLinks(filters, l10n.getString("SelectBoardsPage.Sort"));
		for(MessageSearch.Sort sort : MessageSearch.Sort.values()) {
			addFilterLink(sorts, l10n.getString("SearchPage.Sort." + sort), filter.withSort(sort).getURI(), sort == filter.getSort());
		}
		final HTMLNode orders = addFilterLinks(filters, l10n.getString("SearchPage.Order"));
		final String kind = filter.getSort() == MessageSearch.Sort.Date ? "Date" : "Name";
		for(boolean descending : kind.equals("Date") ? new boolean[] { true, false } : new boolean[] { false, true }) {
			addFilterLink(orders, l10n.getString("SearchPage.Order." + kind + (descending ? ".Descending" : ".Ascending")),
				filter.withOrder(filter.getSort(), descending).getURI(), descending == filter.isDescending());
		}

		// The other pages are the ones of this result, without messages which arrive meanwhile
		final SearchFilter pages = filter.withArrivedUntil(result.getArrivedUntil());
		final int pageCount = PageLinks.getPageCount(result.getCount(), MessageSearch.PAGE_SIZE);
		PageLinks.add(parent, l10n, result.getPage(), pageCount, number -> pages.withPage(number).getURI());
		addTable(parent, l10n, filter, result.getMessages());
		PageLinks.add(parent, l10n, result.getPage(), pageCount, number -> pages.withPage(number).getURI());
		if(pageCount > 1)
			addPageForm(parent, l10n, pages, result.getPage(), pageCount);
	}

	/** Adds the field to go to a page by its number. */
	private static void addPageForm(HTMLNode parent, BaseL10n l10n, SearchFilter filter, int page, int pageCount) {
		final HTMLNode form = parent.addChild("form", new String[] { "class", "action", "method" }, new String[] { "page-form", getURI(), "get" });
		filter.addHiddenInputs(form, SearchFilter.PAGE);
		form.addChild("label", "for", SearchFilter.PAGE, l10n.getString("SearchPage.GoToPage", "count", Integer.toString(pageCount)));
		form.addChild("#", " ");
		form.addChild("input", new String[] { "type", "name", "id", "min", "max", "value" },
			new String[] { "number", SearchFilter.PAGE, SearchFilter.PAGE, "1", Integer.toString(pageCount), Integer.toString(page) });
		form.addChild("#", " ");
		form.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n.getString("SearchPage.GoToPage.Button") });
	}

	private static void addTable(HTMLNode parent, BaseL10n l10n, SearchFilter filter, List<FoundMessage> messages) {
		final String authorHeader = l10n.getString("SearchPage.Results.Author");
		final String boardsHeader = l10n.getString("SearchPage.Results.Boards");
		final String dateHeader = l10n.getString("SearchPage.Results.Date");

		final HTMLNode table = parent.addChild("table", "class", "list-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n.getString("SearchPage.Results.Subject"));
		header.addChild("th", "class", "author-cell", authorHeader);
		header.addChild("th", "class", "board-cell", boardsHeader);
		header.addChild("th", "class", "date-cell", dateHeader);
		final HTMLNode body = table.addChild("tbody");

		for(FoundMessage found : messages) {
			final Message message = found.getMessage();
			final BoardMessageLink link = getLinkToShow(found, filter.get(SearchFilter.BOARD));
			final HTMLNode row = body.addChild("tr");

			final HTMLNode subjectCell = row.addChild("td", "class", "main-cell");
			if(!link.wasRead()) {
				addUnreadMarker(subjectCell, l10n);
				subjectCell.addChild("#", " ");
			}
			subjectCell.addChild("a", new String[] { "class", "href" }, new String[] { link.wasRead() ? "name" : "name unread",
				ThreadPage.getURI(link.getBoard().getName(), link.getThreadID(), link.getMessageID()).toString() }, message.getTitle());

			setColumnLabel(row.addChild("td", "class", "author-cell", message.getAuthor().getShortestUniqueName()), authorHeader);

			final HTMLNode boardsCell = setColumnLabel(row.addChild("td", "class", "board-cell"), boardsHeader);
			String separator = "";
			for(BoardMessageLink linkInBoard : found.getLinks()) {
				boardsCell.addChild("#", separator);
				boardsCell.addChild("a", "href", BoardPage.getURI(linkInBoard.getBoard()), linkInBoard.getBoard().getName());
				separator = ", ";
			}

			addDate(setColumnLabel(row.addChild("td", "class", "date-cell"), dateHeader), message.getDate());
		}
	}

	/** @return The link in the board in which the user searched, else in the first one. */
	private static BoardMessageLink getLinkToShow(FoundMessage message, String boardName) {
		for(BoardMessageLink link : message.getLinks()) {
			if(link.getBoard().getName().equalsIgnoreCase(boardName))
				return link;
		}
		return message.getLinks().get(0);
	}

	public static String getURI() {
		return Freetalk.PLUGIN_URI + "/Search";
	}
}
