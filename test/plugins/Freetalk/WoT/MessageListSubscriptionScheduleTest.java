/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Random;

import org.junit.Test;

import plugins.Freetalk.WoT.MessageListSubscriptionSchedule.Changes;
import plugins.Freetalk.WoT.MessageListSubscriptionSchedule.State;

/** Tests {@link MessageListSubscriptionSchedule}. */
public final class MessageListSubscriptionScheduleTest {

	private static final long MINUTE = 60 * 1000;
	private static final long HOUR = 60 * MINUTE;
	private static final long DAY = 24 * HOUR;

	private static final long ACTIVE_PERIOD = 30 * DAY;
	private static final long CHECK_PERIOD = 12 * HOUR;
	private static final long CHECK_TIMEOUT = 15 * MINUTE;
	private static final int MAX_RUNNING_CHECKS = 4;

	/** A date far from 0, so that "the active period before now" is a valid date. */
	private static final long START = 1000 * DAY;

	private static MessageListSubscriptionSchedule newSchedule() {
		return new MessageListSubscriptionSchedule(ACTIVE_PERIOD, CHECK_PERIOD, CHECK_TIMEOUT, MAX_RUNNING_CHECKS, new Random(1));
	}

	@Test public void testRecentPosterIsSubscribedOthersAreChecked() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("recent", START - 29 * DAY, START);
		schedule.onPosted("old", START - 31 * DAY, START);
		schedule.add("recent", START, false);
		schedule.add("old", START, false);
		schedule.add("never", START, false);

		final Changes changes = schedule.update(START);
		assertEquals(1, changes.subscribe.size());
		assertEquals("recent", changes.subscribe.get(0));
		assertEquals(2, changes.startChecks.size());
		assertTrue(changes.startChecks.contains("old"));
		assertTrue(changes.startChecks.contains("never"));
		assertTrue(changes.unsubscribe.isEmpty());
		assertTrue(changes.cancelChecks.isEmpty());

		assertEquals(State.SUBSCRIBED, schedule.getState("recent"));
		assertEquals(State.CHECKING, schedule.getState("old"));
		assertEquals(State.CHECKING, schedule.getState("never"));
		assertEquals(1, schedule.getSubscribedCount());
		assertEquals(2, schedule.getDormantCount());

		assertTrue(schedule.update(START + MINUTE).isEmpty()); // Nothing changed
	}

	@Test public void testDormantIdentityIsCheckedOncePerPeriod() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		assertEquals(1, schedule.update(START).startChecks.size());

		final long end = START + 2 * MINUTE;
		schedule.onCheckFinished("a", end);
		assertEquals(State.WAITING, schedule.getState("a"));

		for(long time = end; time < end + CHECK_PERIOD; time += MINUTE)
			assertTrue(schedule.update(time).isEmpty());

		final Changes changes = schedule.update(end + CHECK_PERIOD);
		assertEquals(1, changes.startChecks.size());
		assertEquals("a", changes.startChecks.get(0));
	}

	@Test public void testAtMostMaxRunningChecksMostOverdueFirst() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		for(int i = 0; i < 10; i++)
			schedule.add("i" + i, START + i * MINUTE, false); // i0 is due first

		Changes changes = schedule.update(START + HOUR);
		assertEquals(MAX_RUNNING_CHECKS, changes.startChecks.size());
		for(int i = 0; i < MAX_RUNNING_CHECKS; i++)
			assertEquals("i" + i, changes.startChecks.get(i));
		assertEquals(MAX_RUNNING_CHECKS, schedule.getRunningCheckCount());

		assertTrue(schedule.update(START + HOUR + MINUTE).startChecks.isEmpty()); // No free slot

		schedule.onCheckFinished("i2", START + HOUR + MINUTE);
		changes = schedule.update(START + HOUR + 2 * MINUTE);
		assertEquals(1, changes.startChecks.size());
		assertEquals("i4", changes.startChecks.get(0));
	}

	@Test public void testFirstChecksAfterRestartAreSpread() {
		final MessageListSubscriptionSchedule schedule =
			new MessageListSubscriptionSchedule(ACTIVE_PERIOD, CHECK_PERIOD, CHECK_TIMEOUT, 1000, new Random(1));
		for(int i = 0; i < 1000; i++)
			schedule.add("i" + i, START, true);

		int checked = 0;
		int checkedInFirstHalf = 0;
		for(long time = START; time <= START + CHECK_PERIOD; time += MINUTE) {
			final Changes changes = schedule.update(time);
			assertTrue("At most a few checks per minute: " + changes.startChecks.size(), changes.startChecks.size() <= 10);
			checked += changes.startChecks.size();
			if(time < START + CHECK_PERIOD / 2)
				checkedInFirstHalf += changes.startChecks.size();
		}
		assertEquals("Each identity is checked within one period", 1000, checked);
		assertTrue(checkedInFirstHalf > 400 && checkedInFirstHalf < 600);
	}

	@Test public void testIdentityWhichStopsPostingIsUnsubscribed() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START, START);
		schedule.add("a", START, false);
		assertEquals(1, schedule.update(START).subscribe.size());

		assertTrue(schedule.update(START + ACTIVE_PERIOD).isEmpty()); // Still recent

		final long end = START + ACTIVE_PERIOD + MINUTE;
		Changes changes = schedule.update(end);
		assertEquals(1, changes.unsubscribe.size());
		assertEquals("a", changes.unsubscribe.get(0));
		assertTrue(changes.startChecks.isEmpty()); // The subscription watched it until now
		assertEquals(State.WAITING, schedule.getState("a"));

		assertTrue(schedule.update(end + CHECK_PERIOD - MINUTE).isEmpty());
		assertEquals(1, schedule.update(end + CHECK_PERIOD).startChecks.size());
	}

	@Test public void testSubscriptionContinuesWhileThePosterPosts() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START, START);
		schedule.add("a", START, false);
		schedule.update(START);

		schedule.onPosted("a", START + 20 * DAY, START + 20 * DAY);
		for(long time = START; time <= START + 50 * DAY; time += HOUR)
			assertTrue(schedule.update(time).isEmpty());
		assertEquals(1, schedule.update(START + 50 * DAY + MINUTE).unsubscribe.size());
	}

	@Test public void testCheckWhichFindsARecentMessageSubscribes() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START - 100 * DAY, START);
		schedule.add("a", START, false);
		assertEquals(1, schedule.update(START).startChecks.size());

		// The check found and fetched a new message list
		schedule.onPosted("a", START + MINUTE, START + MINUTE);
		assertTrue(schedule.update(START + MINUTE).isEmpty()); // The check is still running
		schedule.onCheckFinished("a", START + 2 * MINUTE);

		final Changes changes = schedule.update(START + 2 * MINUTE);
		assertEquals(1, changes.subscribe.size());
		assertEquals(State.SUBSCRIBED, schedule.getState("a"));
	}

	@Test public void testCheckWhichFindsAnOldMessageDoesNotSubscribe() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);
		schedule.onPosted("a", START - 2 * 365 * DAY, START + MINUTE); // An old list, inserted long ago
		schedule.onCheckFinished("a", START + MINUTE);
		assertTrue(schedule.update(START + 2 * MINUTE).isEmpty());
		assertEquals(State.WAITING, schedule.getState("a"));
	}

	@Test public void testCheckTimeout() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);

		assertTrue(schedule.update(START + CHECK_TIMEOUT - 1).isEmpty());
		final Changes changes = schedule.update(START + CHECK_TIMEOUT);
		assertEquals(1, changes.cancelChecks.size());
		assertEquals("a", changes.cancelChecks.get(0));
		assertTrue(changes.startChecks.isEmpty());
		assertEquals(State.WAITING, schedule.getState("a"));
		assertEquals(0, schedule.getRunningCheckCount());

		// The cancelled check ends later: it must not move the next check
		schedule.onCheckFinished("a", START + CHECK_TIMEOUT + HOUR);
		assertEquals(1, schedule.update(START + CHECK_TIMEOUT + CHECK_PERIOD).startChecks.size());
	}

	@Test public void testDateInTheFutureCountsAsNow() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START + 10 * 365 * DAY, START);
		schedule.add("a", START, false);
		assertEquals(1, schedule.update(START).subscribe.size());
		assertEquals(1, schedule.update(START + ACTIVE_PERIOD + MINUTE).unsubscribe.size());
	}

	@Test public void testAddAndRemove() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		assertNull(schedule.getState("a"));
		assertNull(schedule.remove("a"));

		schedule.onPosted("a", START, START);
		schedule.add("a", START, false);
		schedule.add("b", START, false);
		schedule.add("c", START + HOUR, false);
		schedule.update(START);
		schedule.add("a", START, false); // Wanted already: no change
		assertEquals(State.SUBSCRIBED, schedule.getState("a"));

		assertEquals(State.SUBSCRIBED, schedule.remove("a"));
		assertEquals(State.CHECKING, schedule.remove("b"));
		assertEquals(State.WAITING, schedule.remove("c"));
		assertNull(schedule.getState("a"));
		assertEquals(0, schedule.getSubscribedCount());
		assertEquals(0, schedule.getDormantCount());
		assertTrue(schedule.update(START + 2 * HOUR).isEmpty());

		schedule.onCheckFinished("b", START + 2 * HOUR); // Its check ends after the removal: no effect
		assertNull(schedule.getState("b"));

		// Its messages were forgotten: wanted again, it is checked first
		schedule.add("a", START + 2 * HOUR, false);
		assertEquals(1, schedule.update(START + 2 * HOUR).startChecks.size());
	}

	/**
	 * Simulates the real node: 4,000 dormant identities, checks which take 3 minutes, an update per minute, the values of
	 * {@link WoTNewMessageListFetcher}. Each identity must be checked once per check period plus a few minutes, so that a new message
	 * list is found within that delay.
	 */
	@Test public void testDelayWithManyDormantIdentities() {
		final int identities = 4000;
		final long checkDuration = 3 * MINUTE;
		final MessageListSubscriptionSchedule schedule =
			new MessageListSubscriptionSchedule(ACTIVE_PERIOD, CHECK_PERIOD, CHECK_TIMEOUT, 32, new Random(1));
		for(int i = 0; i < identities; i++)
			schedule.add("i" + i, START, true);

		final HashMap<String, Long> lastCheckEnds = new HashMap<String, Long>();
		final HashMap<String, Long> runningChecks = new HashMap<String, Long>();
		long maxInterval = 0;
		int maxRunning = 0;
		for(long time = START; time < START + 3 * CHECK_PERIOD; time += MINUTE) {
			for(String id : runningChecks.keySet().toArray(new String[0])) {
				if(time - runningChecks.get(id) >= checkDuration) {
					runningChecks.remove(id);
					schedule.onCheckFinished(id, time);
					lastCheckEnds.put(id, time);
				}
			}
			for(String id : schedule.update(time).startChecks) {
				final Long lastEnd = lastCheckEnds.get(id);
				if(lastEnd != null)
					maxInterval = Math.max(maxInterval, time - lastEnd);
				runningChecks.put(id, time);
			}
			maxRunning = Math.max(maxRunning, runningChecks.size());
		}
		assertEquals(identities, lastCheckEnds.size());
		assertTrue("Interval between two checks: " + maxInterval, maxInterval <= CHECK_PERIOD + 5 * MINUTE);
		assertTrue("Running checks: " + maxRunning, maxRunning <= 32);
	}

	/** After a restart, an identity which published a newer index is checked at once, before the others, not within a check period. */
	@Test public void testNewHintMakesFirstCheckUrgent() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		assertNull(schedule.onIndexHint("hinted", 20, true)); // Not wanted yet: kept for add()
		for(int i = 0; i < 10; i++)
			schedule.add("i" + i, START - CHECK_PERIOD, false); // Overdue for a whole period
		schedule.add("hinted", START, true);

		final Changes changes = schedule.update(START);
		assertEquals(MAX_RUNNING_CHECKS, changes.startChecks.size());
		assertEquals("hinted", changes.startChecks.get(0));
		assertEquals(20, schedule.getIndexHint("hinted"));
		assertEquals(-1, schedule.getIndexHint("i0"));

		// The urgency is used up: the next check is one period later
		schedule.onCheckFinished("hinted", START + MINUTE);
		assertEquals(State.WAITING, schedule.getState("hinted"));
		assertFalse(schedule.update(START + 2 * MINUTE).startChecks.contains("hinted"));
	}

	@Test public void testNewHintOfWaitingIdentity() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);
		schedule.onCheckFinished("a", START + MINUTE);
		assertTrue(schedule.update(START + 2 * MINUTE).isEmpty());

		assertEquals(State.WAITING, schedule.onIndexHint("a", 5, true));
		assertEquals("a", schedule.update(START + 3 * MINUTE).startChecks.get(0));

		// The same hint, or an older one, changes nothing
		schedule.onCheckFinished("a", START + 4 * MINUTE);
		assertNull(schedule.onIndexHint("a", 5, true));
		assertNull(schedule.onIndexHint("a", 4, true));
		assertTrue(schedule.update(START + 5 * MINUTE).isEmpty());
		assertEquals(5, schedule.getIndexHint("a"));
	}

	@Test public void testNewHintDuringCheckChecksAgainAtOnce() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);
		assertEquals(State.CHECKING, schedule.onIndexHint("a", 7, true));
		schedule.onCheckFinished("a", START + MINUTE);
		assertEquals("a", schedule.update(START + 2 * MINUTE).startChecks.get(0));
	}

	/** A hint which is not newer than the fetched lists is kept, as start of the checks, but does not make a check urgent. */
	/** On a slow node a check may be cancelled before it finds the list. The author was only checked again 12 hours later. */
	@Test public void testHintedListWhichWasNotFoundIsRetriedSoon() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onIndexHint("a", 5, true);
		schedule.add("a", START, true);
		long now = START;
		assertEquals(1, schedule.update(now).startChecks.size());
		for(long delay : new long[] { HOUR / 2, HOUR, 2 * HOUR, 4 * HOUR, 8 * HOUR, CHECK_PERIOD, CHECK_PERIOD }) {
			now += CHECK_TIMEOUT;
			assertEquals(1, schedule.update(now).cancelChecks.size());
			assertTrue(schedule.update(now + delay - MINUTE).startChecks.isEmpty());
			now += delay;
			assertEquals("Delay " + delay, 1, schedule.update(now).startChecks.size());
		}
		schedule.onFetched("a", 4); // An older one: the published one is still missing
		schedule.onFetched("a", 5);
		schedule.onCheckFinished("a", now);
		assertTrue(schedule.update(now + CHECK_PERIOD - MINUTE).startChecks.isEmpty());
		assertEquals(1, schedule.update(now + CHECK_PERIOD).startChecks.size());
	}

	@Test public void testNewerHintRestartsTheRetries() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onIndexHint("a", 5, true);
		schedule.add("a", START, false);
		schedule.update(START);
		schedule.onFetched("a", 5);
		schedule.onIndexHint("a", 6, true);
		schedule.onCheckFinished("a", START + MINUTE);
		assertEquals(1, schedule.update(START + MINUTE).startChecks.size()); // The new hint
		schedule.onCheckFinished("a", START + 2 * MINUTE);
		assertTrue(schedule.update(START + HOUR / 2).startChecks.isEmpty());
		assertEquals(1, schedule.update(START + HOUR + 2 * MINUTE).startChecks.size());
	}

	/** On a slow node the thousands of identities which never posted are always overdue: The authors must not wait for them. */
	@Test public void testMissingHintedListsGoBeforeOverdueChecks() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onIndexHint("author", 5, true);
		schedule.add("author", START, false);
		schedule.update(START);
		schedule.onCheckFinished("author", START);
		for(int i = 0; i < 100; i++)
			schedule.add("silent" + i, START, false);

		final Changes changes = schedule.update(START + HOUR);
		assertEquals(MAX_RUNNING_CHECKS, changes.startChecks.size());
		assertEquals("author", changes.startChecks.get(0));
	}

	@Test public void testHintWhichIsNotNew() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);
		schedule.onCheckFinished("a", START + MINUTE);
		assertNull(schedule.onIndexHint("a", 3, false));
		assertEquals(3, schedule.getIndexHint("a"));
		assertTrue(schedule.update(START + 2 * MINUTE).isEmpty());
	}

	@Test public void testHintOfSubscribedIdentity() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START - DAY, START);
		schedule.add("a", START, false);
		schedule.update(START);
		assertEquals(State.SUBSCRIBED, schedule.onIndexHint("a", 9, true));
		assertTrue(schedule.update(START + MINUTE).isEmpty());
	}

	@Test public void testRemoveForgetsHint() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onIndexHint("a", 9, true);
		schedule.add("a", START, false);
		schedule.remove("a");
		assertEquals(-1, schedule.getIndexHint("a"));
		schedule.add("a", START, true);
		assertTrue(schedule.update(START).isEmpty()); // The spread first check, not an urgent one
	}

	@Test public void testNegativeHintIsIgnored() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		assertNull(schedule.onIndexHint("a", -1, true));
		assertEquals(-1, schedule.getIndexHint("a"));
	}

	/**
	 * An index referenced by a reply causes one check from it, before the overdue ones, and changes neither the start index nor the time
	 * of the regular checks.
	 */
	@Test public void testReferencedIndexCausesOneExtraCheck() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		for(int i = 0; i < 10; i++)
			schedule.add("i" + i, START - CHECK_PERIOD, false); // Overdue for a whole period
		schedule.add("a", START + HOUR, false);
		assertNull(schedule.onReferencedIndex("unwanted", 50));

		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 50));
		Changes changes = schedule.update(START);
		assertEquals(MAX_RUNNING_CHECKS, changes.startChecks.size());
		assertEquals("a", changes.startChecks.get(0));
		assertEquals(50, schedule.getOneShotIndex("a"));
		assertEquals(-1, schedule.getIndexHint("a")); // The regular checks do not start from it
		assertEquals(-1, schedule.getOneShotIndex("i0"));

		schedule.onCheckFinished("a", START + MINUTE);
		assertEquals(State.WAITING, schedule.getState("a"));
		assertEquals(-1, schedule.getOneShotIndex("a"));
		for(int i = 0; i < 10; i++)
			schedule.remove("i" + i);
		assertTrue(schedule.update(START + HOUR - MINUTE).isEmpty());

		// The regular check is due when it was before, not one check period after the one-shot check
		changes = schedule.update(START + HOUR);
		assertEquals(1, changes.startChecks.size());
		assertEquals("a", changes.startChecks.get(0));
		assertEquals(-1, schedule.getOneShotIndex("a"));
	}

	/** A replier who references new indices all the time does not delay the regular checks. */
	@Test public void testReferencedIndicesDoNotDelayRegularChecks() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		long index = 1000;
		int oneShotChecks = 0;
		boolean regularCheck = false;
		for(long time = START; time <= START + HOUR; time += MINUTE) {
			schedule.onReferencedIndex("a", ++index);
			for(String id : schedule.update(time).startChecks) {
				if(schedule.getOneShotIndex(id) >= 0)
					++oneShotChecks;
				else {
					assertEquals(START + HOUR, time);
					regularCheck = true;
				}
				schedule.onCheckFinished(id, time);
			}
		}
		assertTrue(regularCheck);
		assertEquals(60, oneShotChecks);
	}

	@Test public void testReferencedIndexIsTriedOnce() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		schedule.onReferencedIndex("a", 50);
		schedule.update(START);
		schedule.onCheckFinished("a", START + MINUTE);

		assertNull(schedule.onReferencedIndex("a", 50));
		assertTrue(schedule.update(START + 2 * MINUTE).isEmpty());

		// Another index is tried, also a lower one: a liar must not hide the real index behind a higher one
		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 20));
		assertEquals("a", schedule.update(START + 3 * MINUTE).startChecks.get(0));
		assertEquals(20, schedule.getOneShotIndex("a"));
	}

	@Test public void testOnlyTheHighestReferencedIndexIsPending() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 50));
		assertNull(schedule.onReferencedIndex("a", 40));
		assertNull(schedule.onReferencedIndex("a", 50));
		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 60));

		assertEquals(1, schedule.update(START).startChecks.size());
		assertEquals(60, schedule.getOneShotIndex("a"));
		schedule.onCheckFinished("a", START + MINUTE);
		assertTrue(schedule.update(START + 2 * MINUTE).isEmpty()); // 40 and 50 were dropped
	}

	/** The checks start from the index which the identity published in WoT: A referenced index which is not higher is useless. */
	@Test public void testReferencedIndexNotAboveHintIsIgnored() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onIndexHint("a", 70, false);
		schedule.add("a", START + HOUR, false);
		assertNull(schedule.onReferencedIndex("a", 70));
		assertNull(schedule.onReferencedIndex("a", -1));
		assertTrue(schedule.update(START).isEmpty());
		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 71));
	}

	/** A reference during the regular check makes the next check the one-shot check, then the regular checks go on as before. */
	@Test public void testReferencedIndexDuringCheck() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START, false);
		schedule.update(START);
		assertEquals(State.CHECKING, schedule.onReferencedIndex("a", 50));
		schedule.onCheckFinished("a", START + MINUTE);

		assertEquals("a", schedule.update(START + 2 * MINUTE).startChecks.get(0));
		assertEquals(50, schedule.getOneShotIndex("a"));
		schedule.onCheckFinished("a", START + 3 * MINUTE);

		assertTrue(schedule.update(START + MINUTE + CHECK_PERIOD - 1).isEmpty());
		assertEquals(1, schedule.update(START + MINUTE + CHECK_PERIOD).startChecks.size());
		assertEquals(-1, schedule.getOneShotIndex("a"));
	}

	/** A one-shot check does not use up the urgency of a new hint: The check from the hint follows at once. */
	@Test public void testReferencedIndexAndNewHint() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		schedule.onReferencedIndex("a", 50);
		schedule.onIndexHint("a", 30, true);
		schedule.update(START);
		assertEquals(50, schedule.getOneShotIndex("a"));
		schedule.onCheckFinished("a", START + MINUTE);

		assertEquals("a", schedule.update(START + 2 * MINUTE).startChecks.get(0));
		assertEquals(-1, schedule.getOneShotIndex("a"));
		schedule.onCheckFinished("a", START + 3 * MINUTE);
		assertTrue(schedule.update(START + 4 * MINUTE).isEmpty());
	}

	/** A subscribed identity is not checked: The caller only hints the edition to its subscription, once per index. */
	@Test public void testReferencedIndexOfSubscribedIdentity() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.onPosted("a", START - DAY, START);
		schedule.add("a", START, false);
		schedule.update(START);
		assertEquals(State.SUBSCRIBED, schedule.onReferencedIndex("a", 50));
		assertNull(schedule.onReferencedIndex("a", 50));
		assertTrue(schedule.update(START + MINUTE).isEmpty());
		assertEquals(-1, schedule.getIndexHint("a"));
	}

	/** An identity which becomes active is subscribed, its pending one-shot check is dropped. */
	@Test public void testSubscriptionDropsPendingReferencedIndex() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		schedule.onReferencedIndex("a", 50);
		schedule.onPosted("a", START, START);
		final Changes changes = schedule.update(START);
		assertEquals(1, changes.subscribe.size());
		assertTrue(changes.startChecks.isEmpty());

		assertEquals(1, schedule.update(START + ACTIVE_PERIOD + MINUTE).unsubscribe.size());
		assertTrue(schedule.update(START + ACTIVE_PERIOD + 2 * MINUTE).isEmpty());
	}

	@Test public void testRemoveForgetsReferencedIndices() {
		final MessageListSubscriptionSchedule schedule = newSchedule();
		schedule.add("a", START + HOUR, false);
		schedule.onReferencedIndex("a", 50);
		schedule.update(START);
		schedule.onReferencedIndex("a", 60);
		schedule.remove("a");
		assertEquals(-1, schedule.getOneShotIndex("a"));

		schedule.add("a", START + HOUR, false);
		assertTrue(schedule.update(START + MINUTE).isEmpty());
		assertEquals(State.WAITING, schedule.onReferencedIndex("a", 50)); // Not tried anymore
	}

}
