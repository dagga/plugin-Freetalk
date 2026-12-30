/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The messages of a thread in the order of the {@link ThreadPage}, and which one is the reply to which.
 *
 * The messages come from strangers: The parent of a message may be missing, a message may be its own parent or the parent of its parent,
 * and a chain of replies may be so long that recursion would overflow the stack.
 */
final class ThreadIndex {

	/** A message of the thread. */
	static final class Entry {
		final String mMessageID;
		/** Null if the message is not downloaded: Then nobody knows its parent. */
		final String mParentID;
		/** The name of the author, null if the message is not downloaded. */
		final String mAuthor;
		final Date mDate;
		final boolean mWasRead;
		final int mAttachmentCount;
		/** The position on the page: 1 for the first message. It changes if an older message is downloaded later. */
		private int mNumber;
		private Entry mParent;
		private int mDepth;
		private Entry mNextUnread;

		Entry(String messageID, String parentID, String author, Date date, boolean wasRead) {
			this(messageID, parentID, author, date, wasRead, 0);
		}

		Entry(String messageID, String parentID, String author, Date date, boolean wasRead, int attachmentCount) {
			mMessageID = messageID;
			mParentID = parentID;
			mAuthor = author;
			mDate = date;
			mWasRead = wasRead;
			mAttachmentCount = attachmentCount;
		}

		boolean isDownloaded() {
			return mAuthor != null;
		}

		int getNumber() {
			return mNumber;
		}

		/** @return The message to which this one is a reply, or null if it is not on the page. Always null for the first message. */
		Entry getParent() {
			return mParent;
		}

		/** @return The level in the tree, see {@link ThreadIndex#getTree()}: 0 for the first message, 1 for the replies to it, and so on. */
		int getDepth() {
			return mDepth;
		}

		/** @return The next message on the page which can be read and was not read yet, or null if there is none. */
		Entry getNextUnread() {
			return mNextUnread;
		}
	}

	private final List<Entry> mEntries;
	private final List<Entry> mTree;
	private final Entry mFirstUnread;

	/** @param entries In the order of the page. The first one is the message which started the thread. */
	ThreadIndex(List<Entry> entries) {
		mEntries = new ArrayList<Entry>(entries);

		final Map<String, Entry> byID = new HashMap<String, Entry>(entries.size() * 2);
		for(Entry entry : mEntries) {
			if(!byID.containsKey(entry.mMessageID))
				byID.put(entry.mMessageID, entry);
		}

		for(int i = 0; i < mEntries.size(); ++i) {
			final Entry entry = mEntries.get(i);
			entry.mNumber = i + 1;
			// The first message of a forked thread is a reply, but to a message of another thread
			final Entry parent = i > 0 ? byID.get(entry.mParentID) : null;
			entry.mParent = parent != entry ? parent : null;
		}
		mTree = makeTree();

		Entry unread = null;
		for(int i = mEntries.size() - 1; i >= 0; --i) {
			final Entry entry = mEntries.get(i);
			entry.mNextUnread = unread;
			// A message which is not downloaded has nothing to read
			if(entry.isDownloaded() && !entry.mWasRead)
				unread = entry;
		}
		mFirstUnread = unread;
	}

	/**
	 * A message whose parent is not known is put below the first message. So is one of each cycle of parents, else none of them would be
	 * in the tree. There is no recursion, see {@link ThreadIndex}.
	 */
	private List<Entry> makeTree() {
		final Map<Entry, List<Entry>> children = new IdentityHashMap<Entry, List<Entry>>();
		for(Entry entry : mEntries) {
			if(entry.mNumber == 1)
				continue;
			final Entry parent = entry.mParent != null ? entry.mParent : mEntries.get(0);
			List<Entry> siblings = children.get(parent);
			if(siblings == null)
				children.put(parent, siblings = new ArrayList<Entry>());
			siblings.add(entry);
		}

		final List<Entry> tree = new ArrayList<Entry>(mEntries.size());
		final boolean[] isInTree = new boolean[mEntries.size()];
		final ArrayDeque<Entry> stack = new ArrayDeque<Entry>();
		for(Entry start : mEntries) {
			// The first message has all others below it, except the cycles
			if(isInTree[start.mNumber - 1])
				continue;
			start.mDepth = start.mNumber == 1 ? 0 : 1;
			stack.push(start);
			while(!stack.isEmpty()) {
				final Entry entry = stack.pop();
				if(isInTree[entry.mNumber - 1])
					continue;
				isInTree[entry.mNumber - 1] = true;
				tree.add(entry);
				final List<Entry> replies = children.get(entry);
				if(replies == null)
					continue;
				for(int i = replies.size() - 1; i >= 0; --i) {
					final Entry reply = replies.get(i);
					if(isInTree[reply.mNumber - 1])
						continue; // The start of a cycle
					reply.mDepth = entry.mDepth + 1;
					stack.push(reply);
				}
			}
		}
		return tree;
	}

	/** @return All messages, each one before the replies to it, and the replies to the same message in the order of the page. */
	List<Entry> getTree() {
		return Collections.unmodifiableList(mTree);
	}

	/** @return The first message on the page which can be read and was not read yet, or null if there is none. */
	Entry getFirstUnread() {
		return mFirstUnread;
	}

	int size() {
		return mEntries.size();
	}

	int getUnreadCount() {
		int count = 0;
		for(Entry entry : mEntries) {
			if(!entry.mWasRead)
				++count;
		}
		return count;
	}

	/** @param index The position in the list which was given to the constructor. */
	Entry get(int index) {
		return mEntries.get(index);
	}
}
