/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * Counts the downloaded messages, in one pass over all of them: A query for each author would be one for each of the thousands of
 * identities. See {@link MessageManager#getMessageStatistics()}.
 */
public final class MessageStatistics {

	/** The messages of an author. */
	public static final class Author {
		private int mMessageCount = 0;
		private Date mLatestMessage = null;

		public int getMessageCount() {
			return mMessageCount;
		}

		/** @return The date of the newest message. */
		public Date getLatestMessage() {
			return mLatestMessage;
		}
	}

	private final Map<String, Author> mAuthors = new HashMap<String, Author>();

	void add(String authorID, Date date) {
		Author author = mAuthors.get(authorID);
		if(author == null)
			mAuthors.put(authorID, author = new Author());
		++author.mMessageCount;
		if(author.mLatestMessage == null || date.after(author.mLatestMessage))
			author.mLatestMessage = date;
	}

	/** @return The authors of at least one message, by the ID of the identity. */
	public Map<String, Author> getAuthors() {
		return Collections.unmodifiableMap(mAuthors);
	}

}
