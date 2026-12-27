/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Decides how the {@link WoTNewMessageListFetcher} looks for the new message lists of the identities, other than own identities, from
 * which an own identity wants messages ("wanted" identities). Most of them never post: a permanent USK subscription for each of them
 * costs a USK poller and the watched keys in the node, about 4,100 of them on a real node. So:
 *
 * <ul>
 * <li>An identity which posted recently, i.e. whose newest known message is at most {@link #getActivePeriod()} old, gets a permanent
 * subscription, as before: its next message list is found as fast as the node finds the next edition of a USK.</li>
 * <li>The other wanted identities ("dormant") are checked one after the other: a check is a single USK lookup from the next
 * unavailable message list index, which ends when the node has searched, and the fetch of the latest edition if it found one. Each
 * dormant identity is checked once every {@link #getCheckPeriod()}, and at most {@link #getMaxRunningChecks()} checks run at a time.
 * A check which finds a message list with a recent message makes the identity active: it is subscribed at the next
 * {@link #update(long)}.</li>
 * </ul>
 *
 * Expected delays, with the values chosen by {@link WoTNewMessageListFetcher}:
 * <ul>
 * <li>An identity which became wanted while Freetalk runs, for example by a trust given in WoT, is checked at the next update.</li>
 * <li>After a restart, the first check of each dormant identity happens at a random time within one check period, to spread the
 * load. The recent posters are subscribed at once.</li>
 * <li>The first message list which a dormant identity inserts is found at its next check: at most one check period later, plus the
 * duration of the check, provided the node completes the checks in time. If the node is slower, the checks wait for a free slot in
 * the order in which they are due, and a round takes about (number of dormant identities) &times; (average duration of a check) /
 * {@link #getMaxRunningChecks()}. A check is cancelled after {@link #getCheckTimeout()}.</li>
 * <li>An identity stays subscribed until its newest message is older than the active period.</li>
 * <li>An identity which publishes in WoT the index of its latest message list, see {@link #onIndexHint(String, long, boolean)}, is
 * checked at the next update when that index is newer than the lists already fetched, before the other due checks: This finds the
 * lists of an author who posted, also when its first lists are not available anymore, which a lookup from index 0 cannot get past.
 * If the check does not find that list, for example on a slow node, it is repeated after a delay which starts at
 * {@link #FIRST_HINT_RETRY_DIVISOR} times less than the check period, and doubles up to the check period. The author is known to have
 * a list, unlike most dormant identities, so these checks also go before the regular ones which are due.</li>
 * <li>A reply tells the index of the message list of its parent message and of its thread, see
 * {@link #onReferencedIndex(String, long)}: also for authors who do not publish their index in WoT. That index was written by the
 * replier, not by the author, so it only causes one extra check from it, before the other due checks, and does not change the index
 * from which the regular checks start nor their time.</li>
 * </ul>
 *
 * This class holds the state only, it does not fetch anything and does not depend on the node, so that it can be unit tested. It is
 * not thread-safe: The fetcher synchronizes on itself when calling it.
 */
final class MessageListSubscriptionSchedule {

	/** The changes which {@link #update(long)} asks the fetcher to make. The lists contain identity IDs. */
	static final class Changes {
		/** Subscribe permanently: The identity posted recently. */
		final List<String> subscribe = new ArrayList<String>();
		/** Cancel the subscription: The identity has not posted for the active period. It is dormant now. */
		final List<String> unsubscribe = new ArrayList<String>();
		/** Start a check, and call {@link MessageListSubscriptionSchedule#onCheckFinished(String, long)} when it ends. */
		final List<String> startChecks = new ArrayList<String>();
		/** Cancel the running check: It took longer than the check timeout. It counts as finished already. */
		final List<String> cancelChecks = new ArrayList<String>();

		boolean isEmpty() {
			return subscribe.isEmpty() && unsubscribe.isEmpty() && startChecks.isEmpty() && cancelChecks.isEmpty();
		}
	}

	/** The state of a wanted identity: Each wanted identity is in exactly one of these. */
	enum State {
		/** It has a permanent subscription. */
		SUBSCRIBED,
		/** It is dormant and a check is running. */
		CHECKING,
		/** It is dormant and waits for its next check, or for the update which subscribes it. */
		WAITING
	}

	private final long mActivePeriod;
	private final long mCheckPeriod;
	private final long mCheckTimeout;
	private final int mMaxRunningChecks;
	private final Random mRandom;

	/**
	 * The date of the newest message of each identity, as far as known: from the message lists fetched since the start, and from the
	 * database at the start. Never later than the time at which it was reported, see {@link #onPosted(String, long, long)}.
	 * The message lists only hold the day of each message: such a date is 00:00 UTC of that day.
	 */
	private final HashMap<String, Long> mNewestMessageDates = new HashMap<String, Long>();

	/** The wanted identities which have a permanent subscription. */
	private final HashSet<String> mSubscribed = new HashSet<String>();

	/** The wanted identities whose check is running, with the time at which it started. */
	private final HashMap<String, Long> mRunningChecks = new HashMap<String, Long>();

	/** The other wanted identities, with the time from which they should be checked. */
	private final HashMap<String, Long> mNextCheckTimes = new HashMap<String, Long>();

	/**
	 * The index of the latest message list which each identity published in WoT, see {@link #onIndexHint(String, long, boolean)}. Also
	 * for identities which are not wanted yet: The identity manager tells the hints before the fetcher adds the identities.
	 */
	private final HashMap<String, Long> mIndexHints = new HashMap<String, Long>();

	/**
	 * The identities whose hint is newer than their fetched message lists and which were not checked from it yet: Their next check is
	 * due at once, before the other due checks.
	 */
	private final HashSet<String> mUrgentChecks = new HashSet<String>();

	/**
	 * The identities whose hint is newer than their fetched message lists, also after they were checked from it, with the number of checks
	 * which did not find it, see {@link #onFetched(String, long)}.
	 */
	private final HashMap<String, Integer> mMissingHintedLists = new HashMap<String, Integer>();

	/** The first retry of a hinted list which was not found is one check period divided by this later: 30 minutes instead of 12 hours. */
	static final int FIRST_HINT_RETRY_DIVISOR = 24;

	/** The due time of an urgent check, see {@link #mUrgentChecks}: before any other. */
	private static final long URGENT = Long.MIN_VALUE;

	/**
	 * The index referenced by a reply from which each identity should be checked once, see {@link #onReferencedIndex(String, long)}:
	 * Its next check is that one-shot check, due at once, unless its regular check is due, which goes first. One per identity, the
	 * highest: Each costs a check.
	 */
	private final HashMap<String, Long> mOneShotIndices = new HashMap<String, Long>();

	/** The identities whose running check is a one-shot check, with its index, see {@link #getOneShotIndex(String)}. */
	private final HashMap<String, Long> mRunningOneShotIndices = new HashMap<String, Long>();

	/**
	 * The time of the next regular check of the identities whose next check is a one-shot check, or whose one-shot check runs: It is
	 * due again at that time once the one-shot check finished, so that a replier cannot delay the regular checks of an author by
	 * referencing indices which do not exist.
	 */
	private final HashMap<String, Long> mRegularCheckTimes = new HashMap<String, Long>();

	/** The indices referenced by replies which were tried already for each identity: They are not checked again. */
	private final HashMap<String, HashSet<Long>> mTriedOneShotIndices = new HashMap<String, HashSet<Long>>();

	/**
	 * @param activePeriod An identity whose newest message is at most this old gets a permanent subscription.
	 * @param checkPeriod Each dormant identity is checked once per this period.
	 * @param checkTimeout A check which runs longer than this is cancelled.
	 * @param maxRunningChecks At most this many checks run at a time.
	 * @param random Spreads the first checks after a restart.
	 */
	MessageListSubscriptionSchedule(long activePeriod, long checkPeriod, long checkTimeout, int maxRunningChecks, Random random) {
		if(activePeriod <= 0 || checkPeriod <= 0 || checkTimeout <= 0 || maxRunningChecks <= 0)
			throw new IllegalArgumentException("The periods and the number of checks must be positive.");
		mActivePeriod = activePeriod;
		mCheckPeriod = checkPeriod;
		mCheckTimeout = checkTimeout;
		mMaxRunningChecks = maxRunningChecks;
		mRandom = random;
	}

	long getActivePeriod() {
		return mActivePeriod;
	}

	long getCheckPeriod() {
		return mCheckPeriod;
	}

	long getCheckTimeout() {
		return mCheckTimeout;
	}

	int getMaxRunningChecks() {
		return mMaxRunningChecks;
	}

	/**
	 * Adds a wanted identity. Does nothing if it is wanted already. It is subscribed or checked by the next {@link #update(long)}.
	 *
	 * @param spreadFirstCheck If false, the identity is checked at the next update, unless it posted recently: use it for an identity
	 *     which became wanted while Freetalk runs. If true, the first check happens at a random time within one check period: use it for
	 *     the identities which are wanted after a restart, so that they are not all checked at once.
	 */
	void add(String identityID, long now, boolean spreadFirstCheck) {
		if(getState(identityID) != null)
			return;
		if(mUrgentChecks.contains(identityID)) {
			mNextCheckTimes.put(identityID, URGENT);
			return;
		}
		final long delay = spreadFirstCheck ? (long)(mRandom.nextDouble() * mCheckPeriod) : 0;
		mNextCheckTimes.put(identityID, now + delay);
	}

	/**
	 * Tells the index of the latest message list which the given identity published in WoT. May be called for identities which are not
	 * wanted yet. Does nothing if the identity published the same index or a higher one before.
	 *
	 * @param isNew True if the index is newer than the message lists of the identity which were fetched: Its next check is due at once,
	 *     before the other due checks, also if it is added later, and starts from that index, see {@link #getIndexHint(String)}.
	 * @return The state of the identity if the hint is new, so a subscribed identity can be told the new edition, null if the hint is
	 *     not new or the identity is not wanted.
	 */
	State onIndexHint(String identityID, long index, boolean isNew) {
		final Long previous = mIndexHints.get(identityID);
		if(index < 0 || (previous != null && previous >= index))
			return null;
		mIndexHints.put(identityID, index);
		if(!isNew)
			return null;
		mMissingHintedLists.put(identityID, 0);
		final State state = getState(identityID);
		if(state != State.SUBSCRIBED)
			mUrgentChecks.add(identityID);
		if(state == State.WAITING)
			mNextCheckTimes.put(identityID, URGENT);
		// CHECKING: onCheckFinished() makes the next check due at once
		return state;
	}

	/**
	 * Tells that the message list of the given identity with the given index was fetched. The index which it published in WoT is not
	 * looked for anymore if it is not higher.
	 */
	void onFetched(String identityID, long index) {
		if(index >= getIndexHint(identityID))
			mMissingHintedLists.remove(identityID);
	}

	/** @return The index of the latest message list which the identity published in WoT, or -1 if it did not publish one. */
	long getIndexHint(String identityID) {
		final Long result = mIndexHints.get(identityID);
		return result != null ? result : -1;
	}

	/**
	 * Tells that a reply referenced the message list of the given identity with the given index, in the URI of its parent message or of
	 * its thread: The identity has a list at that index, unless the replier lied. The caller must only call it if that index is not
	 * older than the fetched lists of the identity.
	 * The index was written by the replier, not by the identity: A malicious replier could reference an index which does not exist, to
	 * make the checks of the identity miss its real lists. So it never becomes the start of the regular checks, as
	 * {@link #getIndexHint(String)} does, it only causes one extra check of a dormant identity from it, due at once, after which the
	 * regular checks go on as before, see {@link #getOneShotIndex(String)}.
	 * Does nothing if the identity is not wanted, if the index was tried already for the identity, if it is not higher than the index
	 * which the identity published in WoT (its checks start from there already), or if a higher one is pending.
	 *
	 * @return The state of the identity if the index is new, so the edition can be hinted to the subscription of a subscribed identity:
	 *     That only fetches the edition if it exists, it does not change where the subscription looks. Null if the index is ignored.
	 */
	State onReferencedIndex(String identityID, long index) {
		final State state = getState(identityID);
		if(state == null || index < 0 || index <= getIndexHint(identityID))
			return null;
		final HashSet<Long> tried = mTriedOneShotIndices.get(identityID);
		if(tried != null && tried.contains(index))
			return null;
		if(state == State.SUBSCRIBED) {
			addTriedIndex(identityID, index);
			return state;
		}
		final Long pending = mOneShotIndices.get(identityID);
		if(pending != null && pending >= index)
			return null;
		mOneShotIndices.put(identityID, index);
		if(state == State.WAITING && pending == null) {
			mRegularCheckTimes.put(identityID, mNextCheckTimes.get(identityID));
			mNextCheckTimes.put(identityID, URGENT);
		}
		// CHECKING: onCheckFinished() makes the next check due at once
		return state;
	}

	/**
	 * @return The index referenced by a reply from which the running check of the given identity must look, see
	 *     {@link #onReferencedIndex(String, long)}, or -1 if it is a regular check. The fetcher calls it when {@link #update(long)} asks
	 *     to start a check, and starts it from the higher of this index and the regular start index.
	 */
	long getOneShotIndex(String identityID) {
		final Long result = mRunningOneShotIndices.get(identityID);
		return result != null ? result : -1;
	}

	private void addTriedIndex(String identityID, long index) {
		HashSet<Long> tried = mTriedOneShotIndices.get(identityID);
		if(tried == null) {
			tried = new HashSet<Long>();
			mTriedOneShotIndices.put(identityID, tried);
		}
		tried.add(index);
	}

	/**
	 * Removes an identity which is not wanted anymore, and forgets its messages.
	 * @return Its state before, so the caller knows whether to cancel a subscription or a check, or null if it was not wanted.
	 */
	State remove(String identityID) {
		final State state = getState(identityID);
		mSubscribed.remove(identityID);
		mRunningChecks.remove(identityID);
		mNextCheckTimes.remove(identityID);
		mNewestMessageDates.remove(identityID);
		mIndexHints.remove(identityID);
		mMissingHintedLists.remove(identityID);
		mUrgentChecks.remove(identityID);
		mOneShotIndices.remove(identityID);
		mRunningOneShotIndices.remove(identityID);
		mRegularCheckTimes.remove(identityID);
		mTriedOneShotIndices.remove(identityID);
		return state;
	}

	/** @return The state of the given identity, or null if it is not wanted. */
	State getState(String identityID) {
		if(mSubscribed.contains(identityID))
			return State.SUBSCRIBED;
		if(mRunningChecks.containsKey(identityID))
			return State.CHECKING;
		if(mNextCheckTimes.containsKey(identityID))
			return State.WAITING;
		return null;
	}

	/**
	 * Tells that the given identity has a message of the given date. May be called for identities which are not wanted yet, for
	 * example with the messages in the database at the start.
	 * A date later than now counts as now: An author can set any date, a date in the future would keep it subscribed for ever.
	 */
	void onPosted(String identityID, long messageDate, long now) {
		final long date = Math.min(messageDate, now);
		final Long previous = mNewestMessageDates.get(identityID);
		if(previous == null || previous < date)
			mNewestMessageDates.put(identityID, date);
	}

	/**
	 * Tells that the check of the given identity ended, whatever its result. Its next check is one check period later, or at once if
	 * the identity published a newer hint meanwhile, see {@link #onIndexHint(String, long, boolean)}, or if a reply referenced a new
	 * index, see {@link #onReferencedIndex(String, long)}. After a one-shot check, the next regular check is due when it was before.
	 * It is sooner if the list which the identity published in WoT was not found, see {@link #onFetched(String, long)}.
	 */
	void onCheckFinished(String identityID, long now) {
		if(mRunningChecks.remove(identityID) == null)
			return;
		mRunningOneShotIndices.remove(identityID);
		final Long regularCheckTime = mRegularCheckTimes.remove(identityID); // Only after a one-shot check
		long next;
		if(mUrgentChecks.contains(identityID))
			next = URGENT;
		else if(regularCheckTime != null)
			next = regularCheckTime;
		else
			next = now + mCheckPeriod;
		final Integer failures = mMissingHintedLists.get(identityID);
		if(failures != null) {
			mMissingHintedLists.put(identityID, failures + 1);
			final long delay = mCheckPeriod / FIRST_HINT_RETRY_DIVISOR << Math.min(failures, 10);
			next = Math.min(next, now + Math.min(delay, mCheckPeriod));
		}
		if(mOneShotIndices.containsKey(identityID)) {
			mRegularCheckTimes.put(identityID, next);
			next = URGENT;
		}
		mNextCheckTimes.put(identityID, next);
	}

	/** @return True if the newest known message of the given identity is at most the active period old. */
	boolean postedRecently(String identityID, long now) {
		final Long date = mNewestMessageDates.get(identityID);
		return date != null && date >= now - mActivePeriod;
	}

	/**
	 * Computes the changes to make now, and assumes that the fetcher makes them: subscribes the identities which posted recently,
	 * unsubscribes the ones which did not, cancels the checks which timed out and starts the checks which are due, first the urgent ones
	 * and those of identities whose published list was not found yet, then the most overdue, as long as fewer than {@link #getMaxRunningChecks()} run. Should be called about once per minute.
	 */
	Changes update(long now) {
		final Changes changes = new Changes();

		for(String identityID : new ArrayList<String>(mSubscribed)) {
			if(postedRecently(identityID, now))
				continue;
			mSubscribed.remove(identityID);
			// The subscription watched it until now
			mNextCheckTimes.put(identityID, now + mCheckPeriod);
			changes.unsubscribe.add(identityID);
		}

		for(Map.Entry<String, Long> entry : new ArrayList<Map.Entry<String, Long>>(mRunningChecks.entrySet())) {
			if(now - entry.getValue() < mCheckTimeout)
				continue;
			onCheckFinished(entry.getKey(), now);
			changes.cancelChecks.add(entry.getKey());
		}

		// A running check of an identity which posted recently is left alone: onCheckFinished() makes it waiting, and the next update
		// subscribes it.
		final ArrayList<Map.Entry<String, Long>> due = new ArrayList<Map.Entry<String, Long>>();
		for(Map.Entry<String, Long> entry : new ArrayList<Map.Entry<String, Long>>(mNextCheckTimes.entrySet())) {
			final String identityID = entry.getKey();
			if(postedRecently(identityID, now)) {
				mNextCheckTimes.remove(identityID);
				mUrgentChecks.remove(identityID); // The subscription starts from the hint
				mOneShotIndices.remove(identityID);
				mRegularCheckTimes.remove(identityID);
				mSubscribed.add(identityID);
				changes.subscribe.add(identityID);
			} else if(entry.getValue() <= now)
				due.add(entry);
		}

		Collections.sort(due, new Comparator<Map.Entry<String, Long>>() {
			@Override public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
				final boolean aFirst = a.getValue() == URGENT || mMissingHintedLists.containsKey(a.getKey());
				final boolean bFirst = b.getValue() == URGENT || mMissingHintedLists.containsKey(b.getKey());
				return aFirst != bFirst ? (aFirst ? -1 : 1) : Long.compare(a.getValue(), b.getValue());
			}
		});
		for(Map.Entry<String, Long> entry : due) {
			if(mRunningChecks.size() >= mMaxRunningChecks)
				break;
			final String identityID = entry.getKey();
			mNextCheckTimes.remove(identityID);
			final Long regularCheckTime = mRegularCheckTimes.get(identityID);
			if(regularCheckTime != null && regularCheckTime > now) {
				// The one-shot check. An urgent regular check stays due, see onCheckFinished().
				final long oneShotIndex = mOneShotIndices.remove(identityID);
				mRunningOneShotIndices.put(identityID, oneShotIndex);
				addTriedIndex(identityID, oneShotIndex);
			} else {
				// The regular check is due: It goes first, so that new references cannot delay it for ever. A pending one-shot check
				// follows at once, see onCheckFinished().
				mRegularCheckTimes.remove(identityID);
				mUrgentChecks.remove(identityID);
			}
			mRunningChecks.put(identityID, now);
			changes.startChecks.add(identityID);
		}

		return changes;
	}

	int getSubscribedCount() {
		return mSubscribed.size();
	}

	int getRunningCheckCount() {
		return mRunningChecks.size();
	}

	/** @return The number of wanted identities which are not subscribed: the dormant ones. */
	int getDormantCount() {
		return mRunningChecks.size() + mNextCheckTimes.size();
	}

}
