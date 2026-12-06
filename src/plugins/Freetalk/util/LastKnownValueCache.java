/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A cache which keeps at most a given number of entries and drops the least recently used one when it is full. Unlike
 * {@link ExpiringLRUCache}, an entry is not forgotten when it gets old: It is only not fresh anymore, see
 * {@link #getFresh(Object, long)}, so the caller can fetch a new value but still show the last known one meanwhile, see
 * {@link #getLastKnown(Object)}.
 *
 * Thread-safe. Its lock is only held for a few instructions, during which no other lock is taken. The times are given by the
 * caller, in milliseconds, for testing.
 */
public final class LastKnownValueCache<K, V> {

	private static final class CacheEntry<V> {
		final V mValue;
		final long mPutTime;

		CacheEntry(final V value, final long putTime) {
			mValue = value;
			mPutTime = putTime;
		}
	}

	private final long mFreshMillis;
	private final LinkedHashMap<K, CacheEntry<V>> mEntries;

	/**
	 * @param maxSize The maximal amount of entries.
	 * @param freshMillis How long an entry is fresh after it was put, in milliseconds.
	 */
	public LastKnownValueCache(final int maxSize, final long freshMillis) {
		if(maxSize < 1 || freshMillis < 0)
			throw new IllegalArgumentException();

		mFreshMillis = freshMillis;
		mEntries = new LinkedHashMap<K, CacheEntry<V>>(16, 0.75f, true) {
			private static final long serialVersionUID = 1L;

			@Override protected boolean removeEldestEntry(final Map.Entry<K, CacheEntry<V>> eldest) {
				return size() > maxSize;
			}
		};
	}

	public synchronized void put(final K key, final V value, final long now) {
		if(key == null || value == null)
			throw new NullPointerException();

		mEntries.put(key, new CacheEntry<V>(value, now));
	}

	/** @return The value if it was put less than the fresh time ago, else null. */
	public synchronized V getFresh(final K key, final long now) {
		final CacheEntry<V> entry = mEntries.get(key);
		if(entry == null || now - entry.mPutTime >= mFreshMillis || now < entry.mPutTime)
			return null;
		return entry.mValue;
	}

	/** @return The last value which was put, however old, or null if there is none. */
	public synchronized V getLastKnown(final K key) {
		final CacheEntry<V> entry = mEntries.get(key);
		return entry != null ? entry.mValue : null;
	}

	public synchronized int size() {
		return mEntries.size();
	}
}
