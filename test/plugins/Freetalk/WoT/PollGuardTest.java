/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import org.junit.Test;

public final class PollGuardTest {

	@Test public void testSinglePoll() {
		final PollGuard guard = new PollGuard();
		assertTrue(guard.tryStart());
		assertFalse(guard.finish()); // Nobody asked for another poll
		assertTrue(guard.tryStart()); // The next one may start
		assertFalse(guard.finish());
	}

	@Test public void testPollAskedForWhileRunning() {
		final PollGuard guard = new PollGuard();
		assertTrue(guard.tryStart());
		assertFalse(guard.tryStart()); // Never two polls at a time
		assertFalse(guard.tryStart());
		assertTrue(guard.finish()); // The running one must poll again
		
		assertTrue(guard.tryStart());
		assertFalse(guard.finish()); // The request was consumed
	}

	@Test(expected = IllegalStateException.class) public void testFinishWithoutStart() {
		new PollGuard().finish();
	}

	@Test public void testConcurrentPolls() throws InterruptedException {
		final PollGuard guard = new PollGuard();
		final int[] running = new int[1];
		final boolean[] overlap = new boolean[1];
		final Thread[] threads = new Thread[8];
		for(int i = 0; i < threads.length; i++) {
			threads[i] = new Thread() {
				@Override public void run() {
					for(int j = 0; j < 10000; j++) {
						if(!guard.tryStart())
							continue;
						synchronized(running) {
							if(++running[0] > 1)
								overlap[0] = true;
						}
						synchronized(running) {
							--running[0];
						}
						guard.finish();
					}
				}
			};
			threads[i].start();
		}
		for(Thread thread : threads)
			thread.join();
		assertFalse(overlap[0]);
	}
}
