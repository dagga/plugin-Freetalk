/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import freenet.node.FSParseException;
import freenet.support.SimpleFieldSet;

/**
 * The scores and trusts which WoT gives, in the view of each own identity, to the identities with the Freetalk context, as
 * of one poll of WoT. Built like Sone does: per own identity, the replies to {@code GetIdentitiesByScore} with {@code Truster}
 * = the own identity, {@code Selection} {@code +} then {@code -}, {@code Context} = Freetalk and {@code WantTrustValues=true}.
 * WoT filters by context and own identity itself, so a reply only lists the identities which matter to Freetalk.
 *
 * Not thread-safe while it is being built with {@link #addReply(String, SimpleFieldSet)}. Once built it is not modified anymore,
 * and can be published to other threads through a volatile field: a change is a copy, see
 * {@link #withTrust(String, String, byte)}.
 *
 * Once an own identity was polled, the snapshot answers for it without asking WoT, see {@link #lookup(String, String)}: an identity
 * which WoT did not list has no score in its view, i.e. is not in its trust tree, and has no trust from it.
 */
public final class WoTScoreSnapshot {

	/** The values which an own identity gives to an identity. */
	public static final class Values {
		/**
		 * The values of an identity which WoT did not list for a polled own identity: it has no score and no trust in its view, see
		 * {@link WoTScoreSnapshot#lookup(String, String)}.
		 */
		public static final Values NOT_LISTED = new Values(0, null, false, false);

		/** The score of the identity in the view of the own identity as of the poll, only valid if {@link #hasScore()}. */
		public final int score;
		/** The trust which the own identity gives to the identity, null if it gives none. */
		public final Byte trust;

		private final boolean mHasScore;
		private final boolean mScorePending;

		Values(final int score, final Byte trust) {
			this(score, trust, true, false);
		}

		private Values(final int score, final Byte trust, final boolean hasScore, final boolean scorePending) {
			this.score = score;
			this.trust = trust;
			mHasScore = hasScore;
			mScorePending = scorePending;
		}

		/** Whether the identity had a score in the view of the own identity as of the poll, i.e. was in its trust tree. */
		public boolean hasScore() {
			return mHasScore;
		}

		/**
		 * True if the own identity changed its trust in the identity after the poll, see {@link WoTScoreSnapshot#withTrust(String,
		 * String, byte)}: WoT computed a new score which the snapshot does not know, ask WoT for it. {@link #trust} is the new trust.
		 */
		public boolean isScorePending() {
			return mScorePending;
		}
	}

	/**
	 * Key = ID of the own identity, value = (key = ID of the identity, value = its values in the view of the own identity).
	 * The inner maps are shared between a snapshot and its copies by {@link #withTrust(String, String, byte)}: they must not be
	 * modified once the snapshot is built.
	 */
	private final HashMap<String, HashMap<String, Values>> mValues;

	/** True if this snapshot is a copy made by {@link #withTrust(String, String, byte)}: it cannot be built further. */
	private final boolean mIsCopy;

	/** Creates an empty snapshot, to be built with {@link #addReply(String, SimpleFieldSet)}. */
	public WoTScoreSnapshot() {
		this(new HashMap<String, HashMap<String, Values>>(), false);
	}

	private WoTScoreSnapshot(final HashMap<String, HashMap<String, Values>> values, final boolean isCopy) {
		mValues = values;
		mIsCopy = isCopy;
	}

	/**
	 * Adds a reply of WoT to {@code GetIdentitiesByScore} for the given own identity.
	 *
	 * @param ownIdentityID The ID of the own identity which was sent as {@code Truster}.
	 * @param reply The {@code Identities} message sent by WoT, with {@code WantTrustValues=true}. The identities have the fields
	 *     {@code Identity<i>}, {@code Score<i>} and {@code Trust<i>}, which WoT keeps for older clients and which Freetalk already
	 *     parses in {@link WoTIdentityManager}.
	 * @throws FSParseException If a field is missing or invalid, or if the number of identities does not match {@code Amount}.
	 */
	public void addReply(final String ownIdentityID, final SimpleFieldSet reply) throws FSParseException {
		if(mIsCopy)
			throw new IllegalStateException("A copy made by withTrust() shares its values with the snapshot it was made from");

		HashMap<String, Values> values = mValues.get(ownIdentityID);
		if(values == null) {
			values = new HashMap<String, Values>();
			mValues.put(ownIdentityID, values);
		}

		final int amount = reply.getInt("Amount");
		int idx;
		for(idx = 0; ; idx++) {
			final String identityID = reply.get("Identity" + idx);
			if(identityID == null || identityID.equals(""))
				break;

			final String score = reply.get("Score" + idx);
			if(score == null || score.equals("null"))
				throw new FSParseException("Identity " + identityID + " has no score");

			final String trust = reply.get("Trust" + idx);
			if(trust == null)
				throw new FSParseException("Identity " + identityID + " has no trust field, was WantTrustValues=true sent?");

			try {
				values.put(identityID, new Values(Integer.parseInt(score), trust.equals("null") ? null : Byte.valueOf(trust)));
			} catch(NumberFormatException e) {
				throw new FSParseException("Invalid score or trust of identity " + identityID, e);
			}
		}

		if(idx != amount)
			throw new FSParseException("Parsed identity count does not match expected amount: expected: " + amount + "; actual amount: " + idx);
	}

	/**
	 * Gets the values which the given own identity gives to the given identity, null if the own identity was not polled or if WoT
	 * did not list the identity for it: then the identity has no score in its view, or does not have the Freetalk context.
	 */
	public Values get(final String ownIdentityID, final String identityID) {
		final HashMap<String, Values> values = mValues.get(ownIdentityID);
		return values != null ? values.get(identityID) : null;
	}

	/**
	 * Gets what the snapshot knows of the score and trust which the given own identity gives to the given identity, to answer
	 * without asking WoT:
	 * <ul>
	 * <li>null if the own identity was not polled, for example because it was created after the poll: the snapshot cannot tell.</li>
	 * <li>{@link Values#NOT_LISTED} if WoT did not list the identity for the own identity: it has no score in its view, i.e. is not in
	 * its trust tree, and no trust from it. WoT also does not list the identities which lost the Freetalk context: they are treated
	 * the same way until they get it back, which is fine since Freetalk does not show their messages anyway. And WoT never lists own
	 * identities, so the caller must not use the snapshot for them.</li>
	 * <li>Else the values of the identity. If {@link Values#isScorePending()}, the trust is known but the score is not.</li>
	 * </ul>
	 */
	public Values lookup(final String ownIdentityID, final String identityID) {
		final HashMap<String, Values> values = mValues.get(ownIdentityID);
		if(values == null)
			return null;
		final Values result = values.get(identityID);
		return result != null ? result : Values.NOT_LISTED;
	}

	/**
	 * Returns a copy of this snapshot in which the given own identity gives the given trust to the given identity, for a trust which
	 * Freetalk set in WoT after the poll. WoT computed a new score which is only known at the next poll: the score of the pair is
	 * pending until then, see {@link Values#isScorePending()}. This snapshot is not modified, so readers which got it keep a consistent
	 * view. Returns this snapshot if the own identity was not polled: it cannot tell anything about it anyway.
	 */
	public WoTScoreSnapshot withTrust(final String ownIdentityID, final String identityID, final byte trust) {
		final HashMap<String, Values> values = mValues.get(ownIdentityID);
		if(values == null)
			return this;

		final Values old = values.get(identityID);
		final HashMap<String, Values> newValues = new HashMap<String, Values>(values);
		newValues.put(identityID, old != null ? new Values(old.score, trust, old.mHasScore, true) : new Values(0, trust, false, true));
		final HashMap<String, HashMap<String, Values>> newAllValues = new HashMap<String, HashMap<String, Values>>(mValues);
		newAllValues.put(ownIdentityID, newValues);
		return new WoTScoreSnapshot(newAllValues, true);
	}

	/**
	 * Gets the IDs of the identities from which at least one own identity wants messages, i.e. which have a score of 0 or more in its
	 * view, see {@link WoTOwnIdentity#wantsMessagesFrom(plugins.Freetalk.Identity)}. The scores are the ones of the poll, also for the
	 * pairs whose score is pending.
	 */
	public HashSet<String> getWantedIdentityIDs() {
		final HashSet<String> result = new HashSet<String>();
		for(HashMap<String, Values> values : mValues.values()) {
			for(Map.Entry<String, Values> entry : values.entrySet()) {
				if(entry.getValue().hasScore() && entry.getValue().score >= 0)
					result.add(entry.getKey());
			}
		}
		return result;
	}

	/** Gets the number of (own identity, identity) pairs, for logging. */
	public int size() {
		int result = 0;
		for(HashMap<String, Values> values : mValues.values())
			result += values.size();
		return result;
	}

	/** Gets the number of distinct identities listed for at least one own identity, for logging. */
	public int getIdentityCount() {
		final HashSet<String> result = new HashSet<String>();
		for(HashMap<String, Values> values : mValues.values())
			result.addAll(values.keySet());
		return result.size();
	}

	/** Gets the number of own identities for which a reply was added, for logging. */
	public int getOwnIdentityCount() {
		return mValues.size();
	}
}
