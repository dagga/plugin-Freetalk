/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

/**
 * Which message lists a check of the {@link WoTNewMessageListFetcher} fetches directly, one after the other: the one at its start, then
 * the next one as long as each was found, up to a limit. Only holds the state. Not thread-safe: The fetcher synchronizes on itself.
 */
final class ConsecutiveEditions {

	private final long mFirst;

	private final int mLimit;

	/** The number of editions which were fetched, beginning with {@link #mFirst}. */
	private int mFetched = 0;

	/**
	 * @param first The edition to fetch first.
	 * @param limit At most this many editions are fetched.
	 */
	ConsecutiveEditions(long first, int limit) {
		if(first < 0 || limit <= 0)
			throw new IllegalArgumentException("first=" + first + ", limit=" + limit);
		mFirst = first;
		mLimit = limit;
	}

	/** @return The edition to fetch now: the first one, or the one after the latest which was fetched. */
	long getNext() {
		return mFirst + mFetched;
	}

	/**
	 * Tells that the edition {@link #getNext()} was fetched.
	 * @return False if the limit is reached, so the next one must not be fetched.
	 */
	boolean onFetched() {
		++mFetched;
		return mFetched < mLimit;
	}

	/** @return True if the given edition was fetched already. */
	boolean hasFetched(long edition) {
		return edition >= mFirst && edition < getNext();
	}

}
