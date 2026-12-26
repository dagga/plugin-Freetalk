/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import plugins.Freetalk.MessageRating;
import freenet.support.Logger;

/**
 * A rating for a WoTMessage.
 *
 * It is an additive adjustment of the trust value of an identity.
 * For example if your own identity has assigned a trust value of 30 to identity X and you assign a
 * WoTMessageRating with a value of 10 to the identity it will get a trust value of 40.
 *
 * Freetalk does not allow the storage of a new rating which would cause the trust value to exceed the -100 or +100 lower/upper limit.<br />
 * This must be handled this way:<br />
 * The UI must allow reverting of ratings. Reverting a positive rating is equal to subtraction of the given points.<br />
 * If storage of ratings was allowed where the total sum would be > 100, reverting all ratings would result in the target identity being distrusted,
 * even though all removed ratings were positive - if all removed ratings were positive the resulting trust value should be neutral, not negative.<br />
 * The same applies for negative ratings with flipped signs.<br /><br />
 *
 * The trust is not changed in WoT when the rating is stored or removed: WoT can take a long time to reply to a trust change, and Freetalk
 * must not wait for it while holding its locks. Instead, the rating stores the absolute trust value to set in WoT, see
 * {@link #getTrustToSet()}, and {@link WoTMessageManager} sends it to WoT in the background, see
 * {@link WoTMessageManager#sendPendingTrustChanges(WoTMessageManager.TrustSetter)}. Since the value is absolute, sending it again after
 * a timeout, or after a restart, cannot apply the rating twice.<br />
 * At most one rating of each pair of rater and message author has a pending trust change: Its value includes the effect of all
 * ratings and removals of ratings of the pair. {@link WoTMessageManager} maintains this, see
 * {@link WoTMessageManager#rateMessage(WoTOwnIdentity, WoTMessage, byte)}.<br />
 * A removed rating stays in the database, marked as deleted, until its trust change is sent.<br /><br />
 *
 * Only {@link WoTMessageManager} may store or delete WoTMessageRatings, while holding its lock and the
 * {@link plugins.Freetalk.Persistent#transactionLock(Database)}.
 *
 * @author xor (xor@freenetproject.org)
 */
//@IndexedField // I can't think of any query which would need to get all WoTMessageRating objects.
public final class WoTMessageRating extends MessageRating {

	private byte mValue;

	/**
	 * True if {@link #mTrustToSet} must still be sent to WoT.
	 * Ratings stored by Freetalk 0.1-RC5 and older do not have this field, db4o reads it as false: They changed the trust in WoT before
	 * they were stored.
	 */
	private boolean mTrustChangePending;

	/** The trust value which the rater must have for the author of the message in WoT, if {@link #mTrustChangePending}. */
	private byte mTrustToSet;

	/**
	 * True if the user removed this rating, and the trust change which reverts it was not sent to WoT yet: then
	 * {@link #mTrustChangePending} is true too. The rating is deleted from the database once the trust change was sent.
	 */
	private boolean mDeleted;

	/* These booleans are used for preventing the construction of log-strings if logging is disabled (for saving some cpu cycles) */

	private static transient volatile boolean logDEBUG = false;
	private static transient volatile boolean logMINOR = false;

	static {
		Logger.registerClass(WoTMessageRating.class);
	}


	/** Only for the database, which sets the fields. */
	private WoTMessageRating() { }

	/**
	 * @param myTrustToSet The trust value which the rater must have for the author of the message in WoT once this rating is applied,
	 *     see {@link #getTrustToSet()}. The new rating has a pending trust change.
	 */
	protected WoTMessageRating(WoTOwnIdentity myRater, WoTMessage myMessage, byte myValue, byte myTrustToSet) {
		super(myRater, myMessage);

		if(myValue < -100 || myValue > 100)
			throw new IllegalArgumentException("Trust value can be in range of -100 to +100, an adjustment by a rating of " + myValue + " would result in an invalid trust value");

		checkTrustValue(myTrustToSet);

		mValue = myValue;
		mTrustChangePending = true;
		mTrustToSet = myTrustToSet;
		mDeleted = false;
	}

	/**
	 * @throws IllegalArgumentException If the trust value is not in the range of -100 to +100.
	 */
	static void checkTrustValue(int trust) {
		if(trust < -100 || trust > 100)
			throw new IllegalArgumentException("The rating cannot be assigned because the limit of +/- 100 for trust values would be exceeded.");
	}

	@Override public void databaseIntegrityTest() throws Exception {
		super.databaseIntegrityTest();

		if(!(getRater() instanceof WoTIdentity))
			throw new IllegalStateException("getRater() == " + getRater());

		checkedActivate(1);
		if(mValue < - 100 || mValue > 100)
			throw new IllegalStateException("mValue ==  "+ mValue);

		if(mTrustChangePending && (mTrustToSet < -100 || mTrustToSet > 100))
			throw new IllegalStateException("mTrustToSet == " + mTrustToSet);

		if(mDeleted && !mTrustChangePending)
			throw new IllegalStateException("Deleted, but no pending trust change");
	}


	public byte getValue() {
		checkedActivate(1);
		return mValue;
	}

	/**
	 * @return True if the trust change of this rating, or of its removal, was not sent to WoT yet.
	 */
	public boolean isTrustChangePending() {
		checkedActivate(1);
		return mTrustChangePending;
	}

	/**
	 * @return The trust value which the rater must have for the author of the message in WoT once the pending trust change is sent.
	 * @throws IllegalStateException If no trust change is pending.
	 */
	public byte getTrustToSet() {
		checkedActivate(1);
		if(!mTrustChangePending)
			throw new IllegalStateException("No trust change is pending: " + this);
		return mTrustToSet;
	}

	/**
	 * @return True if the user removed this rating, and the trust change which reverts it was not sent to WoT yet.
	 */
	public boolean isDeleted() {
		checkedActivate(1);
		return mDeleted;
	}

	@Override public String toString() {
		if(mDB != null) {
			checkedActivate(1);
			return getRater() + " has rated the message " + getMessage() + " with " + getValue() + " points"
				+ (mDeleted ? ", removed" : "") + (mTrustChangePending ? ", trust " + mTrustToSet + " not yet sent to WoT." : ".");
		} else
			return super.toString();
	}

	/**
	 * Marks this rating as removed by the user, with the trust value which reverts it.
	 * Must be called in a transaction, see {@link #storeWithoutCommit()}.
	 *
	 * @param trustToSet See {@link #getTrustToSet()}.
	 */
	void markAsDeletedWithoutCommit(byte trustToSet) {
		checkTrustValue(trustToSet);
		checkedActivate(1);
		mDeleted = true;
		mTrustChangePending = true;
		mTrustToSet = trustToSet;
		storeWithoutCommit();
	}

	/**
	 * Called when the pending trust change was sent to WoT, or was included in the one of a newer rating or removal of a rating of the
	 * same rater and author: Clears it, and deletes this rating from the database if the user removed it.
	 * Must be called in a transaction, see {@link #storeWithoutCommit()}.
	 */
	void clearTrustChangeWithoutCommit() {
		checkedActivate(1);
		if(!mTrustChangePending)
			throw new IllegalStateException("No trust change is pending: " + this);

		if(mDeleted) {
			if(logDEBUG) Logger.debug(this, "Deleting rating " + this);
			deleteWithoutCommit();
		} else {
			mTrustChangePending = false;
			storeWithoutCommit();
		}
	}

	/**
	 * Overridden to make it visible to {@link WoTMessageManager}, which must hold its lock and the transaction lock.
	 */
	@Override protected void storeWithoutCommit() {
		super.storeWithoutCommit();
	}

	/**
	 * Overridden to make it visible to {@link WoTMessageManager}, which must hold its lock and the transaction lock.
	 */
	@Override protected void deleteWithoutCommit() {
		super.deleteWithoutCommit();
	}
}
