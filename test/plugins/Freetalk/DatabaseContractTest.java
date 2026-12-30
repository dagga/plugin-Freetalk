/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import org.junit.Ignore;

import plugins.Freetalk.MessageList.MessageListFetchFailedMarker;
import plugins.Freetalk.MessageList.MessageReference;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.SubscribedBoard.BoardThreadLink;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import plugins.Freetalk.WoT.WoTOwnMessageList;
import plugins.Freetalk.database.Constraint;
import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.DatabaseListener;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.tasks.NewBoardTask;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.util.MimeType;

import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;

/**
 * Tests what the rest of Freetalk relies on when it uses a {@link Database}. There is a subclass for each implementation, which chooses it
 * with {@link #openFreetalk(String)}.
 *
 * Only contains behaviour which each implementation must have: What one does beyond that, for example how it sorts null, is not tested.
 *
 * The objects are of the classes which Freetalk stores, since an implementation may only support these.
 */
@Ignore("Is abstract.")
public abstract class DatabaseContractTest extends DatabaseBasedTest {

	/* Construction of objects. None of these functions stores something. */

	private static <T extends Persistent> T initialize(Freetalk freetalk, T object) {
		object.initializeTransient(freetalk);
		return object;
	}

	private WoTIdentity newIdentity(String nickname) {
		final FreenetURI requestURI = InsertableClientSSK.createRandom(mRandom, "WebOfTrust").getURI();
		return initialize(mFreetalk, new WoTIdentity(WoTIdentity.getIDFromURI(requestURI), requestURI, nickname));
	}

	private WoTOwnIdentity newOwnIdentity(String nickname) {
		final InsertableClientSSK key = InsertableClientSSK.createRandom(mRandom, "WebOfTrust");
		final FreenetURI requestURI = key.getURI();
		return initialize(mFreetalk,
			new WoTOwnIdentity(WoTIdentity.getIDFromURI(requestURI), requestURI, key.getInsertURI(), nickname));
	}

	/** @param name Not validated, so it can be any String. */
	private Board newBoard(String name) throws Exception {
		final Board board = initialize(mFreetalk, new Board("eng.test", "description", false));
		set(board, "mName", name);
		return board;
	}

	/** Its description by the subscriber is null. */
	private SubscribedBoard newSubscribedBoard(Board parentBoard, OwnIdentity subscriber) throws Exception {
		return initialize(mFreetalk, new SubscribedBoard(parentBoard, subscriber));
	}

	/** A link of a thread which was not downloaded yet: Its message and the date of its next wanted-check are null. */
	private BoardThreadLink newThreadLink(SubscribedBoard storedBoard, int index) {
		final String threadID = UUID.randomUUID() + "@" + newIdentity("author").getID();
		final BoardThreadLink link = initialize(mFreetalk,
			new BoardThreadLink(storedBoard, threadID, "title", new Date(1000), Integer.MAX_VALUE));
		link.mIndex = index;
		return link;
	}

	private MessageReference newReference(Board board, Date date) throws Exception {
		return initialize(mFreetalk, new MessageReference(
			Message.MessageID.constructRandomID(newIdentity("author")), new FreenetURI("CHK@"), board, date));
	}

	private WoTOwnMessageList newMessageList(OwnIdentity author, long index, MessageReference... references) {
		final WoTOwnMessageList list = initialize(mFreetalk, new WoTOwnMessageList(author, index));
		for(MessageReference reference : references) {
			reference.setMessageList(list);
			list.mMessages.add(reference);
		}
		return list;
	}

	/** Its URI and its message list are null. */
	private WoTOwnMessage newMessage(String title, OwnIdentity author, List<Message.Attachment> attachments, Board... boards)
			throws Exception {
		return initialize(mFreetalk, WoTOwnMessage.construct(mFreetalk, null, null, new HashSet<Board>(Arrays.asList(boards)), null,
			author, title, new Date(1000), "text", attachments));
	}

	private Message.Attachment newAttachment(String filename) throws Exception {
		return initialize(mFreetalk, new Message.Attachment(new FreenetURI(
			"CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/" + filename),
			new MimeType("text/plain"), 1234));
	}

	private MessageListFetchFailedMarker newMarker(Date dateOfNextRetry) {
		return initialize(mFreetalk, new MessageListFetchFailedMarker(newMessageList(newOwnIdentity("author"), 0),
			FetchFailedMarker.Reason.DataNotFound, new Date(1000), dateOfNextRetry));
	}

	/** Its owner is null. */
	private NewBoardTask newTask(long deleteTime) throws Exception {
		final NewBoardTask task = initialize(mFreetalk, new NewBoardTask(newBoard("eng.test")));
		set(task, "mDeleteTime", deleteTime);
		return task;
	}

	private IdentityStatistics newStatistics(Identity identity) {
		return initialize(mFreetalk, new IdentityStatistics(identity));
	}


	/* Access to the fields without a getter: The getters activate the object. */

	private static Field field(Object object, String name) throws Exception {
		for(Class<?> c = object.getClass(); c != null; c = c.getSuperclass()) {
			for(Field field : c.getDeclaredFields()) {
				if(field.getName().equals(name)) {
					field.setAccessible(true);
					return field;
				}
			}
		}
		throw new NoSuchFieldException(name);
	}

	private static Object get(Object object, String field) throws Exception {
		return field(object, field).get(object);
	}

	private static void set(Object object, String field, Object value) throws Exception {
		field(object, field).set(object, value);
	}


	/* Access to the database */

	private void storeAll(Object... objects) {
		for(Object object : objects)
			db.store(object);
	}

	private void commit() {
		synchronized(Persistent.transactionLock(db)) {
			db.commit();
		}
	}

	private void rollback() {
		synchronized(Persistent.transactionLock(db)) {
			db.rollback();
		}
	}

	private void commitAndReopen() {
		commit();
		reopenDatabase();
	}

	private Query query(Class<?> c) {
		final Query q = db.query();
		q.constrain(c);
		return q;
	}

	/** @return A query of the objects of the class whose field equals the value. */
	private Query query(Class<?> c, String field, Object value) {
		final Query q = query(c);
		q.descend(field).constrain(value);
		return q;
	}

	/** @return A query of the objects of the class whose field refers to the object, or is null if the object is null. */
	private Query queryReferring(Class<?> c, String field, Object object) {
		final Query q = query(c);
		q.descend(field).constrain(object).identity();
		return q;
	}

	/** @return The only object which the query returns, with its transient fields set: The getters need them. */
	private <T> T single(Query q) {
		final ObjectSet<T> result = q.execute();
		assertEquals(1, result.size());
		final T object = result.next();
		((Persistent)object).initializeTransient(mFreetalk);
		return object;
	}

	/** @return The only object of the class. */
	private <T> T single(Class<T> c) {
		return this.<T>single(query(c));
	}

	private Board boardByName(String name) {
		return this.<Board>single(query(Board.class, "mName", name));
	}

	private int count(Class<?> c) {
		return query(c).execute().size();
	}

	/** Checks that the query returns exactly the given objects, in any order. */
	private static void assertResult(Query q, Object... expected) {
		final Set<Object> expectedSet = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
		expectedSet.addAll(Arrays.asList(expected));
		final Set<Object> actualSet = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
		final ObjectSet<Object> result = q.execute();
		for(Object object : result)
			actualSet.add(object);
		assertEquals(expectedSet, actualSet);
		assertEquals(expected.length, result.size());
	}

	/** Checks that the query returns exactly the given objects, in the given order. */
	private static void assertSortedResult(Query q, Object... expected) {
		final ObjectSet<Object> result = q.execute();
		assertEquals(expected.length, result.size());
		int i = 0;
		for(Object object : result)
			assertSame("Object number " + i, expected[i++], object);
		assertEquals(expected.length, i);
	}


	/* Queries of classes */

	public void testClassConstraintIncludesSubclasses() throws Exception {
		final Board board = newBoard("eng.a");
		final SubscribedBoard subscribedBoard = newSubscribedBoard(board, newOwnIdentity("subscriber"));
		storeAll(board, subscribedBoard);

		assertResult(query(Board.class), board, subscribedBoard);
		assertResult(query(SubscribedBoard.class), subscribedBoard);
	}

	public void testAbstractClassConstraint() throws Exception {
		final PersistentTask task = newTask(0);
		final WoTOwnMessageList list = newMessageList(newOwnIdentity("author"), 0);
		storeAll(task, list);

		assertResult(query(PersistentTask.class), task);
		assertResult(query(MessageList.class), list);
	}

	/** The interfaces do not extend {@link Persistent}. */
	public void testInterfaceConstraint() {
		final WoTIdentity identity = newIdentity("identity");
		final WoTOwnIdentity ownIdentity = newOwnIdentity("ownIdentity");
		storeAll(identity, ownIdentity);

		assertResult(query(Identity.class), identity, ownIdentity);
		assertResult(query(OwnIdentity.class), ownIdentity);
	}

	/** The objects which Freetalk stores itself at startup are included, collections are not. */
	public void testConstraintOfClassPersistentReturnsAllObjects() throws Exception {
		final Board board = newBoard("eng.a");
		final WoTOwnIdentity author = newOwnIdentity("author");
		final MessageReference reference = newReference(board, new Date(1000));
		final WoTOwnMessageList list = newMessageList(author, 0, reference);
		storeAll(board, author, reference, list);

		assertResult(query(Persistent.class), mFreetalk.getConfig(), board, author, reference, list);
	}

	public void testNegatedClassConstraint() throws Exception {
		final Board board = newBoard("eng.a");
		final WoTIdentity identity = newIdentity("identity");
		final WoTOwnIdentity ownIdentity = newOwnIdentity("ownIdentity");
		storeAll(board, newSubscribedBoard(board, ownIdentity), identity, ownIdentity);

		final Query boards = query(Board.class);
		boards.constrain(SubscribedBoard.class).not();
		assertResult(boards, board);

		final Query identities = query(Identity.class);
		identities.constrain(OwnIdentity.class).not();
		assertResult(identities, identity);
	}

	/** The constraint of a field can be between the constraints of the class. */
	public void testNegatedClassConstraintAfterFieldConstraint() throws Exception {
		final Board a = newBoard("eng.a");
		final Board b = newBoard("eng.b");
		final WoTOwnIdentity subscriber = newOwnIdentity("subscriber");
		storeAll(a, b, newSubscribedBoard(a, subscriber), newSubscribedBoard(b, subscriber));

		final Query q = query(Board.class, "mName", "eng.a");
		q.constrain(SubscribedBoard.class).not();
		assertResult(q, a);
	}

	public void testQueryOfClassOfWhichNothingWasStored() {
		for(Class<?> c : Arrays.<Class<?>>asList(Message.class, OwnIdentity.class, SubscribedBoard.class)) {
			final ObjectSet<Object> result = query(c).execute();
			assertEquals(0, result.size());
			assertTrue(result.isEmpty());
			assertFalse(result.hasNext());
			assertFalse(result.iterator().hasNext());
			assertTrue(result.toList().isEmpty());
		}
		assertResult(query(Board.class, "mName", "eng.a"));
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", null));
	}


	/* Queries of fields: Values */

	/** IDs are Base64, so they can differ by the case only. */
	public void testStringsAreComparedExactly() throws Exception {
		final String[] names = { "eng.e", "eng.E", "eng.e ", " eng.e", "eng.\u00e9", "eng.e\u0301", "eng.\u4e2d", "eng.\ud83d\ude00", "eng.%",
			"eng._", "eng.'" };
		final Board[] boards = new Board[names.length];
		for(int i = 0; i < names.length; ++i)
			db.store(boards[i] = newBoard(names[i]));

		for(int i = 0; i < names.length; ++i)
			assertResult(query(Board.class, "mName", names[i]), boards[i]);
		assertResult(query(Board.class, "mName", "eng"));

		commitAndReopen();
		for(String name : names)
			assertEquals(name, boardByName(name).getName());
	}

	/** The result is sorted as if there was a single value, and an object is returned once if its value is given twice. */
	public void testConstraintToOneOfSeveralValues() throws Exception {
		final Board a = newBoard("eng.a"), b = newBoard("eng.b"), c = newBoard("eng.c");
		storeAll(c, a, b);
		for(boolean reopened : new boolean[] { false, true }) {
			assertResult(query(Board.class, "mName", Arrays.asList("eng.a", "eng.c", "eng.d", "eng.a")), a, c);
			assertResult(query(Board.class, "mName", Collections.singleton("eng.b")), b);
			assertResult(query(Board.class, "mName", Collections.emptyList()));

			final Query q = query(Board.class, "mName", Arrays.asList("eng.c", "eng.a"));
			q.descend("mName").orderAscending();
			assertSortedResult(q, a, c);

			if(!reopened)
				commit();
		}

		for(boolean greater : new boolean[] { false, true }) {
			final Query q = query(Board.class);
			final Constraint constraint = q.descend("mName").constrain(Arrays.asList("eng.a"));
			if(greater)
				constraint.greater();
			else
				constraint.not();
			try {
				q.execute();
				fail("Not supported");
			} catch(UnsupportedOperationException e) { }
		}
	}

	/** Also of objects, and of a type which is stored as another one. */
	public void testConstraintToOneOfSeveralObjects() throws Exception {
		final WoTIdentity a = newIdentity("a"), b = newIdentity("b"), notStored = newIdentity("c");
		final IdentityStatistics ofA = newStatistics(a), ofB = newStatistics(b), ofNull = newStatistics(null);
		storeAll(a, b, ofA, ofB, ofNull);
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", Arrays.asList(a, b, notStored)), ofA, ofB);
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", Arrays.asList(b)), ofB);

		final Board board = newBoard("eng.a");
		final MessageReference first = newReference(board, new Date(1000)), second = newReference(board, new Date(2000));
		storeAll(board, first, second);
		assertResult(query(MessageReference.class, "mDate", Arrays.asList(new Date(2000), new Date(3000))), second);
	}

	public void testEmptyStringIsNotNull() throws Exception {
		final Board board = newBoard("eng.a");
		final SubscribedBoard withNull = newSubscribedBoard(board, newOwnIdentity("a"));
		final SubscribedBoard withEmpty = newSubscribedBoard(board, newOwnIdentity("b"));
		set(withEmpty, "mSubscriberDescription", "");
		storeAll(board, withNull, withEmpty);

		assertResult(queryReferring(SubscribedBoard.class, "mSubscriberDescription", null), withNull);
		assertResult(query(SubscribedBoard.class, "mSubscriberDescription", ""), withEmpty);

		commitAndReopen();
		assertEquals("", get(single(query(SubscribedBoard.class, "mSubscriberDescription", "")), "mSubscriberDescription"));
		assertNull(get(single(queryReferring(SubscribedBoard.class, "mSubscriberDescription", null)), "mSubscriberDescription"));
	}

	public void testNullString() throws Exception {
		final WoTOwnIdentity author = newOwnIdentity("author");
		final Board board = newBoard("eng.a");
		final WoTOwnMessage notInserted = newMessage("a", author, null, board);
		final WoTOwnMessage inserted = newMessage("b", author, null, board);
		inserted.mFreenetURI = "CHK@";
		storeAll(author, board, notInserted, inserted);

		assertResult(queryReferring(OwnMessage.class, "mFreenetURI", null), notInserted);
		assertResult(query(OwnMessage.class, "mFreenetURI", null), notInserted);

		final Query q = query(OwnMessage.class);
		q.descend("mFreenetURI").constrain(null).identity().not();
		assertResult(q, inserted);
	}

	/** Longer than the limit of 64 KB of some databases, and than {@link Message#MAX_MESSAGE_TEXT_LENGTH}. */
	public void testLongStringIsReadBack() throws Exception {
		final StringBuilder text = new StringBuilder();
		while(text.length() < 200 * 1000)
			text.append("Line ").append(text.length()).append(" \u00e9 \u4e2d \ud83d\ude00\r\n");
		final WoTOwnMessage message = newMessage("title", newOwnIdentity("author"), null, newBoard("eng.a"));
		message.mText = text.toString();
		db.store(message);

		commitAndReopen();
		assertEquals(text.toString(), single(WoTOwnMessage.class).getText());
	}

	public void testLongConstraints() throws Exception {
		final PersistentTask min = newTask(Long.MIN_VALUE);
		final PersistentTask zero = newTask(0);
		final PersistentTask one = newTask(1);
		final PersistentTask max = newTask(Long.MAX_VALUE);
		storeAll(max, one, min, zero);

		for(boolean reopened : new boolean[] { false, true }) {
			assertResult(query(PersistentTask.class, "mDeleteTime", 0L), zero);
			assertResult(query(PersistentTask.class, "mDeleteTime", Long.MAX_VALUE), max);
			assertResult(query(PersistentTask.class, "mDeleteTime", 2L));

			Query q = query(PersistentTask.class);
			q.descend("mDeleteTime").constrain(0L).greater();
			assertResult(q, one, max);

			q = query(PersistentTask.class);
			q.descend("mDeleteTime").constrain(1L).smaller();
			assertResult(q, min, zero);

			q = query(PersistentTask.class);
			q.descend("mDeleteTime").constrain(0L).greater().not();
			assertResult(q, min, zero);

			q = query(PersistentTask.class);
			q.descend("mDeleteTime").constrain(1L).smaller().not();
			assertResult(q, one, max);

			if(!reopened)
				commit();
		}
	}

	public void testIntConstraints() throws Exception {
		final SubscribedBoard board = newSubscribedBoard(newBoard("eng.a"), newOwnIdentity("subscriber"));
		db.store(board);
		final BoardThreadLink one = newThreadLink(board, 1);
		final BoardThreadLink two = newThreadLink(board, 2);
		final BoardThreadLink max = newThreadLink(board, Integer.MAX_VALUE);
		storeAll(max, one, two);

		assertResult(query(BoardMessageLink.class, "mIndex", 2), two);
		assertResult(query(BoardMessageLink.class, "mIndex", 3));

		Query q = query(BoardMessageLink.class);
		q.descend("mIndex").constrain(1).greater();
		assertResult(q, two, max);

		q = query(BoardMessageLink.class);
		q.descend("mIndex").constrain(2).smaller();
		assertResult(q, one);

		q = query(BoardMessageLink.class);
		q.descend("mIndex").constrain(1).greater().not();
		assertResult(q, one);

		q = query(BoardMessageLink.class);
		q.descend("mIndex").constrain(2).smaller().not();
		assertResult(q, two, max);
	}

	public void testBooleanConstraints() throws Exception {
		final WoTOwnIdentity author = newOwnIdentity("author");
		final WoTOwnMessageList waiting = newMessageList(author, 0);
		final WoTOwnMessageList running = newMessageList(author, 1);
		set(running, "mIsBeingInserted", true);
		final WoTOwnMessageList inserted = newMessageList(author, 2);
		set(inserted, "mWasInserted", true);
		storeAll(waiting, running, inserted);

		assertResult(query(OwnMessageList.class, "mWasInserted", false), waiting, running);
		assertResult(query(OwnMessageList.class, "mWasInserted", true), inserted);

		final Query q = query(OwnMessageList.class, "mWasInserted", false);
		q.descend("mIsBeingInserted").constrain(false);
		assertResult(q, waiting);
	}

	/** {@link FetchFailedMarker#DATE_OF_NEXT_RETRY_IF_LOST} is the largest long. Dates of messages come from the network. */
	public void testDateConstraints() {
		final MessageListFetchFailedMarker before1970 = newMarker(new Date(-1));
		final MessageListFetchFailedMarker first = newMarker(new Date(5000));
		final MessageListFetchFailedMarker second = newMarker(new Date(5001));
		final MessageListFetchFailedMarker lost = newMarker(new Date(FetchFailedMarker.DATE_OF_NEXT_RETRY_IF_LOST));
		storeAll(lost, second, before1970, first);

		assertResult(query(FetchFailedMarker.class, "mDateOfNextRetry", new Date(5000)), first);

		Query q = query(FetchFailedMarker.class);
		q.descend("mDateOfNextRetry").constrain(new Date(5000)).greater();
		assertResult(q, second, lost);

		q = query(FetchFailedMarker.class);
		q.descend("mDateOfNextRetry").constrain(new Date(5000)).smaller();
		assertResult(q, before1970);

		q = query(FetchFailedMarker.class);
		q.descend("mDateOfNextRetry").constrain(new Date(5000)).greater().not();
		assertResult(q, before1970, first);

		q = query(FetchFailedMarker.class);
		q.descend("mDateOfNextRetry").constrain(new Date(5000)).smaller().not();
		assertResult(q, first, second, lost);

		q = query(FetchFailedMarker.class);
		q.descend("mDateOfNextRetry").constrain(new Date(FetchFailedMarker.DATE_OF_NEXT_RETRY_IF_LOST)).smaller().not();
		assertResult(q, lost);

		commitAndReopen();
		assertEquals(FetchFailedMarker.DATE_OF_NEXT_RETRY_IF_LOST,
			this.<FetchFailedMarker>single(query(FetchFailedMarker.class, "mDateOfNextRetry",
				new Date(FetchFailedMarker.DATE_OF_NEXT_RETRY_IF_LOST))).getDateOfNextRetry().getTime());
	}

	/**
	 * Other than in SQL, not() inverts the result for null, too: greater().not() includes the objects whose field is null. For smaller().not()
	 * this is undefined.
	 */
	public void testNullDateIsNeitherGreaterNorSmaller() throws Exception {
		final SubscribedBoard board = newSubscribedBoard(newBoard("eng.a"), newOwnIdentity("subscriber"));
		db.store(board);
		final BoardThreadLink withNull = newThreadLink(board, 1);
		final BoardThreadLink due = newThreadLink(board, 2);
		due.mNextWantedCheckDate = new Date(5000);
		final BoardThreadLink notDue = newThreadLink(board, 3);
		notDue.mNextWantedCheckDate = new Date(5001);
		storeAll(withNull, due, notDue);

		Query q = query(BoardMessageLink.class);
		q.descend("mNextWantedCheckDate").constrain(new Date(5000)).greater();
		assertResult(q, notDue);

		q = query(BoardMessageLink.class);
		q.descend("mNextWantedCheckDate").constrain(new Date(5001)).smaller();
		assertResult(q, due);

		q = query(BoardMessageLink.class);
		q.descend("mNextWantedCheckDate").constrain(new Date(5000)).greater().not();
		assertResult(q, withNull, due);

		q.descend("mNextWantedCheckDate").constrain(null).identity().not();
		assertResult(q, due);

		// As SubscribedBoard.getAllExpiredWantedMessages()
		q = queryReferring(BoardMessageLink.class, "mBoard", board);
		q.descend("mNextWantedCheckDate").constrain(new Date(5000)).greater().not();
		q.descend("mNextWantedCheckDate").constrain(null).identity().not();
		assertResult(q, due);
	}

	public void testAllConstraintsMustMatch() throws Exception {
		final SubscribedBoard board = newSubscribedBoard(newBoard("eng.a"), newOwnIdentity("subscriber"));
		final SubscribedBoard otherBoard = newSubscribedBoard(newBoard("eng.b"), newOwnIdentity("subscriber"));
		storeAll(board, otherBoard);
		final BoardThreadLink[] links = new BoardThreadLink[5];
		for(int i = 0; i < links.length; ++i)
			links[i] = newThreadLink(board, i);
		final BoardThreadLink ofOtherBoard = newThreadLink(otherBoard, 2);
		storeAll((Object[])links);
		db.store(ofOtherBoard);

		final Query q = queryReferring(BoardMessageLink.class, "mBoard", board);
		q.descend("mIndex").constrain(0).greater();
		q.descend("mIndex").constrain(4).smaller();
		assertResult(q, links[1], links[2], links[3]);
		q.descend("mThreadID").constrain(links[2].mThreadID);
		assertResult(q, links[2]);
		q.descend("mWasRead").constrain(true);
		assertResult(q);
	}


	/* Queries of fields: References */

	/** Only the same object matches, not one with equal fields. */
	public void testReferenceConstraint() {
		final WoTOwnIdentity a = newOwnIdentity("a");
		final WoTOwnIdentity equal = initialize(mFreetalk,
			new WoTOwnIdentity(a.getID(), a.getRequestURI(), a.getInsertURI(), a.getNickname()));
		final WoTIdentity b = newIdentity("b");
		final IdentityStatistics ofA = newStatistics(a);
		final IdentityStatistics ofEqual = newStatistics(equal);
		final IdentityStatistics ofB = newStatistics(b);
		final IdentityStatistics ofNull = newStatistics(null);
		storeAll(a, equal, b, ofA, ofEqual, ofB, ofNull);

		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", a), ofA);
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", equal), ofEqual);
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", b), ofB);
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", null), ofNull);

		final Query q = query(IdentityStatistics.class);
		q.descend("mIdentity").constrain(null).identity().not();
		assertResult(q, ofA, ofEqual, ofB);
	}

	/** {@link SubscribedBoard#getLatestMessage()} does not call {@link Constraint#identity()}, the result is the same for stored objects. */
	public void testReferenceConstraintWithoutIdentity() throws Exception {
		final Board parentBoard = newBoard("eng.a");
		final SubscribedBoard board = newSubscribedBoard(parentBoard, newOwnIdentity("a"));
		final SubscribedBoard otherBoard = newSubscribedBoard(parentBoard, newOwnIdentity("b"));
		storeAll(board, otherBoard);
		final BoardThreadLink link = newThreadLink(board, 1);
		storeAll(link, newThreadLink(otherBoard, 1));

		assertResult(query(BoardMessageLink.class, "mBoard", board), link);
	}

	/** An exception is allowed too. But it must not be the same as null. */
	public void testReferenceConstraintOfNotStoredObjectMatchesNothing() {
		final WoTIdentity deleted = newIdentity("deleted");
		storeAll(deleted, newStatistics(deleted), newStatistics(null));
		db.delete(deleted);

		for(WoTIdentity notStored : new WoTIdentity[] { newIdentity("notStored"), deleted }) {
			try {
				assertResult(queryReferring(IdentityStatistics.class, "mIdentity", notStored));
			} catch(RuntimeException e) {
				// Allowed
			}
			assertFalse(db.isStored(notStored));
		}
	}

	/** The query itself can be constrained to an object, for example for finding its duplicates. */
	public void testConstraintToObjectItself() {
		final WoTIdentity identity = newIdentity("a");
		final WoTIdentity duplicate = initialize(mFreetalk, new WoTIdentity(identity.getID(), identity.getRequestURI(), "b"));
		storeAll(identity, duplicate, newIdentity("c"));

		final Query q = query(WoTIdentity.class, "mID", identity.getID());
		q.constrain(identity).identity().not();
		assertResult(q, duplicate);
	}

	/** An object whose reference is null has no value there: Neither true nor false matches. */
	public void testConstraintOfFieldOfReferredObject() throws Exception {
		final Board subscribed = newBoard("eng.a");
		set(subscribed, "mHasSubscriptions", true);
		final Board notSubscribed = newBoard("eng.b");
		final MessageReference older = newReference(subscribed, new Date(1000));
		final MessageReference newer = newReference(subscribed, new Date(2000));
		final MessageReference ofNotSubscribed = newReference(notSubscribed, new Date(1500));
		final MessageReference withoutBoard = newReference(subscribed, new Date(1500));
		set(withoutBoard, "mBoard", null);
		storeAll(subscribed, notSubscribed, older, newer, ofNotSubscribed, withoutBoard);

		for(boolean committed : new boolean[] { false, true }) {
			Query q = query(MessageReference.class);
			q.descend("mBoard").descend("mHasSubscriptions").constrain(true);
			assertResult(q, older, newer);

			q = query(MessageReference.class);
			q.descend("mBoard").descend("mHasSubscriptions").constrain(false);
			assertResult(q, ofNotSubscribed);

			// As MessageManager.notDownloadedMessageIterator()
			q = query(MessageReference.class, "mWasDownloaded", false);
			q.descend("mDate").orderDescending();
			q.descend("mBoard").descend("mHasSubscriptions").constrain(true);
			assertSortedResult(q, newer, older);

			if(!committed)
				commit();
		}

		notSubscribed.setHasSubscriptions(true);
		db.store(notSubscribed);
		final Query q = query(MessageReference.class);
		q.descend("mBoard").descend("mHasSubscriptions").constrain(true);
		assertResult(q, older, newer, ofNotSubscribed);
	}


	/* Sorting */

	/**
	 * The order of {@link String#compareTo(String)}, without a language: Characters such as "-" are not ignored, upper case is before lower
	 * case. Only tested for ASCII.
	 */
	public void testSortByString() throws Exception {
		final String[] names = { "", "eng", "eng.10", "eng.9", "eng.B", "eng.a", "eng.a b", "eng.a-c", "eng.a.b", "eng.a_a", "eng.ab", "eng.b" };
		assertEquals(Arrays.asList(names), sorted(names));
		final Board[] boards = new Board[names.length];
		for(int i = 0; i < names.length; ++i)
			boards[i] = newBoard(names[i]);
		for(int i = 0; i < names.length; ++i)
			db.store(boards[(i * 5) % names.length]); // 5 and the length have no common divisor

		Query q = query(Board.class);
		q.descend("mName").orderAscending();
		assertSortedResult(q, (Object[])boards);

		Collections.reverse(Arrays.asList(boards));
		q = query(Board.class);
		q.descend("mName").orderDescending();
		assertSortedResult(q, (Object[])boards);
	}

	private static List<String> sorted(String[] strings) {
		final List<String> result = new ArrayList<String>(Arrays.asList(strings));
		Collections.sort(result);
		return result;
	}

	public void testSortByIntAndDate() throws Exception {
		final SubscribedBoard board = newSubscribedBoard(newBoard("eng.a"), newOwnIdentity("subscriber"));
		db.store(board);
		final BoardThreadLink a = newThreadLink(board, 2);
		a.mDate = new Date(-1);
		final BoardThreadLink b = newThreadLink(board, 10);
		b.mDate = new Date(9000);
		final BoardThreadLink c = newThreadLink(board, 1);
		c.mDate = new Date(10000);
		storeAll(b, a, c);

		Query q = query(BoardMessageLink.class);
		q.descend("mIndex").orderAscending();
		assertSortedResult(q, c, a, b);

		q = query(BoardMessageLink.class);
		q.descend("mIndex").orderDescending();
		assertSortedResult(q, b, a, c);

		q = query(BoardMessageLink.class);
		q.descend("mDate").orderAscending();
		assertSortedResult(q, a, b, c);

		q = query(BoardMessageLink.class);
		q.descend("mDate").orderDescending();
		assertSortedResult(q, c, b, a);
	}

	/** As PersistentTaskManager.getPendingTasks() */
	public void testSortByConstrainedField() throws Exception {
		final PersistentTask now = newTask(0);
		final PersistentTask soon = newTask(5000);
		final PersistentTask never = newTask(Long.MAX_VALUE);
		storeAll(never, soon, now);

		Query q = query(PersistentTask.class);
		q.descend("mDeleteTime").constrain(6000L).smaller();
		q.descend("mDeleteTime").orderAscending();
		assertSortedResult(q, now, soon);

		q = query(PersistentTask.class);
		q.descend("mDeleteTime").constrain(0L).greater();
		q.descend("mDeleteTime").orderDescending();
		assertSortedResult(q, never, soon);
	}

	/** The order of the objects with equal values is undefined, but none may be missing. */
	public void testSortByEqualValues() throws Exception {
		final Board[] boards = new Board[5];
		for(int i = 0; i < boards.length; ++i)
			db.store(boards[i] = newBoard("eng.a"));

		Query q = query(Board.class);
		q.descend("mName").orderAscending();
		assertResult(q, (Object[])boards);

		q = query(Board.class);
		q.descend("mName").orderDescending();
		assertResult(q, (Object[])boards);
	}

	/** Sorted by the field for which the order was set first. */
	public void testSortByTwoFields() throws Exception {
		final Board a1 = newBoard("eng.a");
		set(a1, "mNextFreeMessageIndex", 1);
		final Board a2 = newBoard("eng.a");
		set(a2, "mNextFreeMessageIndex", 2);
		final Board b1 = newBoard("eng.b");
		set(b1, "mNextFreeMessageIndex", 1);
		final Board b2 = newBoard("eng.b");
		set(b2, "mNextFreeMessageIndex", 2);
		storeAll(b1, a2, b2, a1);

		Query q = query(Board.class);
		q.descend("mName").orderAscending();
		q.descend("mNextFreeMessageIndex").orderDescending();
		assertSortedResult(q, a2, a1, b2, b1);

		q = query(Board.class);
		q.descend("mNextFreeMessageIndex").orderDescending();
		q.descend("mName").orderAscending();
		assertSortedResult(q, a2, b2, a1, b1);
	}


	/* Results of queries */

	private Board[] storeBoards(String... names) throws Exception {
		final Board[] result = new Board[names.length];
		for(int i = 0; i < names.length; ++i)
			db.store(result[i] = newBoard(names[i]));
		commit();
		return result;
	}

	private ObjectSet<Board> executeSortedByName() {
		final Query q = query(Board.class);
		q.descend("mName").orderAscending();
		return q.execute();
	}

	/** An iterator always starts at the first object, and neither it nor get() changes what next() returns. */
	public void testIteratorsAndNextAreIndependent() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b", "eng.c");
		final ObjectSet<Board> result = executeSortedByName();

		assertSame(boards[0], result.next());
		assertSame(boards[2], result.get(2));
		assertSame(boards[0], result.get(0));

		final Iterator<Board> first = result.iterator();
		final Iterator<Board> second = result.iterator();
		assertSame(boards[0], first.next());
		assertSame(boards[1], first.next());
		assertSame(boards[0], second.next());
		assertSame(boards[2], first.next());
		assertFalse(first.hasNext());
		assertTrue(second.hasNext());

		assertEquals(Arrays.asList(boards), result.toList());
		assertSame(boards[1], result.next());
		assertTrue(result.hasNext());
		assertTrue(result.hasNext());
		assertSame(boards[2], result.next());
		assertFalse(result.hasNext());
		assertEquals(3, result.size());
		assertFalse(result.isEmpty());
		assertEquals(Arrays.asList(boards), result.toList());
	}

	public void testNextAfterTheEndThrows() throws Exception {
		storeBoards("eng.a");
		final ObjectSet<Board> result = executeSortedByName();
		result.next();
		try {
			result.next();
			fail();
		} catch(RuntimeException e) {
			// Expected
		}

		final Iterator<Board> iterator = result.iterator();
		iterator.next();
		try {
			iterator.next();
			fail();
		} catch(RuntimeException e) {
			// Expected
		}

		for(int index : new int[] { -1, 1 }) {
			try {
				result.get(index);
				fail();
			} catch(IndexOutOfBoundsException e) {
				// Expected
			}
		}
	}

	/** The loops over a result change and store the objects, so that they do not match the query anymore. */
	public void testResultContainsTheObjectsWhichMatchedAtExecute() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b", "eng.c");
		final ObjectSet<Board> result = executeSortedByName();

		int i = 0;
		for(Board board : result) {
			assertSame(boards[i], board);
			set(board, "mName", "eng.x" + i);
			db.store(board);
			if(i == 0) {
				set(boards[1], "mName", "eng.0");
				db.store(boards[1]);
				db.store(newBoard("eng.bb"));
				commit();
			}
			++i;
		}
		assertEquals(3, i);
		assertEquals(3, result.size());
		assertEquals(4, count(Board.class));
	}

	/**
	 * The loops which delete the objects of a result commit after each one, and deleting one object can delete another one, for example of
	 * duplicate identities.
	 */
	public void testResultSkipsObjectsWhichWereDeletedMeanwhile() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b", "eng.c", "eng.d");
		final ObjectSet<Board> result = executeSortedByName();
		final List<Board> iterated = new ArrayList<Board>();
		for(Board board : result) {
			iterated.add(board);
			if(board == boards[0]) {
				db.delete(boards[0]);
				db.delete(boards[1]);
				db.delete(boards[3]);
				commit();
			}
		}
		assertEquals(Arrays.asList(boards[0], boards[2]), iterated);

		iterated.clear();
		while(result.hasNext())
			iterated.add(result.next());
		assertEquals(Arrays.asList(boards[2]), iterated);
	}

	/** {@link plugins.Freetalk.tasks.PersistentTaskManager} does this. */
	public void testQueryCanBeExecutedAgain() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b");
		final Query q = query(Board.class);
		q.descend("mName").constrain("eng.a").greater().not();
		assertResult(q, boards[0]);

		db.delete(boards[0]);
		set(boards[1], "mName", "eng.a");
		db.store(boards[1]);
		assertResult(q, boards[1]);
	}


	/* Identity of the objects in memory */

	public void testSameInstanceIsReturnedWhileItIsReferenced() throws Exception {
		final WoTIdentity identity = newIdentity("identity");
		final IdentityStatistics statistics = newStatistics(identity);
		storeAll(identity, statistics);
		assertSame(identity, single(WoTIdentity.class));

		commit();
		db.purge();
		assertSame(identity, single(WoTIdentity.class));
		assertSame(statistics, single(IdentityStatistics.class));

		final String id = identity.getID(); // The getters do not work anymore after the database was closed
		reopenDatabase();
		final IdentityStatistics readStatistics = single(IdentityStatistics.class);
		final WoTIdentity readIdentity = single(WoTIdentity.class);
		assertNotSame(statistics, readStatistics);
		assertNotSame(identity, readIdentity);
		assertSame(readIdentity, readStatistics.getIdentity());
		assertSame(readIdentity, single(query(WoTIdentity.class, "mID", id)));
	}

	/** An unused object may be deleted by the garbage collector: Then it is read again, without the changes which were not stored. */
	public void testPurgeForgetsObjectsWhichAreNotReferenced() throws Exception {
		storeBoards("eng.a");
		set(boardByName("eng.a"), "mName", "eng.b");
		db.purge();
		assertEquals("eng.a", get(single(Board.class), "mName"));
	}

	public void testPurgeKeepsUncommittedChanges() throws Exception {
		storeBoards("eng.a");
		renameWithoutCommit("eng.a", "eng.b");
		db.store(newBoard("eng.c"));
		db.purge();
		assertEquals(2, count(Board.class));
		assertEquals("eng.b", get(boardByName("eng.b"), "mName"));
		assertEquals("eng.c", get(boardByName("eng.c"), "mName"));
	}

	/** A function of its own so no local variable of the test refers to the board. */
	private void renameWithoutCommit(String oldName, String newName) throws Exception {
		final Board board = boardByName(oldName);
		set(board, "mName", newName);
		db.store(board);
	}

	public void testGetID() throws Exception {
		final Board board = newBoard("eng.a");
		assertEquals(0, db.getID(board));
		assertEquals(0, db.getID(null));

		db.store(board);
		final long id = db.getID(board);
		assertTrue(id != 0);
		final Board otherBoard = newBoard("eng.b");
		db.store(otherBoard);
		assertTrue(id != db.getID(otherBoard));

		board.setDescription("changed");
		db.store(board);
		commit();
		assertEquals(id, db.getID(board));

		db.delete(board);
		commit(); // An implementation may keep the ID until then
		assertEquals(0, db.getID(board));
	}


	/* Activation */

	public void testReferredObjectsAreInactiveUntilActivated() throws Exception {
		final WoTOwnIdentity subscriber = newOwnIdentity("subscriber");
		final Board parentBoard = newBoard("eng.a");
		final SubscribedBoard board = newSubscribedBoard(parentBoard, subscriber);
		storeAll(subscriber, parentBoard, board);
		db.store(newThreadLink(board, 1));
		commitAndReopen();

		final BoardThreadLink link = single(BoardThreadLink.class);
		assertEquals(1, link.mIndex); // Returned by a query, so it is active
		assertNotNull(link.mBoard);
		assertNull(get(link.mBoard, "mName"));
		assertEquals(0, get(link.mBoard, "mNextFreeMessageIndex"));
		assertNull(get(link.mBoard, "mSubscriber"));
		assertTrue(db.isStored(link.mBoard));
		assertTrue(db.getID(link.mBoard) != 0);

		db.activate(link, 1); // It is active already
		assertNull(get(link.mBoard, "mName"));

		db.activate(link.mBoard, 1);
		assertEquals("eng.a", get(link.mBoard, "mName"));
		assertEquals(1, get(link.mBoard, "mNextFreeMessageIndex"));
		assertNull(get(get(link.mBoard, "mSubscriber"), "mNickname"));
	}

	/** Activating deeper than 1 also activates what is behind objects which are active already. */
	public void testActivationDepth() throws Exception {
		final SubscribedBoard board = newSubscribedBoard(newBoard("eng.a"), newOwnIdentity("subscriber"));
		db.store(board);
		db.store(newThreadLink(board, 1));
		commitAndReopen();

		final BoardThreadLink link = single(BoardThreadLink.class);
		db.activate(link, 2);
		assertEquals("eng.a", get(link.mBoard, "mName"));
		db.activate(link, 3);
		assertEquals("subscriber", get(get(link.mBoard, "mSubscriber"), "mNickname"));
	}

	/** Each getter activates the object, so it must not undo changes which were not stored yet. */
	public void testActivationKeepsChangesWhichWereNotStored() throws Exception {
		final IdentityStatistics statistics = newStatistics(newIdentity("a"));
		db.store(statistics);
		commitAndReopen();

		final IdentityStatistics read = single(IdentityStatistics.class);
		final WoTIdentity identity = (WoTIdentity)read.getIdentity();
		db.activate(identity, 1);
		set(identity, "mNickname", "changed");
		set(read, "mHighestFetchedMessageListIndex", 5L);
		db.activate(identity, 1);
		db.activate(read, 1);
		db.activate(read, 2);
		assertEquals("changed", get(identity, "mNickname"));
		assertEquals(5L, get(read, "mHighestFetchedMessageListIndex"));
	}

	public void testActivationOfNullAndNotStoredObjects() throws Exception {
		db.activate(null, 1);
		db.activate(null, 2);

		final IdentityStatistics statistics = newStatistics(newIdentity("a"));
		db.activate(statistics, 1);
		db.activate(statistics, 2);
		assertEquals("a", get(statistics.getIdentity(), "mNickname"));
		assertFalse(db.isStored(statistics));
		assertFalse(db.isStored(statistics.getIdentity()));
	}

	/** The getters of a deleted object are used, for example for logging, and since it is stored again. */
	public void testDeletedObjectKeepsItsFields() throws Exception {
		final IdentityStatistics statistics = newStatistics(newIdentity("a"));
		db.store(statistics);
		commit();

		db.delete(statistics.getIdentity());
		db.delete(statistics);
		for(boolean committed : new boolean[] { false, true }) {
			db.activate(statistics, 1);
			db.activate(statistics, 2);
			assertEquals("a", ((WoTIdentity)statistics.getIdentity()).getNickname());
			assertFalse(db.isStored(statistics));
			if(!committed)
				commit();
		}
	}


	/* Storing */

	public void testIsStored() throws Exception {
		final Board board = newBoard("eng.a");
		assertFalse(db.isStored(board));
		assertFalse(db.isStored(null));

		db.store(board);
		assertTrue(db.isStored(board));
		commit();
		assertTrue(db.isStored(board));

		db.delete(board);
		assertFalse(db.isStored(board));
		commit();
		assertFalse(db.isStored(board));
	}

	public void testStoreOfStoredObjectUpdatesIt() throws Exception {
		final Board board = newBoard("eng.a");
		db.store(board);
		set(board, "mName", "eng.b");
		db.store(board);
		assertResult(query(Board.class), board);
		commit();

		set(board, "mName", "eng.c");
		set(board, "mDescription", null);
		db.store(board);
		assertResult(query(Board.class), board);

		commitAndReopen();
		assertEquals("eng.c", single(Board.class).getName());
		assertNull(get(single(Board.class), "mDescription"));
	}

	/** Queries only know what is stored, but the returned object is the one in memory, with its changes. */
	public void testQueriesUseTheStoredValuesNotTheOnesInMemory() throws Exception {
		final Board board = newBoard("eng.a");
		db.store(board);
		set(board, "mName", "eng.b");

		assertResult(query(Board.class, "mName", "eng.b"));
		assertResult(query(Board.class, "mName", "eng.a"), board);
		assertEquals("eng.b", board.getName());

		db.store(board);
		assertResult(query(Board.class, "mName", "eng.b"), board);
		assertResult(query(Board.class, "mName", "eng.a"));
	}

	/**
	 * The {@link MessageReference}s and {@link Message.Attachment}s are stored before the {@link MessageList} or {@link Message} to which they
	 * refer, whose fields refer to them.
	 */
	public void testStoreAlsoStoresReferredObjectsWhichAreNotStored() throws Exception {
		final Board board = newBoard("eng.a");
		final WoTOwnIdentity author = newOwnIdentity("author");
		storeAll(board, author);
		final MessageReference reference = newReference(board, new Date(1000));
		final MessageReference otherReference = newReference(board, new Date(2000));
		final WoTOwnMessageList list = newMessageList(author, 5, reference, otherReference);

		db.store(reference);
		assertTrue(db.isStored(reference));
		assertTrue(db.isStored(list));
		db.store(otherReference);
		db.storeCollection(list.mMessages, 1);
		db.store(list);
		assertResult(query(MessageList.class), list);
		assertResult(queryReferring(MessageReference.class, "mMessageList", list), reference, otherReference);

		commitAndReopen();
		final WoTOwnMessageList read = single(WoTOwnMessageList.class);
		assertEquals(5, read.getIndex());
		assertEquals(2, read.getMessages().size());
		assertResult(query(MessageReference.class), read.getMessages().toArray());
		for(MessageReference readReference : read)
			assertSame(read, readReference.getMessageList());
		assertEquals(1, count(Board.class));
		assertEquals(1, count(Identity.class));
	}

	/** The same as {@link #testStoreAlsoStoresReferredObjectsWhichAreNotStored()} for an array. */
	public void testStoreOfAttachmentAlsoStoresItsMessage() throws Exception {
		final Message.Attachment attachment = newAttachment("a.txt");
		final WoTOwnMessage message
			= newMessage("title", newOwnIdentity("author"), Collections.singletonList(attachment), newBoard("eng.a"));

		db.store(attachment);
		assertTrue(db.isStored(message));
		assertTrue(db.isStored(message.mAuthor));
		assertTrue(db.isStored(message.mBoards[0]));
		db.store(message);

		commitAndReopen();
		final WoTOwnMessage read = single(WoTOwnMessage.class);
		assertSame(read, single(Message.Attachment.class).getMessage());
		assertSame(single(Message.Attachment.class), read.getAttachments()[0]);
		assertEquals("a.txt", read.getAttachments()[0].getFilename());
	}

	/** A message list with a new message: The message refers to the list, which refers to a reference, which refers to the list. */
	public void testStoreOfCircularReferences() throws Exception {
		final WoTOwnIdentity author = newOwnIdentity("author");
		final Board board = newBoard("eng.a");
		final WoTOwnMessage message = newMessage("title", author, null, board);
		message.mMessageList = newMessageList(author, 0, newReference(board, new Date(1000)));
		db.store(message);

		commitAndReopen();
		final MessageList list = single(WoTOwnMessage.class).getMessageList();
		assertSame(list, single(MessageList.class));
		assertSame(list, list.getMessages().get(0).getMessageList());
		assertSame(single(Board.class), list.getMessages().get(0).getBoard());
		assertSame(single(OwnIdentity.class), list.getAuthor());
	}

	public void testChangedReferenceIsStored() throws Exception {
		final Board a = newBoard("eng.a");
		final Board b = newBoard("eng.b");
		final MessageReference reference = newReference(a, new Date(1000));
		storeAll(a, b, reference);
		set(reference, "mBoard", b);
		db.store(reference);
		assertResult(queryReferring(MessageReference.class, "mBoard", b), reference);
		assertResult(queryReferring(MessageReference.class, "mBoard", a));

		commitAndReopen();
		assertEquals("eng.b", single(MessageReference.class).getBoard().getName());

		final MessageReference read = single(MessageReference.class);
		set(read, "mBoard", null);
		db.store(read);
		assertResult(queryReferring(MessageReference.class, "mBoard", null), read);
		assertEquals(2, count(Board.class));

		commitAndReopen();
		assertNull(get(single(MessageReference.class), "mBoard"));
	}

	/**
	 * The database keeps the time, not the object: Changing the date afterwards has no effect on what is stored.
	 *
	 * Not tested with a query of an {@link Persistent.IndexedField}, the interface does not promise it. No code changes a date.
	 */
	public void testDateIsCopied() throws Exception {
		final Date date = new Date(5000);
		final MessageListFetchFailedMarker marker = newMarker(date);
		marker.setDate(date);
		db.store(marker);
		date.setTime(6000);
		assertResult(query(FetchFailedMarker.class, "mDate", new Date(5000)), marker);
		assertResult(query(FetchFailedMarker.class, "mDate", new Date(6000)));

		commitAndReopen();
		final MessageListFetchFailedMarker read = single(MessageListFetchFailedMarker.class);
		assertEquals(new Date(5000), read.getDate());
		assertEquals(new Date(5000), read.getDateOfNextRetry());
	}

	public void testEnumIsReadBackAsTheConstant() {
		db.store(newMarker(new Date(5000)));
		commitAndReopen();
		assertSame(FetchFailedMarker.Reason.DataNotFound, single(MessageListFetchFailedMarker.class).getReason());
	}


	/* Arrays and collections */

	public void testArraysAreReadBack() throws Exception {
		final WoTOwnIdentity author = newOwnIdentity("author");
		final Board a = newBoard("eng.a");
		final Board b = newBoard("eng.b");
		final Board c = newBoard("eng.c");
		storeAll(c, a, b,
			newMessage("two", author, Arrays.asList(newAttachment("z.txt"), newAttachment("a.txt")), c, a, b),
			newMessage("empty", author, new ArrayList<Message.Attachment>(), a),
			newMessage("null", author, null, a));
		commitAndReopen();

		final WoTOwnMessage two = single(query(Message.class, "mTitle", "two"));
		assertEquals(3, two.mBoards.length);
		assertEquals(Board[].class, two.mBoards.getClass());
		for(int i = 0; i < 3; ++i) {
			final Board board = two.mBoards[i];
			db.activate(board, 1);
			assertEquals("eng." + (char)('a' + i), get(board, "mName"));
			assertSame(boardByName("eng." + (char)('a' + i)), board);
		}
		assertEquals(2, two.mAttachments.length);
		db.activate(two, 2); // Activates the objects in the arrays
		assertEquals("z.txt", get(two.mAttachments[0], "mFilename"));
		assertEquals("a.txt", get(two.mAttachments[1], "mFilename"));

		assertEquals(0, this.<Message>single(query(Message.class, "mTitle", "empty")).mAttachments.length);
		assertNull(this.<Message>single(query(Message.class, "mTitle", "null")).mAttachments);
	}

	public void testChangedArrayIsStored() throws Exception {
		final Board a = newBoard("eng.a");
		final Board b = newBoard("eng.b");
		final Board c = newBoard("eng.c");
		final WoTOwnMessage message = newMessage("title", newOwnIdentity("author"), null, a, b);
		storeAll(a, b, c, message);
		commit();
		message.mBoards = new Board[] { c, a, b };
		db.store(message);

		commitAndReopen();
		final Board[] boards = single(WoTOwnMessage.class).getBoards();
		assertEquals(3, boards.length);
		assertEquals("eng.c", boards[0].getName());
		assertEquals("eng.a", boards[1].getName());
		assertEquals("eng.b", boards[2].getName());
	}

	private WoTOwnMessageList messageListByIndex(long index) {
		return this.<WoTOwnMessageList>single(query(MessageList.class, "mIndex", index));
	}

	public void testListIsReadBack() throws Exception {
		final Board board = newBoard("eng.a");
		final WoTOwnIdentity author = newOwnIdentity("author");
		final MessageReference[] references = new MessageReference[20];
		for(int i = 0; i < references.length; ++i)
			references[i] = newReference(board, new Date((i * 7) % 20));
		storeAll(newMessageList(author, 1, references), newMessageList(author, 2));
		commitAndReopen();

		final WoTOwnMessageList list = messageListByIndex(1);
		assertNotNull(list.mMessages);
		db.activate(list.mMessages, 2); // 1 = the list, 2 = its elements
		assertEquals(20, list.mMessages.size());
		for(int i = 0; i < references.length; ++i)
			assertEquals(new Date((i * 7) % 20), get(list.mMessages.get(i), "mDate"));
		assertSame(single(query(MessageReference.class, "mDate", new Date(7))), list.mMessages.get(1));

		final WoTOwnMessageList empty = messageListByIndex(2);
		assertNotNull(empty.mMessages);
		db.activate(empty.mMessages, 2);
		assertEquals(0, empty.mMessages.size());
	}

	/** {@link OwnMessageList#addMessage(OwnMessage)} activates the list again before it is stored. */
	public void testActivationOfListKeepsChangesWhichWereNotStored() throws Exception {
		final Board board = newBoard("eng.a");
		db.store(newMessageList(newOwnIdentity("author"), 0, newReference(board, new Date(0)), newReference(board, new Date(1))));
		commitAndReopen();

		final WoTOwnMessageList list = single(WoTOwnMessageList.class);
		db.activate(list.mMessages, 2);
		list.mMessages.remove(0);
		final MessageReference added = newReference(single(Board.class), new Date(2));
		list.mMessages.add(added);
		db.activate(list, 1);
		db.activate(list.mMessages, 2);
		assertEquals(2, list.mMessages.size());
		assertEquals(new Date(1), get(list.mMessages.get(0), "mDate"));
		assertSame(added, list.mMessages.get(1));
	}

	/** As {@link MessageList#storeWithoutCommit()} */
	public void testChangedListIsStored() throws Exception {
		final Board board = newBoard("eng.a");
		db.store(newMessageList(newOwnIdentity("author"), 0, newReference(board, new Date(0)), newReference(board, new Date(1))));
		commitAndReopen();

		final WoTOwnMessageList list = single(WoTOwnMessageList.class);
		db.activate(list.mMessages, 2);
		list.mMessages.remove(0);
		final MessageReference added = newReference(single(Board.class), new Date(2));
		added.setMessageList(list);
		list.mMessages.add(added);
		db.store(added);
		db.storeCollection(list.mMessages, 1);
		db.store(list);

		commitAndReopen();
		final List<MessageReference> read = single(WoTOwnMessageList.class).getMessages();
		assertEquals(2, read.size());
		assertEquals(new Date(1), read.get(0).getDate());
		assertEquals(new Date(2), read.get(1).getDate());
		assertEquals("Removing it from the list does not delete the object", 3, count(MessageReference.class));
	}

	/** As {@link MessageList#deleteWithoutCommit()} */
	public void testDeleteOfList() throws Exception {
		final Board board = newBoard("eng.a");
		db.store(newMessageList(newOwnIdentity("author"), 0, newReference(board, new Date(0)), newReference(board, new Date(1))));
		commitAndReopen();

		final WoTOwnMessageList list = single(WoTOwnMessageList.class);
		db.activate(list.mMessages, 2);
		final List<MessageReference> references = new ArrayList<MessageReference>(list.mMessages);
		list.mMessages.clear();
		db.deleteCollection(list.mMessages);
		for(MessageReference reference : references)
			db.delete(reference);
		db.delete(list);
		assertEquals(0, count(MessageList.class));
		assertEquals(0, count(MessageReference.class));

		commitAndReopen();
		assertEquals(0, count(MessageList.class));
		assertEquals(0, count(MessageReference.class));
		assertEquals(1, count(Board.class));
	}

	public void testConfiguration() {
		final Configuration config = mFreetalk.getConfig();
		config.set("string", "value");
		config.set("empty", "");
		config.set("removed", "value");
		config.set("int", 7);
		config.storeAndCommit();
		config.set("removed", null);
		config.set("int", Integer.MIN_VALUE);
		config.storeAndCommit();
		config.set("string", "not stored");

		reopenDatabase();
		final Configuration read = mFreetalk.getConfig();
		assertSame(read, single(Configuration.class));
		assertEquals("value", read.getString("string"));
		assertEquals("", read.getString("empty"));
		assertFalse(read.containsString("removed"));
		assertEquals(Integer.MIN_VALUE, read.getInt("int"));
	}


	/* Deletion */

	/**
	 * Usually Freetalk sets the references to null before.
	 *
	 * Before the commit it is undefined whether queries still find the reference: This may depend on whether the deleted
	 * object had been committed.
	 */
	public void testReferenceToDeletedObjectIsNull() throws Exception {
		final WoTIdentity a = newIdentity("a");
		final WoTIdentity b = newIdentity("b");
		final IdentityStatistics ofA = newStatistics(a);
		final IdentityStatistics ofB = newStatistics(b);
		storeAll(a, b, ofA, ofB);
		commit();

		db.delete(a);
		assertTrue(db.isStored(ofA));
		commit();
		assertSame("The object in memory is not changed", a, get(ofA, "mIdentity"));
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", null), ofA);

		commitAndReopen();
		assertNull(get(single(queryReferring(IdentityStatistics.class, "mIdentity", null)), "mIdentity"));
		final Query q = query(IdentityStatistics.class);
		q.descend("mIdentity").constrain(null).identity().not();
		assertEquals("b", ((WoTIdentity)this.<IdentityStatistics>single(q).getIdentity()).getNickname());
	}

	/** The length and the order stay the same. */
	public void testDeletedObjectsInArrayAndListAreNull() throws Exception {
		final Board a = newBoard("eng.a");
		final Board b = newBoard("eng.b");
		final WoTOwnIdentity author = newOwnIdentity("author");
		final MessageReference[] references = { newReference(a, new Date(0)), newReference(a, new Date(1)), newReference(a, new Date(2)) };
		storeAll(newMessage("title", author, null, a, b), newMessageList(author, 0, references));
		commit();
		db.delete(a);
		db.delete(references[1]);

		commitAndReopen();
		final Board[] boards = single(WoTOwnMessage.class).mBoards;
		assertEquals(2, boards.length);
		assertNull(boards[0]);
		assertSame(single(Board.class), boards[1]);

		final WoTOwnMessageList list = single(WoTOwnMessageList.class);
		db.activate(list.mMessages, 2);
		assertEquals(3, list.mMessages.size());
		assertEquals(new Date(0), get(list.mMessages.get(0), "mDate"));
		assertNull(list.mMessages.get(1));
		assertEquals(new Date(2), get(list.mMessages.get(2), "mDate"));
	}

	public void testDeleteDoesNotDeleteReferredObjects() {
		final WoTIdentity identity = newIdentity("a");
		final IdentityStatistics statistics = newStatistics(identity);
		storeAll(identity, statistics);
		db.delete(statistics);
		assertEquals(0, count(IdentityStatistics.class));
		assertResult(query(WoTIdentity.class), identity);
	}

	/** {@link MessageManager#clearExpiredFetchFailedMarkers()} does this. */
	public void testDeletedObjectCanBeStoredAgain() {
		final MessageListFetchFailedMarker marker = newMarker(new Date(5000));
		db.store(marker);
		commit();

		db.delete(marker);
		assertEquals(0, count(FetchFailedMarker.class));
		db.store(marker);
		assertTrue(db.isStored(marker));
		assertResult(query(FetchFailedMarker.class), marker);
		marker.setDateOfNextRetry(new Date(6000));
		db.store(marker);
		assertResult(query(FetchFailedMarker.class), marker);
		commit();

		db.delete(marker);
		commit();
		db.store(marker);
		assertResult(query(FetchFailedMarker.class), marker);

		commitAndReopen();
		assertEquals(new Date(6000), single(FetchFailedMarker.class).getDateOfNextRetry());
		assertNotNull(single(MessageListFetchFailedMarker.class).getMessageListID());
	}


	/* Transactions */

	public void testQueriesReturnUncommittedChanges() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b");
		final Board stored = newBoard("eng.c");
		db.store(stored);
		set(boards[0], "mName", "eng.d");
		db.store(boards[0]);
		db.delete(boards[1]);

		assertResult(query(Board.class), boards[0], stored);
		assertResult(query(Board.class, "mName", "eng.d"), boards[0]);
		assertResult(query(Board.class, "mName", "eng.a"));
		assertResult(query(Board.class, "mName", "eng.b"));
		assertSortedResult(sortedByName(), stored, boards[0]);
	}

	private Query sortedByName() {
		final Query q = query(Board.class);
		q.descend("mName").orderAscending();
		return q;
	}

	/** The object can be stored again, as a new one. */
	public void testRollbackOfNewObject() throws Exception {
		final IdentityStatistics statistics = newStatistics(newIdentity("a"));
		db.store(statistics);
		rollback();
		assertFalse(db.isStored(statistics));
		assertFalse(db.isStored(statistics.getIdentity()));
		assertEquals(0, db.getID(statistics));
		assertEquals(0, count(IdentityStatistics.class));
		assertEquals(0, count(WoTIdentity.class));
		assertEquals("a", ((WoTIdentity)statistics.getIdentity()).getNickname());

		db.store(statistics);
		commitAndReopen();
		assertEquals("a", ((WoTIdentity)single(IdentityStatistics.class).getIdentity()).getNickname());
	}

	/** The object in memory is still the same. It is undefined which values it has, so its fields are set again before it is stored again. */
	public void testRollbackOfUpdate() throws Exception {
		final Board board = storeBoards("eng.a")[0];
		final long id = db.getID(board);
		set(board, "mName", "eng.b");
		db.store(board);
		rollback();

		assertTrue(db.isStored(board));
		assertEquals(id, db.getID(board));
		assertResult(query(Board.class, "mName", "eng.a"), board);
		assertResult(query(Board.class, "mName", "eng.b"));
		assertTrue(Arrays.asList("eng.a", "eng.b").contains(board.getName()));

		set(board, "mName", "eng.b");
		db.store(board);
		assertResult(query(Board.class, "mName", "eng.b"), board);
		commitAndReopen();
		assertEquals("eng.b", single(Board.class).getName());
	}

	/** Without calling {@link Database#purge()}: The code which tries a transaction again gets the objects with the values before it. */
	public void testRollbackOfUpdateOfObjectWhichIsNotReferenced() throws Exception {
		storeBoards("eng.a");
		renameWithoutCommit("eng.a", "eng.b");
		rollback();
		assertEquals("eng.a", single(Board.class).getName());
	}

	/** Other threads may have changed an object, but not stored it yet, when a transaction is rolled back. */
	public void testRollbackKeepsChangesWhichWereNotStored() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b");
		set(boards[0], "mName", "eng.c");
		db.delete(boards[1]);
		rollback();
		assertEquals("eng.c", boards[0].getName());
		assertSame(boards[0], boardByName("eng.a"));
	}

	public void testRollbackOfDelete() throws Exception {
		final IdentityStatistics statistics = newStatistics(newIdentity("a"));
		db.store(statistics);
		commit();
		final Identity identity = statistics.getIdentity();
		final long id = db.getID(identity);

		db.delete(identity);
		rollback();
		assertTrue(db.isStored(identity));
		assertEquals(id, db.getID(identity));
		assertSame(identity, single(WoTIdentity.class));
		assertResult(queryReferring(IdentityStatistics.class, "mIdentity", identity), statistics);
	}

	/** An object which was read while the deletion was not committed must not lose its reference to the deleted object. */
	public void testRollbackOfDeleteKeepsReferences() throws Exception {
		db.store(newStatistics(newIdentity("a")));
		commitAndReopen();

		final WoTIdentity identity = single(WoTIdentity.class);
		db.delete(identity);
		final IdentityStatistics statistics = single(IdentityStatistics.class);
		db.activate(statistics, 1);
		rollback();
		assertSame(identity, get(statistics, "mIdentity"));

		db.store(statistics);
		commitAndReopen();
		assertNotNull(get(single(IdentityStatistics.class), "mIdentity"));
	}

	/**
	 * {@link MessageManager#clearExpiredFetchFailedMarkers()} deletes and stores each marker, and tries again with the same objects after a
	 * rollback: This must update the old object, not store a second one.
	 */
	public void testRollbackOfDeletedAndStoredAgain() {
		final MessageListFetchFailedMarker marker = newMarker(new Date(5000));
		db.store(marker);
		commit();
		final long id = db.getID(marker);

		db.delete(marker);
		assertEquals(0, count(FetchFailedMarker.class));
		marker.setDateOfNextRetry(new Date(6000));
		db.store(marker);
		rollback();
		assertTrue(db.isStored(marker));
		assertEquals(id, db.getID(marker));
		assertResult(query(FetchFailedMarker.class, "mDateOfNextRetry", new Date(5000)), marker);

		marker.setDateOfNextRetry(new Date(6000));
		db.store(marker);
		assertResult(query(FetchFailedMarker.class), marker);
		commitAndReopen();
		assertEquals(new Date(6000), single(FetchFailedMarker.class).getDateOfNextRetry());
	}

	public void testRollbackOfList() throws Exception {
		db.store(newMessageList(newOwnIdentity("author"), 0, newReference(newBoard("eng.a"), new Date(1000))));
		commit();
		clearMessageListWithoutCommit();
		rollback();
		assertEquals(1, single(WoTOwnMessageList.class).getMessages().size());
	}

	/** A function of its own so no local variable of the test refers to the list. */
	private void clearMessageListWithoutCommit() {
		final WoTOwnMessageList list = single(WoTOwnMessageList.class);
		db.delete(list.getMessages().get(0));
		list.mMessages.clear();
		db.storeCollection(list.mMessages, 1);
		db.store(list);
	}

	public void testRollbackOnlyUndoesTheChangesSinceTheLastCommit() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b");
		set(boards[0], "mName", "eng.c");
		db.store(boards[0]);
		db.delete(boards[1]);
		commit();
		rollback();
		assertResult(query(Board.class), boards[0]);

		db.store(newBoard("eng.d"));
		rollback();
		assertResult(query(Board.class), boards[0]);
		reopenDatabase();
		assertEquals("eng.c", single(Board.class).getName());
	}

	public void testCloseDoesNotCommit() throws Exception {
		final Board[] boards = storeBoards("eng.a", "eng.b");
		db.store(newBoard("eng.c"));
		db.delete(boards[0]);
		set(boards[1], "mName", "eng.d");
		db.store(boards[1]);
		reopenDatabase();
		assertEquals(2, count(Board.class));
		assertEquals("eng.a", boardByName("eng.a").getName());
		assertEquals("eng.b", boardByName("eng.b").getName());
	}

	public void testClosedDatabase() throws Exception {
		assertFalse(db.isClosed());
		db.close();
		assertTrue(db.isClosed());
		db.close(); // Does nothing
		assertTrue(db.isClosed());

		try {
			query(Board.class).execute();
			fail();
		} catch(RuntimeException e) {
			// Expected
		}
	}


	/* DatabaseListener */

	public void testListener() throws Exception {
		final List<Object> stored = new ArrayList<Object>();
		final int[] commits = { 0 };
		db.addListener(new DatabaseListener() {
			@Override public void beforeStore(Object object) {
				stored.add(object);
			}

			@Override public void afterCommit() {
				++commits[0];
			}
		});

		final Board board = newBoard("eng.a");
		db.store(board);
		assertEquals(Arrays.asList(board), stored);
		assertEquals(0, commits[0]);
		db.store(board);
		assertEquals(Arrays.asList(board, board), stored);
		commit();
		assertEquals(1, commits[0]);
		db.delete(board);
		rollback();
		assertEquals(2, stored.size());
		assertEquals(1, commits[0]);
	}

	public void testListenerWhichThrows() throws Exception {
		final Board[] boards = storeBoards("eng.a");
		final Board notStored = newBoard("eng.b");
		final IllegalStateException exception = new IllegalStateException();
		db.addListener(new DatabaseListener() {
			@Override public void beforeStore(Object object) {
				throw exception;
			}
		});

		set(boards[0], "mName", "eng.c");
		for(Board board : new Board[] { boards[0], notStored }) {
			try {
				db.store(board);
				fail();
			} catch(IllegalStateException e) {
				assertSame(exception, e);
			}
		}
		assertFalse(db.isStored(notStored));
		assertResult(query(Board.class, "mName", "eng.a"), boards[0]);
		assertEquals(1, count(Board.class));
	}


	/* Threads */

	private static <T> T callInOtherThread(Callable<T> function) throws Exception {
		final FutureTask<T> task = new FutureTask<T>(function);
		new Thread(task).start();
		return task.get();
	}

	/** There is only one transaction, and one object in memory for each stored object, for all threads. */
	public void testThreadsShareTheTransaction() throws Exception {
		final Board board = storeBoards("eng.a")[0];
		set(board, "mName", "eng.b");
		db.store(board);

		callInOtherThread(() -> {
			assertResult(query(Board.class, "mName", "eng.b"), board);
			assertTrue(db.isStored(board));
			db.store(newBoard("eng.c"));
			return null;
		});
		assertEquals(2, count(Board.class));

		callInOtherThread(() -> {
			rollback();
			return null;
		});
		assertResult(query(Board.class, "mName", "eng.a"), board);
		assertEquals(1, count(Board.class));
	}

	/** Most code only holds the lock of the objects which it reads, not the one of the database. */
	public void testReadingWhileAnotherThreadStores() throws Exception {
		final int transactions = 30;
		storeBoards("eng.a");
		final boolean[] finished = { false };
		final List<FutureTask<Void>> readers = new ArrayList<FutureTask<Void>>();
		for(int i = 0; i < 2; ++i) {
			final FutureTask<Void> reader = new FutureTask<Void>(() -> {
				boolean last;
				do {
					synchronized(finished) {
						last = finished[0];
					}
					int read = 0;
					for(IdentityStatistics statistics : query(IdentityStatistics.class).<IdentityStatistics>execute()) {
						db.activate(statistics, 1);
						final Object identity = get(statistics, "mIdentity");
						db.activate(identity, 1);
						assertNotNull(get(identity, "mNickname"));
						++read;
					}
					assertTrue(count(IdentityStatistics.class) >= read);
					assertEquals("eng.a", get(boardByName("eng.a"), "mName"));
				} while(!last);
				return null;
			});
			readers.add(reader);
			new Thread(reader).start();
		}

		try {
			for(int i = 0; i < transactions; ++i) {
				synchronized(Persistent.transactionLock(db)) {
					storeAll(newStatistics(newIdentity("a" + i)), newStatistics(newIdentity("b" + i)));
					db.commit();
				}
			}
		} finally {
			synchronized(finished) {
				finished[0] = true;
			}
		}
		for(FutureTask<Void> reader : readers)
			reader.get();
		assertEquals(2 * transactions, count(IdentityStatistics.class));
		assertEquals(2 * transactions, count(Identity.class));
	}

}
