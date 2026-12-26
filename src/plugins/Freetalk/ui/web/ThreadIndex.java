/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.HashMap;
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
		/** The position on the page: 1 for the first message. It changes if an older message is downloaded later. */
		private int mNumber;
		private Entry mParent;

		Entry(String messageID, String parentID, String author) {
			mMessageID = messageID;
			mParentID = parentID;
			mAuthor = author;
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
	}

	private final List<Entry> mEntries;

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
	}

	/** @param index The position in the list which was given to the constructor. */
	Entry get(int index) {
		return mEntries.get(index);
	}
}
