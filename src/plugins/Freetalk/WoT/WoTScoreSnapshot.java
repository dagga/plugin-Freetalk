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
 * and can be published to other threads through a volatile field.
 */
public final class WoTScoreSnapshot {

	/** The values which an own identity gives to an identity. */
	public static final class Values {
		/** The score of the identity in the view of the own identity. */
		public final int score;
		/** The trust which the own identity gives to the identity, null if it gives none. */
		public final Byte trust;

		Values(final int score, final Byte trust) {
			this.score = score;
			this.trust = trust;
		}
	}

	/** Key = ID of the own identity, value = (key = ID of the identity, value = its values in the view of the own identity). */
	private final HashMap<String, HashMap<String, Values>> mValues = new HashMap<String, HashMap<String, Values>>();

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
	 * Gets the IDs of the identities from which at least one own identity wants messages, i.e. which have a score of 0 or more in its
	 * view, see {@link WoTOwnIdentity#wantsMessagesFrom(plugins.Freetalk.Identity)}.
	 */
	public HashSet<String> getWantedIdentityIDs() {
		final HashSet<String> result = new HashSet<String>();
		for(HashMap<String, Values> values : mValues.values()) {
			for(Map.Entry<String, Values> entry : values.entrySet()) {
				if(entry.getValue().score >= 0)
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
}
