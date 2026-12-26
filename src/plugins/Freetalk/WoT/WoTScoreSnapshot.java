/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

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
 *
 * The replies also hold the request URI and nickname of each identity, from which {@link WoTIdentityManager} imports the identities,
 * see {@link #getImportableIdentityIDs()}.
 */
public final class WoTScoreSnapshot {

	/** The fields of an identity which {@link WoTIdentityManager} needs to import it, as WoT sent them. */
	public static final class IdentityData {
		/** The request URI of the identity, null if WoT did not send it. */
		public final String requestURI;
		/**
		 * The nickname of the identity, null or empty if WoT did not send one: WoT sends an empty nickname for an identity which
		 * published an invalid one in its first inserts, until it publishes a valid one.
		 */
		public final String nickname;
		/**
		 * The index of the latest message list which the identity published in WoT, see
		 * {@link WoTIdentityManager#MESSAGE_LIST_INDEX_PROPERTY}, or -1 if it did not publish a valid one.
		 */
		public final long messageListIndex;

		IdentityData(final String requestURI, final String nickname) {
			this(requestURI, nickname, -1);
		}

		IdentityData(final String requestURI, final String nickname, final long messageListIndex) {
			this.requestURI = requestURI;
			this.nickname = nickname;
			this.messageListIndex = messageListIndex;
		}

		/** Whether the identity can be imported, see {@link #nickname}. */
		public boolean hasNickname() {
			return nickname != null && nickname.length() != 0;
		}
	}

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

	/**
	 * Key = ID of an identity listed for at least one own identity, value = its fields. Shared between a snapshot and its copies by
	 * {@link #withTrust(String, String, byte)}: it must not be modified once the snapshot is built.
	 */
	private final HashMap<String, IdentityData> mIdentities;

	/** True if this snapshot is a copy made by {@link #withTrust(String, String, byte)}: it cannot be built further. */
	private final boolean mIsCopy;

	/** Creates an empty snapshot, to be built with {@link #addReply(String, SimpleFieldSet)}. */
	public WoTScoreSnapshot() {
		this(new HashMap<String, HashMap<String, Values>>(), new HashMap<String, IdentityData>(), false);
	}

	private WoTScoreSnapshot(final HashMap<String, HashMap<String, Values>> values, final HashMap<String, IdentityData> identities,
			final boolean isCopy) {
		mValues = values;
		mIdentities = identities;
		mIsCopy = isCopy;
	}

	/**
	 * Adds a reply of WoT to {@code GetIdentitiesByScore} for the given own identity.
	 *
	 * @param ownIdentityID The ID of the own identity which was sent as {@code Truster}.
	 * @param reply The {@code Identities} message sent by WoT, with {@code WantTrustValues=true}. The identities have the fields
	 *     {@code Identity<i>}, {@code Score<i>} and {@code Trust<i>}, which WoT keeps for older clients and which Freetalk already
	 *     parses in {@link WoTIdentityManager}, and also {@code RequestURI<i>} and {@code Nickname<i>}, like the reply to
	 *     {@code GetOwnIdentities}.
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
			mIdentities.put(identityID, new IdentityData(reply.get("RequestURI" + idx), reply.get("Nickname" + idx),
				parseMessageListIndex(reply, idx)));
		}

		if(idx != amount)
			throw new FSParseException("Parsed identity count does not match expected amount: expected: " + amount + "; actual amount: " + idx);
	}

	/**
	 * Gets the index which the identity number {@code idx} of the reply published as {@link WoTIdentityManager#MESSAGE_LIST_INDEX_PROPERTY},
	 * from the fields {@code Properties<idx>.Property<j>.Name} and {@code .Value} which WoT sends for each identity of the reply, also
	 * of the reply to {@code GetOwnIdentities}. The identity chose the value: an invalid one, or one above {@link Integer#MAX_VALUE}, is
	 * ignored.
	 *
	 * @return The index, or -1 if the identity did not publish a valid one.
	 */
	static long parseMessageListIndex(final SimpleFieldSet reply, final int idx) {
		for(int j = 0; ; j++) {
			final String name = reply.get("Properties" + idx + ".Property" + j + ".Name");
			if(name == null)
				return -1;
			if(!name.equals(WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY))
				continue;
			try {
				final long index = Long.parseLong(reply.get("Properties" + idx + ".Property" + j + ".Value"));
				// fred adds small numbers to the editions of a USK: a huge index would overflow there
				return index >= 0 && index <= Integer.MAX_VALUE ? index : -1;
			} catch(NumberFormatException e) {
				return -1;
			}
		}
	}

	/**
	 * Gets the index of the latest message list which each of the given identities published in WoT, see
	 * {@link IdentityData#messageListIndex}. The identities which did not publish one are not in the result.
	 */
	public HashMap<String, Long> getMessageListIndices(final Set<String> identityIDs) {
		final HashMap<String, Long> result = new HashMap<String, Long>();
		for(String identityID : identityIDs) {
			final IdentityData identity = mIdentities.get(identityID);
			if(identity != null && identity.messageListIndex >= 0)
				result.put(identityID, identity.messageListIndex);
		}
		return result;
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
		return new WoTScoreSnapshot(newAllValues, mIdentities, true);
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
				if(isWanted(entry.getValue()))
					result.add(entry.getKey());
			}
		}
		return result;
	}

	/**
	 * Gets, per own identity, the IDs of the identities from which it wants messages, see {@link #getWantedIdentityIDs()}, and did not
	 * want messages in the given previous snapshot: because their score was negative, or because WoT did not list them, for example
	 * while it fetched them again after its database was restored. All of them if there is no previous snapshot, or if the own identity
	 * was not polled in it.
	 *
	 * For {@link WoTIdentityManager}, which tells the message manager to show at once their messages which it did not show.
	 *
	 * @param previous The snapshot of the previous poll, null if there is none.
	 * @return Key = ID of an own identity, value = the IDs of the identities. Own identities without such identities are not in it.
	 */
	public HashMap<String, HashSet<String>> getNewlyWantedIdentityIDs(final WoTScoreSnapshot previous) {
		final HashMap<String, HashSet<String>> result = new HashMap<String, HashSet<String>>();
		for(Map.Entry<String, HashMap<String, Values>> ownIdentity : mValues.entrySet()) {
			final HashMap<String, Values> previousValues = previous != null ? previous.mValues.get(ownIdentity.getKey()) : null;
			HashSet<String> newlyWanted = null;
			for(Map.Entry<String, Values> entry : ownIdentity.getValue().entrySet()) {
				if(!isWanted(entry.getValue()) || (previousValues != null && isWanted(previousValues.get(entry.getKey()))))
					continue;
				if(newlyWanted == null) {
					newlyWanted = new HashSet<String>();
					result.put(ownIdentity.getKey(), newlyWanted);
				}
				newlyWanted.add(entry.getKey());
			}
		}
		return result;
	}

	/** Whether an own identity wants messages from an identity with these values, see {@link #getWantedIdentityIDs()}. */
	private static boolean isWanted(final Values values) {
		return values != null && values.hasScore() && values.score >= 0;
	}

	/**
	 * Gets the IDs of the identities which {@link WoTIdentityManager} imports and keeps: the ones from which at least one own identity
	 * wants messages, see {@link #getWantedIdentityIDs()}, and which have a nickname, see {@link IdentityData#hasNickname()}. That is
	 * the union of the replies with {@code Selection} {@code +}, the set which the {@code GetIdentitiesByScore} without
	 * {@code Truster} returned before: WoT listed in it, for each own identity, the identities with a score of 0 or more.
	 */
	public HashSet<String> getImportableIdentityIDs() {
		final HashSet<String> result = getWantedIdentityIDs();
		for(Iterator<String> i = result.iterator(); i.hasNext(); ) {
			final IdentityData identity = mIdentities.get(i.next());
			if(identity == null || !identity.hasNickname())
				i.remove();
		}
		return result;
	}

	/** Gets the fields of the given identity, null if it was not listed for any own identity. */
	public IdentityData getIdentityData(final String identityID) {
		return mIdentities.get(identityID);
	}

	/**
	 * Gets the given IDs which are not in the known ones, all of them if {@code known} is null.
	 * {@link WoTIdentityManager} uses it to only look up in its database the identities which it did not import or find at the
	 * previous poll.
	 */
	public static ArrayList<String> getUnknownIDs(final Set<String> ids, final Set<String> known) {
		final ArrayList<String> result = new ArrayList<String>(ids.size());
		for(String id : ids) {
			if(known == null || !known.contains(id))
				result.add(id);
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
