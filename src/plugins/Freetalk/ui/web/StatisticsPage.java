/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.IdentityStatistics;
import plugins.Freetalk.MessageStatistics;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageListException;
import freenet.clients.http.RedirectException;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * Shows various statistics about Freetalk.
 * The computations of those statistics are heavy and allowed to be heavy as this page is mostly intended for developer use.
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class StatisticsPage extends WebPageImpl {

	/** The number of months in the chart of the messages. */
	private static final int MONTH_COUNT = 24;

	/** The number of authors and boards in the charts of those with the most messages. */
	private static final int TOP_COUNT = 10;

	/** What the page shows, except the numbers of {@link #addNumberOfPageOnly(HTMLNode, String, long)} and the state of the messages. */
	private final MarkdownReport mReport = new MarkdownReport();

	public StatisticsPage(WebInterface myWebInterface, OwnIdentity viewer,
			HTTPRequest request) {
		super(myWebInterface, viewer, request);
	}

	@Override
	public void make() throws RedirectException {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final WoTMessageManager messageManager = mFreetalk.getMessageManager();
		
		// Also at the bottom of each page, but here users look for it when they report a problem
		mContentNode.addChild("p", "class", "running-version", VERSION);
		mReport.addParagraph(VERSION);
		final HTMLNode reportNode = addReport(mContentNode); // Filled below, once all numbers are known

		// Without the lock of the identity manager: a background task which holds it for long, for example the garbage collection of
		// the identities, must not block this page, which the user opens to see what Freetalk is doing.
		{
			final HTMLNode statsbox = addStatisticsBox("StatisticsPage.IdentityStatistics.Title");
			final HTMLNode numbers = addNumbersTable(statsbox);
			addNumber(numbers, "StatisticsPage.IdentityStatistics.NonOwnIdentities", identityManager.countKnownIdentities());
			addNumberOfPageOnly(numbers, "StatisticsPage.IdentityStatistics.OwnIdentities", identityManager.ownIdentityIterator().size());
		}

		final MessageStatistics statistics;
		synchronized(messageManager) {
		statistics = messageManager.getMessageStatistics();
		{
			final HTMLNode statsbox = addStatisticsBox("StatisticsPage.MessageListStatistics.Title");
			final HTMLNode numbers = addNumbersTable(statsbox);
			final int waitingCount = messageManager.notDownloadedMessageIterator().size();
			final int lostCount = messageManager.countLostMessages();
			addNumber(numbers, "StatisticsPage.MessageListStatistics.MessageListEditionSum", computeMessageListEditionSum());
			addNumber(numbers, "StatisticsPage.MessageListStatistics.FetchedMessageListCount", messageManager.countNonOwnMessageLists());
			addNumber(numbers, "StatisticsPage.MessageListStatistics.LostMessageListCount", messageManager.countLostMessageLists());
			addNumberOfPageOnly(numbers, "StatisticsPage.MessageListStatistics.KnownMessageCount", messageManager.countNonOwnMessageListMessageReferences());
			addNumber(numbers, "StatisticsPage.MessageListStatistics.MessageFetchQueueSize", waitingCount);
			addNumber(numbers, "StatisticsPage.MessageListStatistics.LostMessageCount", lostCount);

			final String messagesHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.Messages");
			Charts.addBars(statsbox, l10n().getString("StatisticsPage.Charts.State"), l10n().getString("StatisticsPage.Charts.State.Header"),
				messagesHeader, Arrays.asList(
					new Charts.Bar(l10n().getString("StatisticsPage.Charts.State.Downloaded"), null, messageManager.countMessages()),
					new Charts.Bar(l10n().getString("StatisticsPage.Charts.State.Waiting"), null, waitingCount),
					new Charts.Bar(l10n().getString("StatisticsPage.Charts.State.Lost"), null, lostCount)));
		}
		
		{
			final HTMLNode statsbox = addStatisticsBox("StatisticsPage.MessageStatistics.Title");
			final HTMLNode numbers = addNumbersTable(statsbox);
			addNumber(numbers, "StatisticsPage.MessageStatistics.NonOwnMessageCount", messageManager.countMessages());
			addNumberOfPageOnly(numbers, "StatisticsPage.MessageStatistics.OwnMessageCount", messageManager.countOwnMessages());

			final String monthsTitle = l10n().getString("StatisticsPage.Charts.Months", "count", Integer.toString(MONTH_COUNT));
			final YearMonth lastMonth = YearMonth.now(ZoneOffset.UTC);
			Charts.addMonths(statsbox, l10n(), monthsTitle, statistics.getMonths(), lastMonth, MONTH_COUNT);
			final List<Charts.Bar> months = new ArrayList<Charts.Bar>(MONTH_COUNT);
			for(final YearMonth month : Charts.getMonths(lastMonth, MONTH_COUNT))
				months.add(new Charts.Bar(month.toString(), null, statistics.getMonths().getOrDefault(month, 0)));
			mReport.addTable(monthsTitle, l10n().getString("StatisticsPage.Charts.Month"),
				l10n().getString("SelectBoardsPage.BoardTableHeader.Messages"), months);

			addTop(statsbox, "StatisticsPage.Charts.Authors", "IdentityEditor.Name", getTopAuthors(statistics));
		}
		
		{
			final HTMLNode statsbox = addStatisticsBox("StatisticsPage.BoardStatistics.Title");
			final HTMLNode numbers = addNumbersTable(statsbox);
			addNumber(numbers, "StatisticsPage.BoardStatistics.BoardCount", messageManager.boardIteratorSortedByName().size());
			addNumber(numbers, "StatisticsPage.BoardStatistics.SubscribedBoardCount", messageManager.subscribedBoardIterator().size());
			addNumber(numbers, "StatisticsPage.BoardStatistics.BoardMessageCount", computeBoardMessageCount());
			addNumber(numbers, "StatisticsPage.BoardStatistics.SubscribedBoardMessageCount", computeSubscribedBoardMessageCount());

			addTop(statsbox, "StatisticsPage.Charts.Boards", "BoardsPage.BoardTableHeader.Name", getTopBoards(statistics));
		}
		}
		
		{
			final HTMLNode statsbox = addStatisticsBox("StatisticsPage.TrafficStatistics.Title");
			final HTMLNode numbers = addNumbersTable(statsbox);
			addNumber(numbers, "StatisticsPage.TrafficStatistics.RunningMessageListSubscriptions", mFreetalk.getNewMessageListFetcher().getRunningFetchCount());
			addNumber(numbers, "StatisticsPage.TrafficStatistics.RunningMessageListFetches", mFreetalk.getOldMessageListFetcher().getRunningFetchCount());
			addNumber(numbers, "StatisticsPage.TrafficStatistics.RunningMessageFetches", mFreetalk.getMessageFetcher().getRunningFetchCount());
		}

		reportNode.addChild("#", mReport.toString());
	}

	/**
	 * Adds the text which the user can copy. A button which copies it would need a script, which FProxy does not allow.
	 * @return The node to which the text must be added.
	 */
	private HTMLNode addReport(HTMLNode parent) {
		final String title = l10n().getString("StatisticsPage.Markdown.Title");
		final HTMLNode details = parent.addChild("details", "class", "markdown-report");
		details.addChild("summary", title);
		details.addChild("p", "class", "secondary", l10n().getString("StatisticsPage.Markdown.Explanation"));
		return details.addChild("textarea", new String[] { "readonly", "aria-label", "cols", "rows" },
			new String[] { "readonly", title, "80", "15" });
	}

	/** Adds a box to the page, and its title to the report. */
	private HTMLNode addStatisticsBox(String l10nKey) {
		final String title = l10n().getString(l10nKey);
		mReport.addHeading(title);
		return addContentBox(title);
	}

	private void addTop(HTMLNode parent, String titleKey, String labelHeaderKey, List<Charts.Bar> bars) {
		final String title = l10n().getString(titleKey), labelHeader = l10n().getString(labelHeaderKey);
		final String countHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.Messages");
		Charts.addBars(parent, title, labelHeader, countHeader, bars);
		mReport.addTable(title, labelHeader, countHeader, bars);
	}
	
	/** @return The body of a table for {@link #addNumber(HTMLNode, String, long)}. */
	private static HTMLNode addNumbersTable(HTMLNode parent) {
		return parent.addChild("table", "class", "numbers-table").addChild("tbody");
	}

	private void addNumber(HTMLNode table, String l10nKey, long number) {
		addNumberOfPageOnly(table, l10nKey, number);
		mReport.addNumber(l10n().getString(l10nKey), number);
	}

	/**
	 * For the numbers which are not in the text to copy. The user may publish it: The number of own messages, compared with the authors
	 * with the most messages, could tell which of them is the user.
	 */
	private void addNumberOfPageOnly(HTMLNode table, String l10nKey, long number) {
		final HTMLNode row = table.addChild("tr");
		row.addChild("th", "scope", "row", l10n().getString(l10nKey));
		row.addChild("td", "class", "number-cell", Long.toString(number));
	}

	private List<Charts.Bar> getTopAuthors(MessageStatistics statistics) {
		final Map<String, Integer> counts = new HashMap<String, Integer>();
		for(Map.Entry<String, MessageStatistics.Author> author : statistics.getAuthors().entrySet())
			counts.put(author.getKey(), author.getValue().getMessageCount());

		final List<Charts.Bar> result = new ArrayList<Charts.Bar>();
		for(Map.Entry<String, Integer> author : getTop(counts, TOP_COUNT)) {
			String name = author.getKey();
			try {
				name = mFreetalk.getIdentityManager().getIdentity(name).getShortestUniqueName();
			} catch(NoSuchIdentityException e) {
				// Deleted meanwhile
			}
			result.add(new Charts.Bar(name, Freetalk.WOT_PLUGIN_URI + "/ShowIdentity?id=" + author.getKey(), author.getValue()));
		}
		return result;
	}

	private static List<Charts.Bar> getTopBoards(MessageStatistics statistics) {
		final List<Charts.Bar> result = new ArrayList<Charts.Bar>();
		for(Map.Entry<String, Integer> board : getTop(statistics.getBoards(), TOP_COUNT))
			result.add(new Charts.Bar(board.getKey(), null, board.getValue()));
		return result;
	}

	/** @return The entries with the largest numbers, the largest one first. */
	static List<Map.Entry<String, Integer>> getTop(Map<String, Integer> counts, int size) {
		final List<Map.Entry<String, Integer>> result = new ArrayList<Map.Entry<String, Integer>>(counts.entrySet());
		result.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
		return result.subList(0, Math.min(size, result.size()));
	}

	private long computeMessageListEditionSum() {
		long sum = 0;
		
		for(IdentityStatistics stats : mFreetalk.getMessageManager().getAllIdentityStatistics()) {
			try {
				sum += stats.getIndexOfLatestAvailableMessageList();
			} catch (NoSuchMessageListException e) { }
		}
		
		return sum;
	}
	
	private long computeBoardMessageCount() {
		long messageCount = 0;
		
		for(Board board : mFreetalk.getMessageManager().boardIteratorSortedByName()) {
			messageCount += board.getDownloadedMessageCount();
		}
		
		return messageCount;
	}
	
	private long computeSubscribedBoardMessageCount() {
		long messageCount = 0;
		
		for(SubscribedBoard board : mFreetalk.getMessageManager().subscribedBoardIterator()) {
			messageCount += board.messageCount();
		}
		
		return messageCount;
	}
	
}
