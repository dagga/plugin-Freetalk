/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Test;

import plugins.Freetalk.ui.web.SearchQueue.BusyException;

public final class SearchQueueTest {

	private static final long LONG_TIME = 60 * 1000;

	private final ExecutorService mThreads = Executors.newCachedThreadPool();
	private final AtomicInteger mRunning = new AtomicInteger();
	private final AtomicInteger mMaxRunning = new AtomicInteger();
	private final AtomicInteger mCount = new AtomicInteger();

	@After public void tearDown() {
		mThreads.shutdownNow();
	}

	/** @return A search which waits for the latch. */
	private Callable<String> search(String result, CountDownLatch started, CountDownLatch finish) {
		return () -> {
			mMaxRunning.accumulateAndGet(mRunning.incrementAndGet(), Math::max);
			mCount.incrementAndGet();
			started.countDown();
			finish.await();
			mRunning.decrementAndGet();
			return result;
		};
	}

	/** Somebody loads the page ten times. */
	@Test public void testSameSearchRunsOnce() throws Exception {
		final SearchQueue<String> queue = new SearchQueue<String>(LONG_TIME);
		final CountDownLatch started = new CountDownLatch(1);
		final CountDownLatch finish = new CountDownLatch(1);
		final List<Future<String>> results = new ArrayList<Future<String>>();
		final Callable<String> search = search("a", started, finish);
		results.add(mThreads.submit(() -> queue.run("a", search)));
		started.await();
		final CountDownLatch others = new CountDownLatch(9);
		for(int i = 0; i < 9; ++i) {
			results.add(mThreads.submit(() -> {
				others.countDown();
				return queue.run("a", () -> "a");
			}));
		}
		others.await();
		finish.countDown();
		for(Future<String> result : results)
			assertEquals("a", result.get(1, TimeUnit.MINUTES));
		assertEquals(1, mMaxRunning.get());

		assertEquals("Is searched again later", "b", queue.run("a", () -> "b"));
	}

	@Test public void testOneAtATime() throws Exception {
		final SearchQueue<String> queue = new SearchQueue<String>(LONG_TIME);
		final CountDownLatch finish = new CountDownLatch(0);
		final List<Future<String>> results = new ArrayList<Future<String>>();
		for(int i = 0; i < SearchQueue.MAX_WAITING; ++i) {
			final String key = Integer.toString(i);
			results.add(mThreads.submit(() -> queue.run(key, search(key, new CountDownLatch(1), finish))));
		}
		for(int i = 0; i < results.size(); ++i)
			assertEquals(Integer.toString(i), results.get(i).get(1, TimeUnit.MINUTES));
		assertEquals(1, mMaxRunning.get());
		assertEquals(results.size(), mCount.get());
	}

	@Test public void testBusy() throws Exception {
		final SearchQueue<String> queue = new SearchQueue<String>(10);
		final CountDownLatch started = new CountDownLatch(1);
		final CountDownLatch finish = new CountDownLatch(1);
		final Future<String> first = mThreads.submit(() -> queue.run("a", search("a", started, finish)));
		started.await();
		try {
			queue.run("b", () -> "b");
			fail();
		} catch(BusyException e) { }
		finish.countDown();
		assertEquals("a", first.get(1, TimeUnit.MINUTES));
		assertEquals("b", queue.run("b", () -> "b"));
	}

	@Test public void testTooManyWaiting() throws Exception {
		final SearchQueue<String> queue = new SearchQueue<String>(LONG_TIME);
		final CountDownLatch started = new CountDownLatch(1);
		final CountDownLatch finish = new CountDownLatch(1);
		mThreads.submit(() -> queue.run("first", search("", started, finish)));
		started.await();
		final AtomicInteger busy = new AtomicInteger();
		final CountDownLatch isBusy = new CountDownLatch(1);
		final List<Future<?>> others = new ArrayList<Future<?>>();
		for(int i = 0; i < 2 * SearchQueue.MAX_WAITING + 10; ++i) {
			final String key = Integer.toString(i);
			others.add(mThreads.submit(() -> {
				try {
					return queue.run(key, () -> "");
				} catch(BusyException e) {
					busy.incrementAndGet();
					isBusy.countDown();
					return null;
				}
			}));
		}
		isBusy.await(); // Without waiting for LONG_TIME
		finish.countDown();
		for(Future<?> other : others)
			other.get(1, TimeUnit.MINUTES);
	}

	/** A search which fails does not block the next ones. */
	@Test public void testFailure() throws Exception {
		final SearchQueue<String> queue = new SearchQueue<String>(LONG_TIME);
		final IllegalStateException failure = new IllegalStateException();
		try {
			queue.run("a", () -> { throw failure; });
			fail();
		} catch(RuntimeException e) {
			assertSame(failure, e.getCause());
		}
		assertEquals("a", queue.run("a", () -> "a"));
	}
}
