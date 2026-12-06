/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A cache which keeps at most a given number of entries, drops the least recently used one when it is
 * full, and forgets each entry a given time after it was put.
 *
 * Unlike {@link freenet.support.LRUCache} it can store that a key has no value ({@link #putAbsent(Object)}),
 * so the absence of a value is cached as well, and it can remove a key.
 *
 * Thread-safe.
 */
public final class ExpiringLRUCache<K, V> {

	/** The result of {@link #get(Object)} for a key which is not cached or has expired. */
	private static final Object MISS = new Object();

	/** Stands for a cached absent value, see {@link #putAbsent(Object)}. */
	private static final Object ABSENT = new Object();

	private static final class CacheEntry {
		final Object mValue;
		final long mExpiresAt;

		CacheEntry(final Object value, final long expiresAt) {
			mValue = value;
			mExpiresAt = expiresAt;
		}
	}

	private final int mMaxSize;
	private final long mExpiryNanos;
	private final LinkedHashMap<K, CacheEntry> mEntries;

	/**
	 * @param maxSize The maximal amount of entries.
	 * @param expiryMillis How long an entry stays valid after it was put, in milliseconds.
	 */
	public ExpiringLRUCache(final int maxSize, final long expiryMillis) {
		if(maxSize < 1 || expiryMillis < 0)
			throw new IllegalArgumentException();

		mMaxSize = maxSize;
		mExpiryNanos = expiryMillis * 1000 * 1000;
		mEntries = new LinkedHashMap<K, CacheEntry>(16, 0.75f, true) {
			private static final long serialVersionUID = 1L;

			@Override protected boolean removeEldestEntry(final Map.Entry<K, CacheEntry> eldest) {
				return size() > mMaxSize;
			}
		};
	}

	public void put(final K key, final V value) {
		put(key, value, System.nanoTime());
	}

	/** Caches that the key has no value. */
	public void putAbsent(final K key) {
		put(key, ABSENT, System.nanoTime());
	}

	synchronized void put(final K key, final Object value, final long now) {
		if(key == null || value == null)
			throw new NullPointerException();

		mEntries.put(key, new CacheEntry(value, now + mExpiryNanos));
	}

	public synchronized void remove(final K key) {
		mEntries.remove(key);
	}

	public synchronized void clear() {
		mEntries.clear();
	}

	public synchronized int size() {
		return mEntries.size();
	}

	/**
	 * Use {@link #isMiss(Object)}, {@link #isAbsent(Object)} and {@link #value(Object)} on the result.
	 * @return The value, a result for which {@link #isAbsent(Object)} is true if the key is cached as
	 *     having no value, or one for which {@link #isMiss(Object)} is true if the key is not cached
	 *     or its entry has expired.
	 */
	public Object get(final K key) {
		return get(key, System.nanoTime());
	}

	synchronized Object get(final K key, final long now) {
		final CacheEntry entry = mEntries.get(key);

		if(entry == null)
			return MISS;

		if(now - entry.mExpiresAt >= 0) {
			mEntries.remove(key);
			return MISS;
		}

		return entry.mValue;
	}

	public static boolean isMiss(final Object result) {
		return result == MISS;
	}

	public static boolean isAbsent(final Object result) {
		return result == ABSENT;
	}

	/** Casts a result of {@link #get(Object)} which is neither a miss nor absent. */
	@SuppressWarnings("unchecked")
	public V value(final Object result) {
		if(isMiss(result) || isAbsent(result))
			throw new IllegalArgumentException();
		return (V)result;
	}
}
