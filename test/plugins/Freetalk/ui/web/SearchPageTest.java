/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.net.URI;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageSearch;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageList;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTMessageURI;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.clients.http.HTTPRequestImpl;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageMaker.THEME;
import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;
import freenet.support.HTMLNode;

/** Tests the HTML of the {@link SearchPage}, with a real database. */
public final class SearchPageTest extends DatabaseBasedTest {

	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	private final SearchQueue<MessageSearch.Result> mQueue = new SearchQueue<MessageSearch.Result>(60 * 1000);

	private WoTMessageManager mMessageManager;
	private WoTOwnIdentity mReader;
	private WoTOwnIdentity mAuthor;
	private int mMessageListIndex = 0;
	private long mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;

	private WoTOwnIdentity createOwnIdentity(String nickname) throws Exception {
		final InsertableClientSSK key = InsertableClientSSK.createRandom(mRandom, "WoT");
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(key.getURI()), key.getURI(), key.getInsertURI(), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeWithoutCommit();
		return identity;
	}

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();
		mReader = createOwnIdentity("reader");
		mAuthor = createOwnIdentity("author");
		Persistent.checkedCommit(db, this);
		subscribe("eng.one");
		subscribe("eng.two");
	}

	private SubscribedBoard subscribe(String boardName) throws Exception {
		mMessageManager.getOrCreateBoard(boardName);
		return mMessageManager.subscribeToBoard(mReader, boardName);
	}

	/** Stores a message as if it was downloaded. */
	private WoTMessage receiveMessage(WoTMessage thread, String title, String text, String... boardNames) throws Exception {
		final WoTMessage message = createMessage(thread, title, text, boardNames);
		mMessageManager.onMessageReceived(message);
		return message;
	}

	/** Only stores the list which contains the message. */
	private WoTMessage createMessage(WoTMessage thread, String title, String text, String... boardNames) throws Exception {
		final Set<Board> boards = new HashSet<Board>();
		for(String boardName : boardNames)
			boards.add(mMessageManager.getOrCreateBoard(boardName));
		final Board board = boards.iterator().next();
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final FreenetURI listURI = WoTMessageList.assembleURI(mAuthor.getRequestURI(), mMessageListIndex++);
		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		uri.initializeTransient(mFreetalk);
		final Date date = new Date(mLastMessageDate += 60 * 1000);

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>();
		for(Board b : boards)
			references.add(new MessageList.MessageReference(MessageID.construct(uri.getMessageID()), freenetURI, b, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mAuthor, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, freenetURI, MessageID.construct(uri.getMessageID()),
			thread != null ? thread.getURI() : null, thread != null ? thread.getURI() : null, boards, board, mAuthor, title, date, text, null);
		message.initializeTransient(mFreetalk);
		return message;
	}

	/** @return The HTML without the spaces which indent it. */
	private String page(String parameters) throws Exception {
		final HTMLNode parent = new HTMLNode("div");
		SearchPage.addContent(parent, PAGE_MAKER, NewReplyPageTest.english(), mFreetalk, mReader,
			SearchFilter.parse(new HTTPRequestImpl(new URI("/Freetalk/Search" + parameters), "GET")), mQueue);
		final String html = SearchFilterTest.toHTML(parent);
		assertContainsNot(html, "SearchPage."); // A text is missing
		assertContainsNot(html, "${");
		checkForm(html);
		return html;
	}

	/** Each control which is not hidden has a label, and what describes it exists. */
	private static void checkForm(String html) {
		final Matcher controls = Pattern.compile("<(?:input|select)([^>]*)>").matcher(html);
		while(controls.find()) {
			final String attributes = controls.group(1);
			if(attributes.contains("type=\"hidden\"") || attributes.contains("type=\"submit\""))
				continue;
			final Matcher id = Pattern.compile(" id=\"([^\"]*)\"").matcher(attributes);
			assertTrue(attributes, id.find());
			assertContains(html, "<label for=\"" + id.group(1) + "\">");
			assertEquals(attributes, 1, count(html, " id=\"" + id.group(1) + "\""));
			final Matcher description = Pattern.compile("aria-describedby=\"([^\"]*)\"").matcher(attributes);
			if(description.find())
				assertEquals(1, count(html, " id=\"" + description.group(1) + "\""));
		}
	}

	private static int count(String html, String text) {
		return html.split(Pattern.quote(text), -1).length - 1;
	}

	private static void assertContains(String html, String text) {
		assertContains(text, html, text);
	}

	private static void assertContains(String message, String html, String text) {
		assertTrue(message + " is missing in:\n" + html, html.contains(text));
	}

	private static void assertContainsNot(String html, String text) {
		assertFalse(text + " is in:\n" + html, html.contains(text));
	}

	public void testNothingIsSearchedWithoutCriterion() throws Exception {
		receiveMessage(null, "subject", "text", "eng.one");
		for(String parameters : new String[] { "", "?Text=&Subject=+&Board=&Sort=Author&Page=2" }) {
			final String html = page(parameters);
			assertContains(html, "<form action=\"/Freetalk/Search\" class=\"search-form\" method=\"get\" role=\"search\">");
			assertContainsNot(html, "Results");
			assertContainsNot(html, "form-error");
		}
	}

	public void testResults() throws Exception {
		final WoTMessage thread = receiveMessage(null, "First <b>", "one", "eng.one", "eng.two");
		final WoTMessage reply = receiveMessage(thread, "Reply", "two", "eng.two");
		receiveMessage(null, "Hidden", "one two", "eng.other");

		String html = page("?Text=ONE");
		assertContains(html, "Messages found: 1<");
		assertContains(html, " href=\"/Freetalk/showThread?BoardName=eng.one&amp;ThreadID=" + thread.getID() + "#" + thread.getID()
			+ "\">First &lt;b&gt;</a>");
		assertContains(html, "<a href=\"/Freetalk/showBoard?name=eng.one\">eng.one</a>, <a href=\"/Freetalk/showBoard?name=eng.two\">eng.two</a>");
		assertContains(html, "data-label=\"Author\"><a href=\"" + SearchFilter.ofAuthor(mAuthor.getID()).getURI() + "\" title=\"Messages of author@");
		assertContains(html, "<time datetime=");
		assertContainsNot(html, "Hidden");

		html = page("?Author=auth");
		assertContains(html, "Messages found: 2<");
		assertTrue("The newest first", html.indexOf(">Reply<") < html.indexOf(">First"));
		assertContains(html, "ThreadID=" + thread.getID() + "#" + reply.getID() + "\">Reply</a>");
		html = page("?Author=auth&Order=Ascending");
		assertTrue(html.indexOf(">Reply<") > html.indexOf(">First"));
		html = page("?Author=auth&Sort=Subject");
		assertTrue(html.indexOf(">Reply<") > html.indexOf(">First"));

		html = page("?Board=ENG.TWO");
		assertContains(html, "<option selected=\"selected\" value=\"eng.two\">");
		// In the board which was selected, not in the first one of the message
		assertContains(html, "BoardName=eng.two&amp;ThreadID=" + thread.getID() + "#" + thread.getID());
	}

	public void testMessagesOfIdentity() throws Exception {
		final WoTMessage thread = receiveMessage(null, "Thread", "one", "eng.one");
		mAuthor = createOwnIdentity("other");
		Persistent.checkedCommit(db, this);
		final WoTMessage reply = receiveMessage(thread, "Reply", "two", "eng.one");
		receiveMessage(null, "Second", "three", "eng.two");
		final String uri = "?AuthorID=" + mAuthor.getID();

		String html = page(uri);
		assertContains(html, "<h2 class=\"box-title\">Messages of other@");
		assertContains(html, "Messages found: 2<");
		assertContainsNot(html, "Not listed:");
		assertContains(html, "class=\"identity-id secondary\">" + mAuthor.getID() + "<");
		assertContains(html, "<input name=\"AuthorID\" type=\"hidden\" value=\"" + mAuthor.getID() + "\"");
		assertContainsNot(html, "id=\"Author\"");
		assertContainsNot(html, "Sort=Author");
		assertContains(html, "#" + reply.getID() + "\">Reply</a>");
		assertContains("To whom", html, "data-label=\"In reply to\"><a href=\"" + SearchFilter.ofAuthor(thread.getAuthor().getID()).getURI()
			+ "\" title=\"Messages of author@");
		assertContains("The other one is no reply", html, "data-label=\"In reply to\">&ndash;<");
		assertContains(page(uri + "&Text=two"), "Messages found: 1<");

		// The other pages count this one, too
		receiveMessage(null, "Hidden", "four", "eng.other");
		html = page(uri);
		assertContains(html, "Messages found: 2<");
		assertContains(html, "Not listed: 1 of the 3 downloaded messages");
		assertContainsNot(page(uri + "&Text=two"), "Not listed:");
	}

	public void testReplyToMessageWhichIsNotAvailable() throws Exception {
		final WoTMessage thread = createMessage(null, "Thread", "one", "eng.one");
		receiveMessage(thread, "Reply", "two", "eng.one");
		final String html = page("?AuthorID=" + mAuthor.getID());
		assertContains(html, "data-label=\"In reply to\">A message which is not available<");
	}

	public void testUnknownIdentity() throws Exception {
		receiveMessage(null, "Thread", "one", "eng.one");
		for(String id : new String[] { "%3Cb%3E", "x", mAuthor.getID().substring(1) }) {
			final String html = page("?AuthorID=" + id);
			assertContains(html, "Freetalk does not know this identity");
			assertContains(html, "No message was found.");
			assertContainsNot(html, "<b>");
		}
	}

	/** The field above the boards and above the threads of a board. */
	public void testSearchBox() throws Exception {
		HTMLNode parent = new HTMLNode("div");
		SearchPage.addSearchBox(parent, NewReplyPageTest.english(), "");
		String html = IconTest.withoutIcons(SearchFilterTest.toHTML(parent));
		checkForm(html.replace(" class=\"filter-label\"", ""));
		assertContains(html, "<form action=\"/Freetalk/Search\" class=\"filter\" method=\"get\" role=\"search\"><label class=\"filter-label\" for=\"Text\">"
			+ "Search in the messages:</label>");
		assertContains(html, "<a href=\"/Freetalk/Search\">More criteria</a>");
		assertContainsNot(html, "hidden");

		parent = new HTMLNode("div");
		SearchPage.addSearchBox(parent, NewReplyPageTest.english(), "eng.one");
		html = SearchFilterTest.toHTML(parent);
		assertContains(html, "Search in this board:</label>");
		assertContains(html, "<input name=\"Board\" type=\"hidden\" value=\"eng.one\"");
		assertContains(html, "<a href=\"/Freetalk/Search?Board=eng.one\">More criteria</a>");
	}

	public void testNothingFound() throws Exception {
		final String html = page("?Text=missing");
		assertContains(html, "No message was found.");
		assertContainsNot(html, "<table");
	}

	public void testFormKeepsWhatWasEntered() throws Exception {
		final String html = page("?Text=%22a%3Cb%3E&Subject=s&Author=%22%3E%3Cb%3E&Board=eng.one&From=2020-01-02&To=2020-01-03&Sort=Author&Order=Descending"
			+ "&Until=5&Page=9");
		assertContains(html, "id=\"Text\" maxlength=\"256\" name=\"Text\" size=\"60\" type=\"text\" value=\"&quot;a&lt;b&gt;\"");
		assertContains(html, "value=\"&quot;&gt;&lt;b&gt;\"");
		assertContains(html, "id=\"From\" name=\"From\" type=\"date\" value=\"2020-01-02\"");
		assertContains(html, "id=\"To\" name=\"To\" type=\"date\" value=\"2020-01-03\"");
		assertContains(html, "<input name=\"Sort\" type=\"hidden\" value=\"Author\"");
		assertContains(html, "<input name=\"Order\" type=\"hidden\" value=\"Descending\"");
		assertContainsNot(html, "<input name=\"Until\" type=\"hidden\""); // Another search has other results
		assertContainsNot(html, "<input name=\"Page\" type=\"hidden\"");
		assertContains(html, "A quote was not closed");
		assertContainsNot(html, "<b>");
	}

	/** The user is told, and does not get messages which do not match what was entered. */
	public void testErrors() throws Exception {
		receiveMessage(null, "subject", "text", "eng.one");
		final String[][] errors = {
			{ "?From=2026-02-30", "&quot;2026-02-30&quot; is not a valid date" },
			{ "?Text=text&To=%3Cb%3E", "&quot;&lt;b&gt;&quot; is not a valid date" },
			{ "?From=2026-02-02&To=2026-02-01", "The last day is before the first one." },
			{ "?Board=eng.other", "You are not subscribed to the board &quot;eng.other&quot;" },
			{ "?Board=%3Cb%3E", "board &quot;&lt;b&gt;&quot;" },
			{ "?Text=OR&Subject=subject", "There is no word to search for" }
		};
		for(String[] error : errors) {
			final String html = page(error[0]);
			assertContains(html, error[1]);
			assertContains(html, "aria-invalid=\"true\"");
			assertContainsNot(html, "Results");
		}
	}

	public void testHostileParameters() throws Exception {
		receiveMessage(null, "subject", "text", "eng.one");
		final StringBuilder longText = new StringBuilder("text+OR");
		for(int i = 0; i < 5000; ++i)
			longText.append("+x");
		assertContains(page("?Text=" + longText), "only the first 256 characters were used");
		assertContains(page("?Text=text&Page=99999999999999999999"), "Messages found: 1<");
		assertContains(page("?Text=text&Until=999999999999999"), "Messages found: 1<");
		assertContains(page("?Text=text&Until=0"), "No message was found.");
		assertContains(page("?Text=text&From=0000-01-01&To=9999-12-31"), "Messages found: 1<");
		assertContains(page("?Text=%00%01%EF%BF%BE&Sort=%3Cb%3E&Order=%3Cb%3E&Page=%3Cb%3E&Until=%3Cb%3E"), "No message was found.");
	}

	public void testPages() throws Exception {
		for(int i = 1; i <= MessageSearch.PAGE_SIZE + 1; ++i)
			receiveMessage(null, "subject " + i + ".", "text", "eng.one");

		final String html = page("?Text=text&Sort=Date");
		assertContains(html, "Messages found: 51<");
		assertContains(html, ">subject 2.<");
		assertContainsNot(html, ">subject 1.<");
		assertContains(html, "Go to page (1 to 2):");
		assertContains(html, "max=\"2\" min=\"1\" name=\"Page\" type=\"number\" value=\"1\"");
		final Matcher next = Pattern.compile("href=\"/Freetalk/Search([^\"]*)\" rel=\"next\"").matcher(html);
		assertTrue(html, next.find());
		final String nextPage = next.group(1).replace("&amp;", "&");
		final Matcher until = Pattern.compile("Until=([0-9]+)").matcher(nextPage);
		assertTrue(nextPage, until.find());
		assertContains(html, "<input name=\"Until\" type=\"hidden\" value=\"" + until.group(1) + "\"");

		// The dates have a resolution of 1 ms
		while(CurrentTimeUTC.getInMillis() <= Long.parseLong(until.group(1)))
			Thread.sleep(1);
		receiveMessage(null, "subject new", "text", "eng.one");
		final String second = page(nextPage);
		assertContains(second, "Messages found: 51<");
		assertContains(second, ">subject 1.<");
		assertContainsNot(second, ">subject 2.<");
		assertContains(page("?Text=text"), "Messages found: 52<");
	}

	/** GET must not change anything: The messages which were found are still unread. */
	public void testMessagesStayUnread() throws Exception {
		receiveMessage(null, "subject", "text", "eng.one");
		assertContains(page("?Text=text"), "class=\"unread-marker\"");
		assertContains(page("?Text=text"), "class=\"unread-marker\"");
		for(BoardMessageLink link : mMessageManager.getSubscription(mReader, "eng.one").getAllMessages(true))
			assertFalse(link.wasRead());
	}

	public void testBusy() throws Exception {
		final HTMLNode parent = new HTMLNode("div");
		Thread.currentThread().interrupt(); // Then the queue does not wait
		try {
			SearchPage.addContent(parent, PAGE_MAKER, NewReplyPageTest.english(), mFreetalk, mReader, SearchFilterTest.parse("?Text=a"), mQueue);
		} finally {
			assertTrue(Thread.interrupted());
		}
		assertContains(parent.generate(), "Other searches are still running.");
	}
}
