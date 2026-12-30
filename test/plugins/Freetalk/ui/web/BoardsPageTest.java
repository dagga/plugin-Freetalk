/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageList;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTMessageURI;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.util.CurrentTimeUTC;

/** Tests the list of the subscribed boards, {@link BoardsPage#addBoards}, with a real database. */
public final class BoardsPageTest extends DatabaseBasedTest {

	private WoTMessageManager mMessageManager;
	private WoTOwnIdentity mReader;
	private WoTOwnIdentity mAuthor;
	private int mMessageListIndex = 0;
	private long mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;

	private WoTOwnIdentity createOwnIdentity(String requestSSK, String insertSSK, String nickname) throws Exception {
		final FreenetURI requestURI = new FreenetURI(requestSSK);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, new FreenetURI(insertSSK), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeWithoutCommit();
		return identity;
	}

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();
		mReader = createOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"reader");
		mAuthor = createOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"author");
		Persistent.checkedCommit(db, this);
	}

	private SubscribedBoard subscribe(String boardName) throws Exception {
		mMessageManager.getOrCreateBoard(boardName);
		return mMessageManager.subscribeToBoard(mReader, boardName);
	}

	/** Stores a message as if it was downloaded. */
	private WoTMessage receiveMessage(String boardName, WoTMessage thread, String title) throws Exception {
		final Set<Board> boards = new HashSet<Board>();
		final Board board = mMessageManager.getBoardByName(boardName);
		boards.add(board);
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final FreenetURI listURI = WoTMessageList.assembleURI(mAuthor.getRequestURI(), mMessageListIndex++);
		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		uri.initializeTransient(mFreetalk);
		final Date date = new Date(mLastMessageDate += 60 * 1000);

		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(uri.getMessageID()), freenetURI, board, date));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mAuthor, listURI, references);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		final WoTMessage message = WoTMessage.construct(mFreetalk, list, freenetURI, MessageID.construct(uri.getMessageID()),
			thread != null ? thread.getURI() : null, thread != null ? thread.getURI() : null, boards, board, mAuthor, title, date, "text", null);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message);
		return message;
	}

	/** @return The HTML without the spaces which indent it. */
	private String boardsHTML() {
		final HTMLNode parent = new HTMLNode("div");
		BoardsPage.addBoards(parent, mMessageManager, mReader, NewReplyPageTest.english());
		return parent.generate().replaceAll("\\s*\n\\s*", "");
	}

	private static void assertContains(String html, String text) {
		assertTrue(text + " is missing in:\n" + html, html.contains(text));
	}

	private static void assertContainsNot(String html, String text) {
		assertFalse(text + " is in:\n" + html, html.contains(text));
	}

	public void testNoSubscription() throws Exception {
		mMessageManager.getOrCreateBoard("eng.other");
		final String html = boardsHTML();
		assertContains(html, "<a href=\"/Freetalk/SelectBoards\">");
		assertContainsNot(html, "<table");
		assertContainsNot(html, "eng.other");
		assertContainsNot(html, "/Freetalk/Search"); // Nothing to search in
	}

	public void testSearchBox() throws Exception {
		subscribe("eng.one");
		subscribe("eng.two");
		final String html = boardsHTML();
		assertEquals("Once", 2, html.split("role=\"search\"", -1).length);
		assertTrue("Above the boards", html.indexOf("role=\"search\"") < html.indexOf("<table"));
	}

	public void testUnreadBoard() throws Exception {
		subscribe("eng.test");
		final WoTMessage thread = receiveMessage("eng.test", null, "First subject");
		final WoTMessage reply = receiveMessage("eng.test", thread, "Second <subject>");
		final String html = boardsHTML();

		assertContains(html, "class=\"unread-marker\"");
		assertContains(html, "class=\"name unread\"");
		assertContains(html, "href=\"/Freetalk/showBoard?name=eng.test\"");
		assertContains(html, "data-label=\"Messages\">2</td>");
		assertContains(html, "href=\"/Freetalk/showBoard?name=eng.test&amp;View=Unread#FirstUnreadThread\"");
		assertContains(html, "aria-label=\"Unread messages in eng.test: 2\"");

		// The latest message: its date, its subject as a link to it in its thread, and its author
		assertContains(html, WebPageImpl.formatDate(reply.getDate()) + "</time>");
		assertContains(html, "href=\"/Freetalk/showThread?BoardName=eng.test&amp;ThreadID=" + thread.getID() + "#" + reply.getID() + "\"");
		assertContains(html, ">Second &lt;subject&gt;</a>");
		assertContains(html, ">by author@");
		assertContainsNot(html, "First subject");
	}

	public void testReadBoard() throws Exception {
		final SubscribedBoard board = subscribe("eng.test");
		final WoTMessage thread = receiveMessage("eng.test", null, "Subject");
		board.getThreadLink(thread.getID()).markThreadAndRepliesAsReadAndCommit();
		final String html = boardsHTML();

		assertContains(html, "class=\"name\"");
		assertContains(html, "data-label=\"Unread\">0</td>");
		assertContains(html, "class=\"subject\"");
		assertContainsNot(html, "unread-marker");
		assertContainsNot(html, "#FirstUnreadThread");
	}

	public void testEmptyBoardsAreSortedByName() throws Exception {
		subscribe("fra.test");
		subscribe("eng.test");
		final String html = boardsHTML();
		assertTrue(html, html.indexOf(">eng.test<") > 0 && html.indexOf(">eng.test<") < html.indexOf(">fra.test<"));
		assertContains(html, "data-label=\"Latest message\">&ndash;</td>");
	}

	/** The subject may have 256 characters. The stylesheet cuts it where the column ends, the whole one is also the title of the link. */
	public void testLongSubject() throws Exception {
		subscribe("eng.test");
		final String subject = new String(new char[25]).replace("\0", "subject ").trim();
		receiveMessage("eng.test", null, subject);
		final String html = boardsHTML();
		assertContains(html, "title=\"" + subject + "\"");
		assertContains(html, ">" + subject + "</a></div></td>");
		assertContains(html, "<table class=\"list-table boards-table\"");
	}

	/** Tests {@link MenuUnreadMark}, here because it needs the same messages. */
	public void testMenuUnreadMark() throws Exception {
		final BaseL10n l10n = NewReplyPageTest.english();
		final MenuUnreadMark mark = new MenuUnreadMark(mMessageManager, mFreetalk.getConfig(), null);
		final SubscribedBoard board = subscribe("eng.test");
		mark.update();
		assertEquals("Forums\u2007", mark.getString(l10n, MenuUnreadMark.MENU_NAME));
		assertEquals("Message boards", mark.getString(l10n, MenuUnreadMark.MENU_TOOLTIP));

		receiveMessage("eng.test", null, "Subject");
		assertEquals("Forums\u2007", mark.getString(l10n, MenuUnreadMark.MENU_NAME)); // Does not use the database
		mark.update();
		assertEquals("Forums\u25CF", mark.getString(l10n, MenuUnreadMark.MENU_NAME));
		assertEquals("Message boards: there are unread messages", mark.getString(l10n, MenuUnreadMark.MENU_TOOLTIP));
		assertEquals("Log in", mark.getString(l10n, "WebInterface.DiscussionMenuItem.LogIn"));

		// The messages of the own identity which does not use the web interface do not count
		mark.setViewer(mAuthor.getID());
		mark.update();
		assertEquals("Forums\u2007", mark.getString(l10n, MenuUnreadMark.MENU_NAME));
		// Also after Freetalk was restarted, before the user opens a page of it
		assertEquals(mAuthor.getID(), Configuration.loadOrCreate(mFreetalk, db).getString(Configuration.WEB_INTERFACE_LAST_VIEWER));
		final MenuUnreadMark restarted = new MenuUnreadMark(mMessageManager, mFreetalk.getConfig(), null);
		restarted.update();
		assertEquals("Forums\u2007", restarted.getString(l10n, MenuUnreadMark.MENU_NAME));
		mark.setViewer(mReader.getID());
		mark.update();
		assertEquals("Forums\u25CF", mark.getString(l10n, MenuUnreadMark.MENU_NAME));

		for(final SubscribedBoard.BoardThreadLink thread : board.getUnreadThreads())
			thread.markThreadAndRepliesAsReadAndCommit();
		mark.update();
		assertEquals("Forums\u2007", mark.getString(l10n, MenuUnreadMark.MENU_NAME));
	}

}
