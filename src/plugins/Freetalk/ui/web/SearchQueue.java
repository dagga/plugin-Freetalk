/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Runs the searches of the {@link SearchPage} one after the other. A search reads all messages, which takes some seconds if there are many:
 * Without a limit, somebody who loads the page again and again would start as many searches at once, because the node does not know that the
 * browser does not wait for the previous ones anymore.
 *
 * Who asks for something which is being searched already gets the result of the running search.
 */
final class SearchQueue<Result> {

	/** Too many searches are running. */
	@SuppressWarnings("serial")
	static final class BusyException extends Exception { }

	/** How many searches may wait. Each of them keeps a thread of the node. */
	static final int MAX_WAITING = 5;

	/** In ms. */
	private final long mMaxWaitingTime;

	/** Fair: The ones which wait get it in their order. */
	private final Semaphore mRunning = new Semaphore(1, true);

	/** The running ones and the ones which wait. */
	private final Map<String, FutureTask<Result>> mSearches = new HashMap<String, FutureTask<Result>>();

	SearchQueue(long maxWaitingTime) {
		mMaxWaitingTime = maxWaitingTime;
	}

	/**
	 * @param key Is equal for searches which have the same result.
	 * @param search Is called by this thread, or not at all if another one runs the same search.
	 * @throws BusyException If other searches did not finish in time.
	 */
	Result run(String key, Callable<Result> search) throws BusyException {
		final FutureTask<Result> newSearch = new FutureTask<Result>(() -> runAlone(search));
		final FutureTask<Result> sameSearch;
		synchronized(mSearches) {
			sameSearch = mSearches.putIfAbsent(key, newSearch);
		}
		if(sameSearch == null) {
			try {
				newSearch.run();
			} finally {
				synchronized(mSearches) {
					mSearches.remove(key);
				}
			}
		}

		try {
			return (sameSearch != null ? sameSearch : newSearch).get();
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusyException();
		} catch(ExecutionException e) {
			if(e.getCause() instanceof BusyException)
				throw (BusyException)e.getCause();
			throw new RuntimeException(e.getCause());
		}
	}

	private Result runAlone(Callable<Result> search) throws Exception {
		if(mRunning.getQueueLength() >= MAX_WAITING)
			throw new BusyException();
		try {
			if(!mRunning.tryAcquire(mMaxWaitingTime, TimeUnit.MILLISECONDS))
				throw new BusyException();
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BusyException();
		}
		try {
			return search.call();
		} finally {
			mRunning.release();
		}
	}

}
