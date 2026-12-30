/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.SubscribedBoard.BoardReplyLink;
import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.exceptions.MessageNotFetchedException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.util.CurrentTimeUTC;

/**
 * Searches in the messages which an own identity can see: the ones to which a {@link BoardMessageLink} of one of its subscribed boards refers.
 * A link does not refer to a message if the message was not downloaded yet, or if the author is distrusted.
 *
 * All criteria are optional, a message is found if it matches all which were set. A message which is in several boards is found once.
 *
 * <b>How it works:</b> The database only selects the links by the board, the author and the date. The rest is done here for one message after
 * the other. The search in the texts is not done by the database, because that would block all other threads until all texts were read, and
 * because of what {@link SearchText#normalize(String)} does.
 *
 * <b>Memory:</b> Only the IDs and what is needed for sorting are kept for all messages which were found. Only the messages of the page are.
 *
 * <b>Locks:</b> Must be called without holding any lock. Only takes {@link Persistent#transactionLock(Database)}, again and again for a short
 * time, so no message is deleted while it is read.
 *
 * <b>Changes during a search:</b> The links are selected at once, so messages which arrive later are not found. The ones which are hidden or
 * deleted before their turn are not found either. The ones for which this happens after their turn are missing on the page, but still counted.
 */
public final class MessageSearch {

	/** The number of messages on a page of the result. */
	public static final int PAGE_SIZE = 50;

	/** How long the lock is held at once, in ms. */
	private static final long BATCH_TIME = 20;

	/** The pause after {@link #BATCH_TIME}, in ms, so the threads which wait for the lock get it. */
	private static final long BATCH_PAUSE = 1;

	public enum Sort {
		Date,
		/** By the first one in alphabetical order if the message is in several boards. */
		Board,
		Subject,
		Author
	}

	private final Freetalk mFreetalk;
	private final Database mDB;
	private final OwnIdentity mViewer;

	private SearchText mText = new SearchText("");
	/** This one and the next one: See {@link SearchText#normalize(String)}. Empty for all. */
	private String mSubject = "";
	private String mAuthorName = "";
	/** Null for all, like the following ones. */
	private String mAuthorID = null;
	private SubscribedBoard mBoard = null;
	private Date mFrom = null;
	/** Excluded */
	private Date mTo = null;
	private Date mArrivedUntil = null;
	private Sort mSort = Sort.Date;
	private boolean mDescending = true;

	/** @param viewer Only the messages which are in its subscribed boards are found. */
	public MessageSearch(Freetalk freetalk, OwnIdentity viewer) {
		mFreetalk = freetalk;
		mDB = freetalk.getDatabase();
		mViewer = viewer;
	}

	/** Nothing is found if it has no words, see {@link SearchText.Problem#NoWords}. */
	public MessageSearch setText(SearchText text) {
		mText = text;
		return this;
	}

	/** @param subject The title of the message contains it. Is not a {@link SearchText}, so it has no operators. */
	public MessageSearch setSubject(String subject) {
		mSubject = SearchText.normalize(subject.trim());
		return this;
	}

	/** @param name The nickname of the author contains it. If it contains "@": nickname@ID contains it. */
	public MessageSearch setAuthorName(String name) {
		mAuthorName = SearchText.normalize(name.trim());
		return this;
	}

	/** @param id See {@link Identity#getID()}. Null for all authors. */
	public MessageSearch setAuthorID(String id) {
		mAuthorID = id;
		return this;
	}

	/** @param board A board of the viewer, null for all of them. */
	public MessageSearch setBoard(SubscribedBoard board) {
		mBoard = board;
		return this;
	}

	/**
	 * @param first The first day on which the message was written, null for no limit.
	 * @param last The last day, included, null for no limit.
	 * @param zone The time zone in which the dates are shown to the user.
	 */
	public MessageSearch setDays(LocalDate first, LocalDate last, ZoneId zone) {
		// The next midnight is not always 24 hours later
		mFrom = first != null ? Date.from(first.atStartOfDay(zone).toInstant()) : null;
		mTo = last != null ? Date.from(last.plusDays(1).atStartOfDay(zone).toInstant()) : null;
		return this;
	}

	/** The default is by date, descending. Messages which are equal are sorted by date, the newest first. */
	public MessageSearch setSort(Sort sort, boolean descending) {
		mSort = sort;
		mDescending = descending;
		return this;
	}

	/**
	 * Ignores the messages which arrived later, so the other pages of a result do not change because of them.
	 *
	 * @param date {@link Result#getArrivedUntil()} of the first page. Null for all messages.
	 */
	public MessageSearch setArrivedUntil(Date date) {
		mArrivedUntil = date;
		return this;
	}


	/** A page of the messages which were found. */
	public static final class Result {
		private final int mCount;
		private final int mPage;
		private final Date mArrivedUntil;
		private final List<FoundMessage> mMessages;

		private Result(int count, int page, Date arrivedUntil, List<FoundMessage> messages) {
			mCount = count;
			mPage = page;
			mArrivedUntil = arrivedUntil;
			mMessages = Collections.unmodifiableList(messages);
		}

		/** @return The number of messages on all pages. */
		public int getCount() {
			return mCount;
		}

		/** @return The number of this page: the last one if there are fewer pages than the given number. The first one is 1. */
		public int getPage() {
			return mPage;
		}

		/** @return What must be given to {@link MessageSearch#setArrivedUntil(Date)} for the other pages. */
		public Date getArrivedUntil() {
			return mArrivedUntil;
		}

		/** @return The messages of this page. */
		public List<FoundMessage> getMessages() {
			return mMessages;
		}
	}

	public static final class FoundMessage {
		private final Message mMessage;
		private final List<BoardMessageLink> mLinks;
		private final Message mParent;

		private FoundMessage(Message message, Collection<BoardMessageLink> links, Message parent) {
			mMessage = message;
			mParent = parent;
			mLinks = Collections.unmodifiableList(new ArrayList<BoardMessageLink>(links));
		}

		public Message getMessage() {
			return mMessage;
		}

		/**
		 * @return One link for each subscribed board which has the message, sorted by the name of the board, also for the boards which are not
		 *     the one of {@link MessageSearch#setBoard(SubscribedBoard)}. {@link BoardMessageLink#getThreadID()} is the thread in which the
		 *     message is. Never empty.
		 */
		public List<BoardMessageLink> getLinks() {
			return mLinks;
		}

		/**
		 * @return The message to which this one is a reply. Null if it is no reply, see {@link Message#getParentID()}, or if the viewer cannot see
		 *     the other message: it was not downloaded, its author is distrusted, or it is not in a subscribed board.
		 */
		public Message getParent() {
			return mParent;
		}
	}


	private static final class Author {
		final String mID;
		final String mNickname;
		/** Whether it matches {@link MessageSearch#mAuthorName}. */
		final boolean mMatches;

		Author(String id, String nickname, boolean matches) {
			mID = id;
			mNickname = nickname;
			mMatches = matches;
		}
	}

	/** What is kept of each message which was found. */
	private static final class Entry {
		final String mMessageID;
		final long mDate;
		/** Null if it is not needed, like the author. */
		final String mSubject;
		final Author mAuthor;
		String mBoard;

		Entry(String messageID, long date, String subject, Author author, String board) {
			mMessageID = messageID;
			mDate = date;
			mSubject = subject;
			mAuthor = author;
			mBoard = board;
		}
	}

	/** The state of a search, so an object of the outer class can be used again. */
	private final class Run {
		/** Key = ID of the {@link Message} in the database. The value is null if it does not match. */
		final Map<Long, Entry> mMessages = new HashMap<Long, Entry>();

		/** Key = ID of the identity. Is empty if the names are not needed. */
		final Map<String, Author> mAuthors = new HashMap<String, Author>();

		/** The IDs in the database of the messages which must be ignored, see {@link #getArrivedAfter(Date)}. */
		Set<Long> mIgnoredMessages = Collections.emptySet();

		/** The latest creation date of a link. Can be in the future, if the clock of the computer was wrong. */
		long mNewestLink = Long.MIN_VALUE;

		/** The database gives these objects to all links as long as they are in memory: Else it would read them again for each link. */
		final List<SubscribedBoard> mBoards = new ArrayList<SubscribedBoard>();

		void check(BoardMessageLink link) {
			mNewestLink = Math.max(mNewestLink, link.getCreationDate().getTime());
			final Message message = getVisibleMessage(link, mIgnoredMessages);
			if(message == null)
				return;

			final String board = link.getBoard().getName();
			final long id = mDB.getID(message);
			if(mMessages.containsKey(id)) {
				// Is in several boards, or twice in the same one: as a reply and as a thread which somebody forked off it
				final Entry entry = mMessages.get(id);
				if(entry != null && board.compareTo(entry.mBoard) < 0)
					entry.mBoard = board;
				return;
			}
			mMessages.put(id, matches(link, message)
				? new Entry(link.getMessageID(), link.getMessageDate().getTime(), mSort == Sort.Subject ? link.getMessageTitle() : null,
					mSort == Sort.Author ? getAuthor(link, message) : null, board)
				: null);
		}

		/** The text is the last one, because it is the only one for which the message must be read. */
		boolean matches(BoardMessageLink link, Message message) {
			return (mSubject.isEmpty() || SearchText.normalize(link.getMessageTitle()).contains(mSubject))
				&& (mAuthorName.isEmpty() || getAuthor(link, message).mMatches)
				&& (mText.isEmpty() || mText.matches(message.getText()));
		}

		Author getAuthor(BoardMessageLink link, Message message) {
			Author result = mAuthors.get(link.getAuthorID());
			if(result == null) {
				final Identity identity = message.getAuthor();
				final String name = mAuthorName.contains("@") ? identity.getNickname() + '@' + identity.getID() : identity.getNickname();
				result = new Author(identity.getID(), identity.getNickname(), SearchText.normalize(name).contains(mAuthorName));
				mAuthors.put(result.mID, result);
			}
			return result;
		}
	}


	/**
	 * Reads all messages which match the other criteria if there is a {@link #setText(SearchText)}: Each page takes the same time.
	 *
	 * @param page The number of the page, the first one is 1.
	 */
	public Result search(int page) {
		final long start = CurrentTimeUTC.getInMillis();
		if(page < 1)
			throw new IllegalArgumentException("page == " + page);
		if(mText.getProblems().contains(SearchText.Problem.NoWords))
			return new Result(0, 1, mArrivedUntil != null ? mArrivedUntil : new Date(start), new ArrayList<FoundMessage>());

		final Run run = new Run();
		if(mArrivedUntil != null)
			run.mIgnoredMessages = getArrivedAfter(mArrivedUntil);
		final ObjectSet<BoardMessageLink> links;
		synchronized(Persistent.transactionLock(mDB)) { // Without the changes of a transaction which is not finished
			run.mBoards.addAll(mFreetalk.getMessageManager().subscribedBoardIteratorSortedByName(mViewer).toList());
			links = getLinks();
		}
		forEach(links, link -> run.check(link));

		final List<Entry> entries = new ArrayList<Entry>();
		for(Entry entry : run.mMessages.values()) {
			if(entry != null)
				entries.add(entry);
		}
		entries.sort(getComparator());

		final int lastPage = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		final int existingPage = Math.min(page, lastPage);
		final int first = (existingPage - 1) * PAGE_SIZE;
		final List<FoundMessage> messages = new ArrayList<FoundMessage>(PAGE_SIZE);
		for(Entry entry : entries.subList(first, Math.min(first + PAGE_SIZE, entries.size()))) {
			final FoundMessage message = getFoundMessage(entry.mMessageID, run.mIgnoredMessages);
			if(message != null)
				messages.add(message);
		}
		return new Result(entries.size(), existingPage, mArrivedUntil != null ? mArrivedUntil : new Date(Math.max(start, run.mNewestLink)), messages);
	}

	/** Never says that two messages are equal: Else one could be on two pages, and another one on none. */
	private Comparator<Entry> getComparator() {
		final Comparator<Entry> newestFirst = Comparator.<Entry>comparingLong(entry -> entry.mDate).reversed().thenComparing(entry -> entry.mMessageID);
		final Comparator<Entry> comparator;
		switch(mSort) {
			case Board:
				comparator = Comparator.comparing(entry -> entry.mBoard);
				break;
			case Subject:
				comparator = Comparator.comparing(entry -> entry.mSubject, String.CASE_INSENSITIVE_ORDER);
				break;
			case Author:
				// Several identities can have the same name
				comparator = Comparator.<Entry, String>comparing(entry -> entry.mAuthor.mNickname, String.CASE_INSENSITIVE_ORDER)
					.thenComparing(entry -> entry.mAuthor.mID);
				break;
			default:
				return mDescending ? newestFirst : newestFirst.reversed();
		}
		return (mDescending ? comparator.reversed() : comparator).thenComparing(newestFirst);
	}

	/** Also returns links without a message: To exclude them the database would have to look up each message, which takes ten times as long. */
	private ObjectSet<BoardMessageLink> getLinks() {
		final Query query = mDB.query();
		query.constrain(BoardMessageLink.class);
		constrainToViewer(query);
		if(mBoard != null)
			query.descend("mBoard").constrain(mBoard).identity();
		if(mAuthorID != null)
			query.descend("mAuthorID").constrain(mAuthorID);
		if(mFrom != null)
			query.descend("mDate").constrain(mFrom).smaller().not();
		if(mTo != null)
			query.descend("mDate").constrain(mTo).smaller();
		return new Persistent.InitializingObjectSet<BoardMessageLink>(mFreetalk, query);
	}

	private void constrainToViewer(Query linkQuery) {
		linkQuery.descend("mBoard").descend("mSubscriber").constrain(mViewer).identity();
		if(mArrivedUntil != null)
			linkQuery.descend("mCreationDate").constrain(mArrivedUntil).greater().not();
	}

	/**
	 * A link can be older than its message, if a reply to the message arrived first. So the date of the link is not enough to ignore the
	 * messages which arrived later.
	 *
	 * @return The IDs of the messages in the database.
	 */
	private Set<Long> getArrivedAfter(Date date) {
		final Query query = mDB.query();
		query.constrain(Message.class);
		query.descend("mCreationDate").constrain(date).greater(); // There is an index, and usually they are few
		final Set<Long> result = new HashSet<Long>();
		forEach(query.<Message>execute(), message -> result.add(mDB.getID(message)));
		return result;
	}

	/** @return Null if the link has no message, or one which must be ignored. */
	private Message getVisibleMessage(BoardMessageLink link, Set<Long> ignoredMessages) {
		try {
			final Message message = link.getMessage();
			// If a message was deleted, links which are in memory still refer to it
			return mDB.isStored(message) && !ignoredMessages.contains(mDB.getID(message)) ? message : null;
		} catch(MessageNotFetchedException e) {
			return null;
		}
	}

	/** @return Null if the message was hidden or deleted since it was found. */
	private FoundMessage getFoundMessage(String messageID, Set<Long> ignoredMessages) {
		final Query query = mDB.query();
		query.constrain(BoardMessageLink.class);
		query.descend("mMessageID").constrain(messageID);
		constrainToViewer(query);

		synchronized(Persistent.transactionLock(mDB)) {
			Message message = null;
			final Map<String, BoardMessageLink> linksByBoard = new TreeMap<String, BoardMessageLink>();
			for(BoardMessageLink link : new Persistent.InitializingObjectSet<BoardMessageLink>(mFreetalk, query)) {
				final Message linkedMessage = getVisibleMessage(link, ignoredMessages);
				if(linkedMessage == null)
					continue;
				message = linkedMessage;
				// If a thread was forked off a reply, the board also has the reply in its original thread
				if(link instanceof BoardReplyLink)
					linksByBoard.put(link.getBoard().getName(), link);
				else
					linksByBoard.putIfAbsent(link.getBoard().getName(), link);
			}
			if(message == null)
				return null;
			message.getAuthor().getNickname(); // Reads both, so they can be shown even if they are deleted meanwhile
			return new FoundMessage(message, linksByBoard.values(), getParent(message));
		}
	}

	/** Must be called while holding the lock. */
	private Message getParent(Message message) {
		final Query query = mDB.query();
		query.constrain(BoardMessageLink.class);
		try {
			query.descend("mMessageID").constrain(message.getParentID());
		} catch(NoSuchMessageException e) {
			return null;
		}
		query.descend("mBoard").descend("mSubscriber").constrain(mViewer).identity();
		for(BoardMessageLink link : new Persistent.InitializingObjectSet<BoardMessageLink>(mFreetalk, query)) {
			final Message parent = getVisibleMessage(link, Collections.emptySet());
			if(parent != null) {
				parent.getAuthor().getNickname(); // As above
				return parent;
			}
		}
		return null;
	}

	/** Reads the objects while holding the lock, but releases it again and again. The objects which were deleted meanwhile are skipped. */
	private <Type> void forEach(ObjectSet<Type> objects, Consumer<Type> function) {
		final Iterator<Type> iterator = objects.iterator();
		while(true) {
			synchronized(Persistent.transactionLock(mDB)) {
				final long end = System.nanoTime() + BATCH_TIME * 1000 * 1000;
				do {
					if(!iterator.hasNext())
						return;
					function.accept(iterator.next());
				} while(System.nanoTime() < end);
			}
			try {
				Thread.sleep(BATCH_PAUSE);
			} catch(InterruptedException e) {
				Thread.currentThread().interrupt(); // Only the pauses are skipped
			}
		}
	}

}
