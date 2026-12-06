/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.Iterator;
import java.util.LinkedHashSet;

/**
 * The keys of the values which a read that must not wait for WoT could not answer, see
 * {@link WoTIdentityManager#getScore(WoTOwnIdentity, WoTIdentity)}, queued for one background job which fetches them from WoT one
 * after the other. A key is queued once however often it is added. At most a given number of keys are queued: the other ones are
 * dropped, the next read adds them again.
 *
 * Its lock is only held for a few instructions, during which no other lock is taken, so it can be used while holding any lock.
 */
final class FetchQueue<K> {

	private final int mMaxSize;

	/** In the order in which they were added. */
	private final LinkedHashSet<K> mKeys = new LinkedHashSet<K>();

	/** True from the {@link #add(Object)} which asked to schedule the job until the {@link #take()} or {@link #clear()} which ends it. */
	private boolean mJobScheduled = false;

	/** @param maxSize The maximal amount of queued keys. */
	FetchQueue(final int maxSize) {
		if(maxSize < 1)
			throw new IllegalArgumentException();
		mMaxSize = maxSize;
	}

	/**
	 * Queues the key, unless it is queued already or the queue is full.
	 *
	 * @return True if the caller must schedule the job, which then calls {@link #take()} until it returns null: no job is scheduled
	 *     or running.
	 */
	synchronized boolean add(final K key) {
		if(key == null)
			throw new NullPointerException();
		if(mKeys.size() < mMaxSize)
			mKeys.add(key);
		if(mJobScheduled)
			return false;
		mJobScheduled = true;
		return true;
	}

	/**
	 * For the job: Removes the oldest key from the queue.
	 *
	 * @return The key, or null if the queue is empty: The job must end then, the next {@link #add(Object)} schedules a new one.
	 */
	synchronized K take() {
		final Iterator<K> iterator = mKeys.iterator();
		if(!iterator.hasNext()) {
			mJobScheduled = false;
			return null;
		}
		final K key = iterator.next();
		iterator.remove();
		return key;
	}

	/**
	 * For the job: Drops the queued keys, for example because WoT does not answer, and ends the job: it must not call {@link #take()}
	 * anymore. The next {@link #add(Object)} schedules a new one.
	 */
	synchronized void clear() {
		mKeys.clear();
		mJobScheduled = false;
	}

	synchronized int size() {
		return mKeys.size();
	}
}
