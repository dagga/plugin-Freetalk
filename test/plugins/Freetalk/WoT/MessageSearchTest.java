/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.identitiesReply;
import static plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.ownIdentitiesReply;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageSearch;
import plugins.Freetalk.MessageSearch.FoundMessage;
import plugins.Freetalk.MessageSearch.Result;
import plugins.Freetalk.MessageSearch.Sort;
import plugins.Freetalk.SearchText;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.SubscribedBoard.BoardReplyLink;
import plugins.Freetalk.SubscribedBoardChecks;
import plugins.Freetalk.WoT.WoTIdentityManagerGarbageCollectionTest.TestIdentity;
import plugins.Freetalk.util.CurrentTimeUTC;

import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;

/** The messages are stored as if they were fetched. The scores of their authors are set as in {@link WoTUnknownScoreTest}. */
public final class MessageSearchTest extends DatabaseBasedTest {

	private static final String BOARD1 = "eng.one";
	private static final String BOARD2 = "eng.two";
	private static final String BOARD3 = "eng.three";

	private WoTIdentityManager mIdentityManager;
	private WoTMessageManager mMessageManager;

	private TestIdentity mOwn;
	private TestIdentity mOtherOwn;
	private TestIdentity mAlice;
	private TestIdentity mBob;

	private int mMessageListIndex = 0;

	/** A message which was not stored yet, so replies to it can be stored before it. */
	private final class TestMessage {
		final TestIdentity mAuthor;
		final int mListIndex = mMessageListIndex++;
		final UUID mUUID = UUID.randomUUID();
		final Set<String> mBoards = new LinkedHashSet<String>();
		String mTitle = "title " + mListIndex;
		String mText = "text " + mListIndex;
		Date mDate = new Date(CurrentTimeUTC.getInMillis() - 60 * 60 * 1000 + mListIndex * 1000);
		TestMessage mThread = null;
		TestMessage mParent = null;

		TestMessage(TestIdentity author, String... boards) {
			mAuthor = author;
			mBoards.addAll(Arrays.asList(boards));
		}

		TestMessage title(String title) {
			mTitle = title;
			return this;
		}

		TestMessage text(String text) {
			mText = text;
			return this;
		}

		TestMessage date(String date) {
			mDate = Date.from(Instant.parse(date));
			return this;
		}

		TestMessage replyTo(TestMessage thread, TestMessage parent) {
			mThread = thread;
			mParent = parent;
			return this;
		}

		WoTMessageURI getURI() throws Exception {
			final WoTMessageURI uri = new WoTMessageURI(WoTMessageList.assembleURI(mAuthor.requestURI, mListIndex) + "#" + mUUID);
			uri.initializeTransient(mFreetalk);
			return uri;
		}

		String getID() throws Exception {
			return getURI().getMessageID();
		}

		TestMessage store() throws Exception {
			final Set<Board> boards = new LinkedHashSet<Board>();
			for(String name : mBoards)
				boards.add(mMessageManager.getOrCreateBoard(name));
			final Board firstBoard = boards.iterator().next();
			final WoTIdentity author = mIdentityManager.getIdentity(mAuthor.id);
			final MessageID id = MessageID.construct(getID());
			final FreenetURI uri = new FreenetURI("CHK@");
			final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>();
			for(Board board : boards)
				references.add(new MessageList.MessageReference(id, uri, board, mDate));
			final WoTMessageList list = new WoTMessageList(mFreetalk, author, WoTMessageList.assembleURI(mAuthor.requestURI, mListIndex), references);
			mMessageManager.onMessageListReceived(list);

			final WoTMessage message = WoTMessage.construct(mFreetalk, list, uri, id, mThread != null ? mThread.getURI() : null,
				mParent != null ? mParent.getURI() : null, new HashSet<Board>(boards), firstBoard, author, mTitle, mDate, mText, null);
			message.initializeTransient(mFreetalk);
			mMessageManager.onMessageReceived(message); // Also adds it to the subscribed boards, in the unit tests at once
			return this;
		}
	}

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		mIdentityManager.registerIdentityDeletedCallback(mMessageManager, true);

		mOwn = newIdentity("own");
		mOtherOwn = newIdentity("otherOwn");
		mAlice = newIdentity("Alice");
		mBob = newIdentity("Bob");
		poll(new TestIdentity[] { mAlice, mBob });
		subscribe(mOwn, BOARD1);
		subscribe(mOwn, BOARD2);
		subscribe(mOtherOwn, BOARD3);
	}

	private TestIdentity newIdentity(String nickname) {
		return new TestIdentity(InsertableClientSSK.createRandom(mRandom, "WoT"), nickname);
	}

	/** Simulates a poll of WoT, see {@link WoTUnknownScoreTest}. */
	private void poll(TestIdentity[] trusted, TestIdentity... distrusted) throws Exception {
		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		for(TestIdentity own : new TestIdentity[] { mOwn, mOtherOwn }) {
			snapshot.addReply(own.id, identitiesReply(100, trusted));
			snapshot.addReply(own.id, identitiesReply(-100, distrusted));
		}
		mIdentityManager.parseOwnIdentities(ownIdentitiesReply(mOwn, mOtherOwn));
		assertFalse(mIdentityManager.updateFetchedIdentities(snapshot, 0, CurrentTimeUTC.getInMillis(), true));
	}

	private void subscribe(TestIdentity own, String board) throws Exception {
		mMessageManager.getOrCreateBoard(board);
		mMessageManager.subscribeToBoard(mIdentityManager.getOwnIdentity(own.id), board);
	}

	private SubscribedBoard getSubscription(TestIdentity own, String board) throws Exception {
		return mMessageManager.getSubscription(mIdentityManager.getOwnIdentity(own.id), board);
	}

	private MessageSearch search() throws Exception {
		return new MessageSearch(mFreetalk, mIdentityManager.getOwnIdentity(mOwn.id));
	}

	private MessageSearch search(String text) throws Exception {
		return search().setText(new SearchText(text));
	}

	private static List<String> getIDs(Result result) {
		final List<String> ids = new ArrayList<String>();
		for(FoundMessage message : result.getMessages())
			ids.add(message.getMessage().getID());
		return ids;
	}

	private static void assertFound(MessageSearch search, TestMessage... expected) throws Exception {
		final List<String> ids = new ArrayList<String>();
		for(TestMessage message : expected)
			ids.add(message.getID());
		final Result result = search.search(1);
		assertEquals(ids, getIDs(result));
		assertEquals(expected.length, result.getCount());
	}

	private static List<String> getBoards(FoundMessage message) {
		final List<String> names = new ArrayList<String>();
		for(BoardMessageLink link : message.getLinks())
			names.add(link.getBoard().getName());
		return names;
	}

	public void testNoCriteria() throws Exception {
		assertFound(search());
		final TestMessage a = new TestMessage(mAlice, BOARD1).store();
		final TestMessage b = new TestMessage(mBob, BOARD2).store();
		assertFound(search(), b, a);
	}

	public void testText() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).text("L'\u00E9cole de Freenet").store();
		final TestMessage b = new TestMessage(mBob, BOARD2).text("100% of the Net\nwork").title("school").store();
		assertFound(search("net"), b, a);
		assertFound(search("\u00C9COLE"), a);
		assertFound(search("\"net work\" -\u00C9cole"), b);
		assertFound(search("100% OR freenet"), b, a);
		assertFound(search("_"));
		assertFound(search("school")); // Is only in the subject
		assertFound(search("title")); // Like this one
	}

	public void testTextWithoutWordsFindsNothing() throws Exception {
		new TestMessage(mAlice, BOARD1).text("- OR").store();
		assertFound(search("-"));
		assertFound(search("OR"));
		assertEquals(1, search("\"\"").search(3).getPage());
	}

	public void testSubject() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).title("L'\u00E9cole est finie").store();
		final TestMessage b = new TestMessage(mBob, BOARD2).title("Re: 100% -finie").store();
		assertFound(search().setSubject("finie"), b, a);
		assertFound(search().setSubject(" \u00C9COLE EST "), a);
		assertFound(search().setSubject("-finie"), b); // No operators
		assertFound(search().setSubject("%"), b);
		assertFound(search().setSubject("finie \u00E9cole"));
		assertFound(search().setSubject(" "), b, a);
	}

	public void testAuthorName() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).store();
		final TestMessage b = new TestMessage(mBob, BOARD1).store();
		assertFound(search().setAuthorName("LIC"), a);
		assertFound(search().setAuthorName("b"), b);
		assertFound(search().setAuthorName(""), b, a);
		assertFound(search().setAuthorName("carol"));
		assertFound(search().setAuthorName("alice@" + mAlice.id.substring(0, 5)), a);
		assertFound(search().setAuthorName(mAlice.id.substring(0, 10))); // Only the name is searched
	}

	/** Several identities can have the same name. */
	public void testAuthorID() throws Exception {
		final TestIdentity alice2 = newIdentity("Alice");
		poll(new TestIdentity[] { mAlice, mBob, alice2 });
		final TestMessage a = new TestMessage(mAlice, BOARD1).text("one").store();
		final TestMessage a2 = new TestMessage(alice2, BOARD1).text("one").store();
		final TestMessage reply = new TestMessage(alice2, BOARD1).replyTo(a, a).text("two").store();
		assertFound(search().setAuthorName("alice"), reply, a2, a);
		assertFound(search().setAuthorID(alice2.id), reply, a2);
		assertFound(search("one").setAuthorID(alice2.id), a2);
		assertFound(search().setAuthorID(mBob.id));
		assertFound(search().setAuthorID("unknown"));
	}

	public void testMessagesOfOwnIdentity() throws Exception {
		final TestMessage a = new TestMessage(mOwn, BOARD1).store();
		assertFound(search().setAuthorID(mOwn.id), a);
	}

	public void testBoard() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).store();
		final TestMessage b = new TestMessage(mAlice, BOARD2).store();
		assertFound(search().setBoard(getSubscription(mOwn, BOARD1)), a);
		assertFound(search().setBoard(getSubscription(mOwn, BOARD2)), b);
		assertFound(search().setBoard(getSubscription(mOtherOwn, BOARD3)));
	}

	public void testAllCriteriaMustMatch() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).title("one").text("two").date("2020-01-01T12:00:00Z").store();
		new TestMessage(mBob, BOARD1).title("one").text("two").date("2020-01-01T12:00:00Z").store();
		new TestMessage(mAlice, BOARD2).title("one").text("two").date("2020-01-01T12:00:00Z").store();
		new TestMessage(mAlice, BOARD1).title("-").text("two").date("2020-01-01T12:00:00Z").store();
		new TestMessage(mAlice, BOARD1).title("one").text("-").date("2020-01-01T12:00:00Z").store();
		new TestMessage(mAlice, BOARD1).title("one").text("two").date("2020-01-02T12:00:00Z").store();
		final LocalDate day = LocalDate.of(2020, 1, 1);
		assertFound(search("two").setSubject("one").setAuthorName("alice").setBoard(getSubscription(mOwn, BOARD1)).setDays(day, day, ZoneOffset.UTC), a);
	}

	public void testDaysAreIncluded() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD1).date("2020-03-01T23:59:59.999Z").store();
		final TestMessage b = new TestMessage(mAlice, BOARD1).date("2020-03-02T00:00:00Z").store();
		final TestMessage c = new TestMessage(mAlice, BOARD1).date("2020-03-03T23:59:59.999Z").store();
		final TestMessage d = new TestMessage(mAlice, BOARD1).date("2020-03-04T00:00:00Z").store();
		final LocalDate first = LocalDate.of(2020, 3, 2);
		final LocalDate last = LocalDate.of(2020, 3, 3);
		assertFound(search().setDays(first, last, ZoneOffset.UTC), c, b);
		assertFound(search().setDays(first, null, ZoneOffset.UTC), d, c, b);
		assertFound(search().setDays(null, last, ZoneOffset.UTC), c, b, a);
		assertFound(search().setDays(null, null, ZoneOffset.UTC), d, c, b, a);
		assertFound(search().setDays(last, first, ZoneOffset.UTC));
	}

	/** The day in the time zone of the user, also if it has 23 hours only. */
	public void testDaysInTimeZone() throws Exception {
		new TestMessage(mAlice, BOARD1).date("2020-03-28T22:59:59Z").store();
		final TestMessage a = new TestMessage(mAlice, BOARD1).date("2020-03-28T23:00:00Z").store();
		final TestMessage b = new TestMessage(mAlice, BOARD1).date("2020-03-29T21:59:59Z").store();
		new TestMessage(mAlice, BOARD1).date("2020-03-29T22:00:00Z").store();
		final LocalDate day = LocalDate.of(2020, 3, 29);
		assertFound(search().setDays(day, day, ZoneId.of("Europe/Paris")), b, a);
	}

	/** A reply makes links for its thread and its parent, which have a guessed title, date and author until these are downloaded. */
	public void testMessagesWhichWereNotDownloadedAreNotFound() throws Exception {
		final TestMessage thread = new TestMessage(mAlice, BOARD1);
		final TestMessage parent = new TestMessage(mAlice, BOARD1).replyTo(thread, thread);
		final TestMessage reply = new TestMessage(mBob, BOARD1).replyTo(thread, parent).title("guess").store();
		assertEquals(3, getSubscription(mOwn, BOARD1).messageCount());
		assertFound(search(), reply);
		assertFound(search().setSubject("guess"), reply);
		assertFound(search().setAuthorID(mAlice.id));

		parent.store();
		assertFound(search(), reply, parent);
		thread.store();
		assertFound(search(), reply, parent, thread);
		assertFound(search().setSubject("guess"), reply);
	}

	public void testParent() throws Exception {
		final TestMessage thread = new TestMessage(mAlice, BOARD1);
		final TestMessage reply = new TestMessage(mBob, BOARD1).replyTo(thread, thread).store();
		assertNull(search().search(1).getMessages().get(0).getParent());
		thread.store();
		List<FoundMessage> messages = search().search(1).getMessages();
		assertEquals(reply.getID(), messages.get(0).getMessage().getID());
		assertEquals(thread.getID(), messages.get(0).getParent().getID());
		assertNull(messages.get(1).getParent());

		poll(new TestIdentity[] { mBob }, mAlice);
		SubscribedBoardChecks.validateAllWantedMessages(mMessageManager, getSubscription(mOwn, BOARD1),
			new Date(CurrentTimeUTC.getInMillis() + TimeUnit.DAYS.toMillis(2)));
		messages = search().search(1).getMessages();
		assertEquals(1, messages.size());
		assertNull("The user must not see it", messages.get(0).getParent());
	}

	public void testMessagesOfDistrustedAuthorsAreNotFound() throws Exception {
		final TestMessage thread = new TestMessage(mAlice, BOARD1).text("spam").store();
		final TestMessage alone = new TestMessage(mAlice, BOARD2).text("spam").store();
		final TestMessage reply = new TestMessage(mBob, BOARD1).replyTo(thread, thread).text("no spam").store();
		assertFound(search("spam"), reply, alone, thread);

		poll(new TestIdentity[] { mBob }, mAlice);
		final Date later = new Date(CurrentTimeUTC.getInMillis() + TimeUnit.DAYS.toMillis(2));
		for(String board : new String[] { BOARD1, BOARD2 })
			SubscribedBoardChecks.validateAllWantedMessages(mMessageManager, getSubscription(mOwn, board), later);
		assertEquals("The thread is still there because of its reply", 2, getSubscription(mOwn, BOARD1).messageCount());
		assertFound(search("spam"), reply);
		assertFound(search().setAuthorID(mAlice.id));
		assertFound(search().setAuthorName("alice"));

		new TestMessage(mAlice, BOARD1).text("new spam").store(); // Is hidden from the start
		assertFound(search("spam"), reply);

		poll(new TestIdentity[] { mAlice, mBob });
		for(String board : new String[] { BOARD1, BOARD2 })
			SubscribedBoardChecks.retryAllUnwantedMessages(mMessageManager, getSubscription(mOwn, board), later);
		assertEquals(4, search("spam").search(1).getCount());
	}

	/** The subscriptions of another own identity do not matter. */
	public void testOnlySubscribedBoards() throws Exception {
		new TestMessage(mAlice, BOARD3).store();
		assertFound(search());
		final TestMessage both = new TestMessage(mAlice, BOARD3, BOARD1).store();
		assertFound(search(), both);
		assertEquals(Collections.singletonList(BOARD1), getBoards(search().search(1).getMessages().get(0)));

		mMessageManager.unsubscribeFromBoard(mIdentityManager.getOwnIdentity(mOwn.id), BOARD1);
		assertFound(search());
	}

	public void testMessageInSeveralBoardsIsFoundOnce() throws Exception {
		final TestMessage a = new TestMessage(mAlice, BOARD2, BOARD1).store();
		assertFound(search(), a);
		assertEquals(Arrays.asList(BOARD1, BOARD2), getBoards(search().search(1).getMessages().get(0)));

		assertFound(search().setBoard(getSubscription(mOwn, BOARD2)), a);
		assertEquals("All boards are shown", Arrays.asList(BOARD1, BOARD2),
			getBoards(search().setBoard(getSubscription(mOwn, BOARD2)).search(1).getMessages().get(0)));
	}

	/** Somebody replies to a reply as if it was a thread. Then the board has the reply twice. */
	public void testForkedThreadIsFoundOnce() throws Exception {
		final TestMessage thread = new TestMessage(mAlice, BOARD1).store();
		final TestMessage reply = new TestMessage(mAlice, BOARD1).replyTo(thread, thread).store();
		final TestMessage fork = new TestMessage(mBob, BOARD1).replyTo(reply, reply).store();
		assertEquals(4, getSubscription(mOwn, BOARD1).messageCount());
		assertFound(search(), fork, reply, thread);

		final List<FoundMessage> messages = search().search(1).getMessages();
		assertEquals(1, messages.get(1).getLinks().size());
		assertTrue(messages.get(1).getLinks().get(0) instanceof BoardReplyLink);
		assertEquals("In its original thread", thread.getID(), messages.get(1).getLinks().get(0).getThreadID());
		assertEquals(reply.getID(), messages.get(0).getLinks().get(0).getThreadID());
	}

	public void testSort() throws Exception {
		final TestMessage a = new TestMessage(mBob, BOARD2).title("b").store();
		final TestMessage b = new TestMessage(mAlice, BOARD1).title("C").store();
		final TestMessage c = new TestMessage(mBob, BOARD1, BOARD2).title("a").store();
		final TestMessage d = new TestMessage(mAlice, BOARD2).title("B").store();
		assertFound(search().setSort(Sort.Date, true), d, c, b, a);
		assertFound(search().setSort(Sort.Date, false), a, b, c, d);
		// The newest is the first one of those which are equal
		assertFound(search().setSort(Sort.Board, false), c, b, d, a);
		assertFound(search().setSort(Sort.Board, true), d, a, c, b);
		assertFound(search().setSort(Sort.Subject, false), c, d, a, b);
		assertFound(search().setSort(Sort.Subject, true), b, d, a, c);
		assertFound(search().setSort(Sort.Author, false), d, b, c, a);
		assertFound(search().setSort(Sort.Author, true), c, a, d, b);
	}

	private void storeMessages(int count) throws Exception {
		for(int i = 0; i < count; ++i)
			new TestMessage(mAlice, BOARD1).title("same").date("2020-01-01T00:00:00Z").store();
	}

	/** All are equal, so the order depends only on the ID. */
	public void testPages() throws Exception {
		storeMessages(MessageSearch.PAGE_SIZE + 1);
		for(Sort sort : Sort.values()) {
			final List<String> ids = new ArrayList<String>();
			for(int page = 1; page <= 2; ++page) {
				final Result result = search().setSort(sort, true).search(page);
				assertEquals(MessageSearch.PAGE_SIZE + 1, result.getCount());
				assertEquals(page, result.getPage());
				assertEquals(page == 1 ? MessageSearch.PAGE_SIZE : 1, result.getMessages().size());
				ids.addAll(getIDs(result));
			}
			assertEquals(MessageSearch.PAGE_SIZE + 1, new HashSet<String>(ids).size());
		}

		assertEquals(2, search().search(3).getPage());
		assertEquals(1, search().search(Integer.MAX_VALUE).getMessages().size());
		assertEquals(1, search("absent").search(4).getPage());
	}

	public void testPagesDoNotChangeWhenMessagesArrive() throws Exception {
		storeMessages(MessageSearch.PAGE_SIZE);
		final TestMessage thread = new TestMessage(mAlice, BOARD1).date("2020-06-01T00:00:00Z");
		new TestMessage(mBob, BOARD1).replyTo(thread, thread).date("2020-06-02T00:00:00Z").store();
		final Result first = search().search(1);
		final Result second = search().setArrivedUntil(first.getArrivedUntil()).search(2);
		assertEquals(MessageSearch.PAGE_SIZE + 1, first.getCount());

		Thread.sleep(2); // So the date of the new messages is different
		thread.store(); // The board had a link for it before the first page
		new TestMessage(mBob, BOARD1).store();
		new TestMessage(mBob, BOARD2, BOARD1).date("2019-01-01T00:00:00Z").store();

		assertEquals(getIDs(first), getIDs(search().setArrivedUntil(first.getArrivedUntil()).search(1)));
		final Result secondAgain = search().setArrivedUntil(first.getArrivedUntil()).search(2);
		assertEquals(getIDs(second), getIDs(secondAgain));
		assertEquals(MessageSearch.PAGE_SIZE + 1, secondAgain.getCount());
		assertEquals(first.getArrivedUntil(), secondAgain.getArrivedUntil());
		assertEquals(MessageSearch.PAGE_SIZE + 4, search().search(1).getCount());
	}

	/** A clock which was wrong must not hide messages on the second page which are on the first one. */
	public void testMessagesFromTheFuture() throws Exception {
		final TestMessage message = new TestMessage(mAlice, BOARD1).store();
		final SubscribedBoard board = getSubscription(mOwn, BOARD1);
		final BoardMessageLink link = board.getThreadLink(message.getID());
		final Date future = new Date(CurrentTimeUTC.getInMillis() + TimeUnit.DAYS.toMillis(1000));
		for(Class<?> c = link.getClass(); c != null; c = c.getSuperclass()) {
			if(c.getSimpleName().equals("Persistent")) {
				final java.lang.reflect.Field field = c.getDeclaredField("mCreationDate");
				field.setAccessible(true);
				field.set(link, future);
			}
		}
		link.storeAndCommit();

		final Result result = search().search(1);
		assertEquals(1, result.getCount());
		assertEquals(future, result.getArrivedUntil());
		assertEquals(1, search().setArrivedUntil(result.getArrivedUntil()).search(1).getCount());
	}

	public void testDeletedMessagesAreNotFound() throws Exception {
		final TestMessage thread = new TestMessage(mAlice, BOARD1, BOARD2).store();
		final TestMessage reply = new TestMessage(mBob, BOARD1).replyTo(thread, thread).store();
		assertFound(search(), reply, thread);
		mMessageManager.deleteMessagesOfIdentity(mIdentityManager.getIdentity(mAlice.id));
		assertFound(search(), reply);
	}

	/** The fetching of messages holds these locks, and must not wait for a search either. */
	public void testDoesNotNeedTheLocksOfTheManagers() throws Exception {
		final TestMessage message = new TestMessage(mAlice, BOARD1).store();
		final MessageSearch search = search("text").setAuthorName("alice").setSort(Sort.Author, false);
		final SubscribedBoard board = getSubscription(mOwn, BOARD1);
		final CountDownLatch locked = new CountDownLatch(1);
		final CountDownLatch finished = new CountDownLatch(1);
		final boolean[] inTime = new boolean[1];
		final Thread thread = new Thread(() -> {
			synchronized(mIdentityManager) {
			synchronized(mMessageManager) {
			synchronized(board) {
				locked.countDown();
				try {
					inTime[0] = finished.await(30, TimeUnit.SECONDS);
				} catch(InterruptedException e) { }
			}
			}
			}
		});
		thread.start();
		locked.await();
		assertFound(search, message);
		finished.countDown();
		thread.join();
		assertTrue("The search waited for a lock", inTime[0]);
	}

}
