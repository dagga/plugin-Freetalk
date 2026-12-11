/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import plugins.Freetalk.Freetalk;

/**
 * Decides which identities the garbage collection of {@link WoTIdentityManager} deletes, see issue #112.
 *
 * The garbage collection deletes the identities which WoT does not list anymore: an identity which lost the Freetalk context, or
 * from which no own identity wants messages anymore, i.e. whose score became negative. With them it deletes their messages and
 * message lists, which cannot always be fetched again. Nothing urgent depends on it: the messages of an identity which an own
 * identity does not want anymore are removed from its boards without it, see {@code MessageManager.recheckWantedMessages()}, and the
 * message lists of an identity which WoT does not list are not fetched anymore. It only frees space in the database.
 *
 * But WoT may not list an identity for reasons which do not last, and deleting it then loses data:
 * <ul>
 * <li>WoT is starting, its database was replaced by an empty one, or it is being restored: It then lists no own identity, or no
 * identity at all, and an own identity which is restored gets its trust tree back gradually, over hours, while WoT fetches the
 * identities again.</li>
 * <li>WoT was reloaded, or Freetalk was disconnected from it.</li>
 * </ul>
 *
 * Therefore:
 * <ul>
 * <li>Own identities are never garbage collected: Their data in Freetalk, i.e. subscriptions, posted messages, ratings and
 * settings, cannot be fetched again. An own identity which WoT does not list is kept and shown as missing, the user can delete it,
 * see {@link WoTIdentityManager#deleteOwnIdentity(String)}.</li>
 * <li>A poll of WoT is only used if it lists all own identities of Freetalk, and at least one identity if Freetalk has some, see
 * {@link #whyNotUsable(Collection, Set, int, Set)}: Otherwise WoT is empty, being restored, or the user deleted an own identity in
 * WoT, and must restore it, or delete it in Freetalk too.</li>
 * <li>An identity is deleted only once it was missing from all usable polls checked during at least {@link #MIN_MISSING_TIME}, as
 * stored in the identity, see {@link WoTIdentity#getMissingFromWoTSince()}, and, since Freetalk started or connected to WoT again,
 * from at least {@link #MIN_MISSING_CHECKS} consecutive checks during at least {@link #MIN_OBSERVATION_TIME}.</li>
 * </ul>
 *
 * Holds the observations since Freetalk started or connected to WoT again, in memory. Not thread-safe: Only used by the garbage
 * collection, which runs at the end of a poll, of which only one runs at a time.
 */
final class IdentityGarbageCollectionPolicy {

	/**
	 * How long an identity must be missing from WoT before it is deleted, as stored in the identity: 3 days.
	 *
	 * WoT fetched again about 21,000 identities in about 2 hours after its database was emptied on a fast node, see issue #112, but
	 * a slow node, or a WoT whose fetches are slow, may take much longer, and the node may be stopped meanwhile. Keeping an identity
	 * for a few days costs only some space in the database, see above, deleting it too early loses its messages.
	 */
	static final long MIN_MISSING_TIME = Freetalk.FAST_DEBUG_MODE ? TimeUnit.MINUTES.toMillis(2) : TimeUnit.DAYS.toMillis(3);

	/**
	 * How many consecutive usable polls must have been checked since Freetalk started or connected to WoT again, without listing the
	 * identity, before it is deleted: A single poll is never enough, and a restart of the node, after which WoT may still be starting,
	 * does not count as missing for {@link #MIN_MISSING_TIME}.
	 */
	static final int MIN_MISSING_CHECKS = 3;

	/**
	 * How long the identity must have been missing since Freetalk started or connected to WoT again, before it is deleted: 1 hour, so
	 * a WoT which was just started or reloaded, or whose database was replaced while the node was stopped, has time to fetch again
	 * the identities of its trust tree, also after a node was stopped for longer than {@link #MIN_MISSING_TIME}.
	 */
	static final long MIN_OBSERVATION_TIME = Freetalk.FAST_DEBUG_MODE ? TimeUnit.MINUTES.toMillis(1) : TimeUnit.HOURS.toMillis(1);

	/** What was observed about a missing identity since Freetalk started or connected to WoT again. */
	private static final class Observation {
		/** When the first check of the series noticed that it was missing. */
		final long mFirstMissing;
		/** How many consecutive checks noticed that it was missing. */
		int mChecks = 1;

		Observation(final long firstMissing) {
			mFirstMissing = firstMissing;
		}
	}

	/** Key = ID of an identity which was missing from all checks since its first one, see {@link #onCheck(Set, long)}. */
	private final HashMap<String, Observation> mObservations = new HashMap<String, Observation>();

	/**
	 * Gets why a poll of WoT cannot be used by the garbage collection, null if it can.
	 *
	 * @param storedOwnIdentityIDs The IDs of the own identities which Freetalk has.
	 * @param receivedOwnIdentityIDs The IDs of the own identities which WoT listed, null if the fetch of the own identities failed.
	 * @param storedIdentityCount The number of identities, not own identities, which Freetalk has.
	 * @param receivedIdentityIDs The IDs of the identities which the poll listed, null if it failed or was incomplete.
	 */
	static String whyNotUsable(final Collection<String> storedOwnIdentityIDs, final Set<String> receivedOwnIdentityIDs,
			final int storedIdentityCount, final Set<String> receivedIdentityIDs) {
		if(receivedOwnIdentityIDs == null)
			return "the own identities were not fetched completely";
		if(receivedIdentityIDs == null)
			return "the identities were not imported completely";
		for(String ownIdentityID : storedOwnIdentityIDs) {
			if(!receivedOwnIdentityIDs.contains(ownIdentityID)) {
				return "WoT does not list the own identity " + ownIdentityID + " (WoT is empty, being restored, or the own identity"
					+ " was deleted in WoT: restore it in WoT, or delete it in Freetalk)";
			}
		}
		if(storedIdentityCount > 0 && receivedIdentityIDs.isEmpty())
			return "WoT does not list any identity (WoT is empty or being restored)";
		return null;
	}

	/** Forgets what was observed: Called when Freetalk connected to WoT again, which may have been reloaded. */
	void reset() {
		mObservations.clear();
	}

	/**
	 * Records a check of a usable poll, see {@link #whyNotUsable(Collection, Set, int, Set)}.
	 *
	 * @param missingIDs The IDs of the identities, not own identities, which Freetalk has and the poll did not list.
	 */
	void onCheck(final Set<String> missingIDs, final long now) {
		for(Iterator<String> i = mObservations.keySet().iterator(); i.hasNext(); ) {
			if(!missingIDs.contains(i.next()))
				i.remove(); // Listed again: A later absence starts a new series
		}
		for(String id : missingIDs) {
			final Observation observation = mObservations.get(id);
			if(observation == null)
				mObservations.put(id, new Observation(now));
			else
				++observation.mChecks;
		}
	}

	/**
	 * @param missingSince Since when the identity is missing, as stored in it, see {@link WoTIdentity#getMissingFromWoTSince()}.
	 * @return True if the identity can be deleted: It was missing from the last check, see {@link #onCheck(Set, long)}, and the
	 *     conditions of this class are met.
	 */
	boolean mayDelete(final String id, final long missingSince, final long now) {
		final Observation observation = mObservations.get(id);
		return observation != null
			&& missingSince != 0 && now - missingSince >= MIN_MISSING_TIME
			&& observation.mChecks >= MIN_MISSING_CHECKS && now - observation.mFirstMissing >= MIN_OBSERVATION_TIME;
	}

	/** @return The number of identities which were missing from the last check, for logging. */
	int getMissingCount() {
		return mObservations.size();
	}
}
