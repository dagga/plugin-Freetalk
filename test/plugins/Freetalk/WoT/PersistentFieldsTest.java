/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.IdentityStatistics;
import plugins.Freetalk.Message;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.tasks.NewBoardTask;
import plugins.Freetalk.util.CurrentTimeUTC;
import plugins.Freetalk.util.MimeType;

import freenet.keys.FreenetURI;

/**
 * Tests that the fields which db4o stores are not final, and that their values are read back from
 * the database: db4o sets the fields by reflection when it reads an object. Java 26 warns when
 * reflection changes a final field, and a later Java will deny it, see JEP 500 "Prepare to Make
 * Final Mean Final" and {@link Persistent}. db4o ignores the exception which Java throws then, so
 * the fields would stay null.
 *
 * The values of all fields of all stored objects are compared before and after reopening the
 * database. On Java >= 26 the build runs the tests with --illegal-final-field-mutation=deny, so
 * there this also fails if db4o would change a final field.
 */
public final class PersistentFieldsTest extends DatabaseBasedTest {

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity mRater;
	private WoTOwnIdentity mAuthor;

	private Set<Board> mBoards;

	private int mMessageListIndex = 0;

	private long mLastMessageDate;

	@Override protected void setUp() throws Exception {
		super.setUp();

		mMessageManager = mFreetalk.getMessageManager();

		mRater = storeOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"rater");
		mAuthor = storeOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"author");

		mMessageManager.getOrCreateBoard("eng.test"); // Also stores a NewBoardTask.
		mMessageManager.subscribeToBoard(mRater, "eng.test");
		mBoards = new HashSet<Board>();
		mBoards.add(mMessageManager.getBoardByName("eng.test"));

		// Start in the past because class Message replaces dates which are in the future.
		mLastMessageDate = CurrentTimeUTC.getInMillis() - 24 * 60 * 60 * 1000;
	}

	private WoTOwnIdentity storeOwnIdentity(String requestURI, String insertURI, String nickname)
			throws Exception {
		final FreenetURI request = new FreenetURI(requestURI);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(request),
			request, new FreenetURI(insertURI), nickname);
		identity.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			identity.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
		return identity;
	}

	/** Stores a message list with two messages, of which the second one is not fetched. */
	private WoTMessage storeMessage(WoTMessage parent, List<Message.Attachment> attachments)
			throws Exception {
		final FreenetURI freenetURI = new FreenetURI("CHK@");
		final FreenetURI listURI
			= WoTMessageList.assembleURI(mAuthor.getRequestURI(), mMessageListIndex++);
		final Board board = mBoards.iterator().next();

		final WoTMessageURI uri = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		uri.initializeTransient(mFreetalk);
		final MessageID id = MessageID.construct(uri.getMessageID());
		final Date date = new Date(mLastMessageDate += 1000);

		final WoTMessageURI notFetchedURI = new WoTMessageURI(listURI + "#" + UUID.randomUUID());
		notFetchedURI.initializeTransient(mFreetalk);
		final FreenetURI notFetchedFreenetURI = new FreenetURI(
			"CHK@H4nfdTqgQUQ0CkdPzvrs2F~IIkjOCnfEn~S042jUxuw,wkCrKtmvmYQzuo3f4v2JlB87wJkK0dspmGJ~ivztYP8,AAIA--8");

		final List<MessageList.MessageReference> references
			= new ArrayList<MessageList.MessageReference>(2);
		references.add(new MessageList.MessageReference(id, freenetURI, board, date));
		references.add(new MessageList.MessageReference(
			MessageID.construct(notFetchedURI.getMessageID()), notFetchedFreenetURI, board,
			new Date(mLastMessageDate += 1000)));
		final WoTMessageList list = new WoTMessageList(mFreetalk, mAuthor, listURI, references);
		mMessageManager.onMessageListReceived(list); // Also stores the IdentityStatistics.

		final WoTMessageList storedList = (WoTMessageList)mMessageManager.getMessageList(list.getID());
		mMessageManager.onMessageFetchFailed(storedList.getReference(notFetchedFreenetURI),
			FetchFailedMarker.Reason.DataNotFound);

		final WoTMessageURI threadURI;
		final WoTMessageURI parentURI;
		if(parent != null) {
			threadURI = new WoTMessageURI(parent.getURI().toString());
			threadURI.initializeTransient(mFreetalk);
			parentURI = new WoTMessageURI(parent.getURI().toString());
			parentURI.initializeTransient(mFreetalk);
		} else
			threadURI = parentURI = null;

		final WoTMessage message = WoTMessage.construct(mFreetalk, storedList, freenetURI, id,
			threadURI, parentURI, mBoards, board, mAuthor, "title " + id, date, "text " + id,
			attachments);
		message.initializeTransient(mFreetalk);
		mMessageManager.onMessageReceived(message);
		return (WoTMessage)mMessageManager.get(message.getID());
	}

	/** Stores at least one object of each class which had final fields which db4o stores. */
	private void storeObjects() throws Exception {
		final List<Message.Attachment> attachments = new ArrayList<Message.Attachment>(1);
		attachments.add(new Message.Attachment(new FreenetURI(
			"CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/file.txt"),
			new MimeType("text/plain"), 1234));
		final WoTMessage thread = storeMessage(null, attachments);
		storeMessage(thread, null);

		mMessageManager.rateMessage(mRater, thread, (byte)10);

		mMessageManager.onMessageListFetchFailed(mAuthor,
			WoTMessageList.assembleURI(mAuthor.getRequestURI(), mMessageListIndex++),
			FetchFailedMarker.Reason.ParsingFailed);

		final WoTNewMessageListFetcher.StartFetchCommand command
			= new WoTNewMessageListFetcher.StartFetchCommand(mAuthor);
		command.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			command.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
	}

	/** @return The classes of which the stored objects have final fields: Their values must be
	 *     read back from the database. Not all of them are stored by {@link #storeObjects()}. */
	private static Set<Class<?>> classesWhichHadFinalFields() {
		return new HashSet<Class<?>>(Arrays.<Class<?>>asList(
			Board.class,
			Board.DownloadedMessageLink.class,
			Configuration.class,
			IdentityStatistics.class,
			Message.Attachment.class,
			MessageList.MessageFetchFailedMarker.class,
			MessageList.MessageListFetchFailedMarker.class,
			MessageList.MessageReference.class,
			NewBoardTask.class,
			SubscribedBoard.class,
			SubscribedBoard.BoardThreadLink.class,
			SubscribedBoard.BoardReplyLink.class,
			WoTMessage.class,
			WoTMessageList.class,
			WoTMessageRating.class,
			WoTMessageURI.class,
			WoTNewMessageListFetcher.StartFetchCommand.class,
			WoTOwnIdentity.class));
	}

	public void testStoredValuesAreReadBack() throws Exception {
		storeObjects();
		final Map<String, Map<String, String>> stored = storedObjects();

		final Set<Class<?>> storedClasses = new HashSet<Class<?>>();
		for(String object : stored.keySet())
			storedClasses.add(Class.forName(object.substring(0, object.indexOf('#'))));
		final Set<Class<?>> missing = classesWhichHadFinalFields();
		missing.removeAll(storedClasses);
		assertEquals("Classes not stored by the test", Collections.emptySet(), missing);

		reopenDatabase();
		mMessageManager = mFreetalk.getMessageManager();
		assertEquals(stored, storedObjects());
	}

	/**
	 * @return The values of the stored fields of all objects in the database, by class and ID of
	 *     the object, and by class and name of the field.
	 */
	private Map<String, Map<String, String>> storedObjects() throws Exception {
		final Map<String, Map<String, String>> result = new TreeMap<String, Map<String, String>>();
		final Query query = db.query();
		query.constrain(Persistent.class);
		final ObjectSet<Persistent> objects = query.execute();
		for(Persistent object : objects) {
			// Deep enough for the ArrayList and HashMap fields and their contents.
			db.activate(object, 3);
			final Map<String, String> fields = new TreeMap<String, String>();
			for(Class<?> c = object.getClass(); c != Object.class; c = c.getSuperclass()) {
				for(Field field : storedFields(c)) {
					field.setAccessible(true);
					fields.put(c.getSimpleName() + "." + field.getName(), value(field.get(object)));
				}
			}
			result.put(object.getClass().getName() + "#" + db.getID(object), fields);
		}
		return result;
	}

	/** @return The value as a String which is equal after reopening the database. Objects which
	 *     db4o stores with an ID, except collections, are represented by their ID. */
	private String value(Object value) {
		if(value == null)
			return "null";
		if(value.getClass().isArray()) {
			final List<String> elements = new ArrayList<String>();
			for(int i = 0; i < Array.getLength(value); ++i)
				elements.add(value(Array.get(value, i)));
			return elements.toString();
		}
		if(value instanceof Collection) {
			final List<String> elements = new ArrayList<String>();
			for(Object element : (Collection<?>)value)
				elements.add(value(element));
			return elements.toString();
		}
		if(value instanceof Map) {
			final Map<String, String> entries = new TreeMap<String, String>();
			for(Map.Entry<?, ?> entry : ((Map<?, ?>)value).entrySet())
				entries.put(value(entry.getKey()), value(entry.getValue()));
			return entries.toString();
		}
		final long id = db.getID(value);
		if(id != 0)
			return "#" + id;
		if(value instanceof Date)
			return "Date " + ((Date)value).getTime();
		return value.getClass().getSimpleName() + " " + value;
	}

	/** @return The fields of the class which db4o stores: Those which are neither static nor
	 *     transient. */
	private static List<Field> storedFields(Class<?> c) {
		final List<Field> result = new ArrayList<Field>();
		for(Field field : c.getDeclaredFields()) {
			final int modifiers = field.getModifiers();
			if(!Modifier.isStatic(modifiers) && !Modifier.isTransient(modifiers))
				result.add(field);
		}
		return result;
	}

	/**
	 * Checks all subclasses of {@link Persistent} in Freetalk.jar, and the classes of Freetalk of
	 * the objects which they store, also the ones which {@link #storeObjects()} does not store.
	 */
	public void testStoredFieldsAreNotFinal() throws Exception {
		final Deque<Class<?>> toCheck = new ArrayDeque<Class<?>>();
		final ZipFile jar = new ZipFile(System.getProperty("FT_test_jar"));
		try {
			for(ZipEntry entry : Collections.list(jar.entries())) {
				final String name = entry.getName();
				if(!name.startsWith("plugins/Freetalk/") || name.startsWith("plugins/Freetalk/db4o/")
						|| !name.endsWith(".class"))
					continue;
				final Class<?> c = Class.forName(
					name.substring(0, name.length() - ".class".length()).replace('/', '.'),
					false, getClass().getClassLoader());
				if(Persistent.class.isAssignableFrom(c))
					toCheck.add(c);
			}
		} finally {
			jar.close();
		}
		assertTrue(toCheck.containsAll(classesWhichHadFinalFields()));

		final Set<Class<?>> checked = new LinkedHashSet<Class<?>>();
		final List<String> finalFields = new ArrayList<String>();
		while(!toCheck.isEmpty()) {
			final Class<?> c = toCheck.poll();
			if(c == null || !c.getName().startsWith("plugins.Freetalk.") || !checked.add(c))
				continue;
			if(c.getSuperclass() != null)
				toCheck.add(c.getSuperclass());
			for(Field field : storedFields(c)) {
				if(Modifier.isFinal(field.getModifiers()))
					finalFields.add(c.getName() + "." + field.getName());
				Class<?> type = field.getType();
				while(type.isArray())
					type = type.getComponentType();
				toCheck.add(type);
			}
		}
		assertTrue(checked.contains(Persistent.class));
		assertEquals("Stored fields which are final", Collections.emptyList(), finalFields);
	}
}
