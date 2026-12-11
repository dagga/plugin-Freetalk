/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Collects, per own identity, the identities from which it wants messages and did not want messages before, see
 * {@link WoTScoreSnapshot#getNewlyWantedIdentityIDs(WoTScoreSnapshot)}, over the polls of WoT, and hands them out in one batch at most
 * once per period: The message manager retries the hidden messages of the batch with one pass over the unwanted messages of each
 * subscription, see {@link plugins.Freetalk.MessageManager#onIdentitiesWanted(Map)}. So the cost stays bounded however many
 * identities become wanted, for example while WoT fetches the identities again after its database was restored.
 *
 * In memory only: After a restart the first poll counts all wanted identities as newly wanted. The identities are not dropped when
 * Freetalk connects to WoT again: They are only a hint for which hidden messages to retry, the retry checks whether the subscriber
 * wants them.
 *
 * Thread-safe. Its lock is only held for a few instructions, during which no other lock is taken.
 */
final class NewlyWantedIdentities {

	private final long mPeriod;

	/** Key = ID of an own identity, value = the IDs of the identities from which it wants messages now and did not before. */
	private HashMap<String, HashSet<String>> mPending = new HashMap<String, HashSet<String>>();

	/** When the last batch was taken, or when this object was created: The first batch is taken a period after the start. */
	private long mLastBatch;

	/**
	 * @param period The minimal time between two batches, in milliseconds.
	 * @param now The current time: The first batch is taken at least a period later.
	 */
	NewlyWantedIdentities(final long period, final long now) {
		if(period < 0)
			throw new IllegalArgumentException();
		mPeriod = period;
		mLastBatch = now;
	}

	/** Adds the identities to the pending ones, see {@link WoTScoreSnapshot#getNewlyWantedIdentityIDs(WoTScoreSnapshot)}. */
	synchronized void add(final Map<String, ? extends Set<String>> identityIDsByOwnIdentityID) {
		for(Map.Entry<String, ? extends Set<String>> entry : identityIDsByOwnIdentityID.entrySet()) {
			if(entry.getValue().isEmpty())
				continue;
			HashSet<String> pending = mPending.get(entry.getKey());
			if(pending == null) {
				pending = new HashSet<String>();
				mPending.put(entry.getKey(), pending);
			}
			pending.addAll(entry.getValue());
		}
	}

	/**
	 * Takes the pending identities if there are some and the period elapsed since the last batch was taken. Taking none does not start
	 * a new period: Identities added later are taken at the next call then.
	 *
	 * @return The pending identities, which are removed from this object, or null.
	 */
	synchronized HashMap<String, HashSet<String>> takeIfDue(final long now) {
		if(mPending.isEmpty() || now - mLastBatch < mPeriod)
			return null;
		final HashMap<String, HashSet<String>> result = mPending;
		mPending = new HashMap<String, HashSet<String>>();
		mLastBatch = now;
		return result;
	}

	/** Gets the number of pending (own identity, identity) pairs, for logging and tests. */
	synchronized int size() {
		int result = 0;
		for(HashSet<String> pending : mPending.values())
			result += pending.size();
		return result;
	}
}
