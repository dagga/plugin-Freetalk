/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

/**
 * Makes sure that only one poll of WoT runs at a time, see {@link WoTIdentityManager#run()}. A poll which is asked for while
 * another one runs does not run concurrently: The running one is told to poll again as soon as it is finished.
 *
 * Its lock is only held for a few instructions, during which no other lock is taken, so it can be used while holding any lock.
 */
final class PollGuard {

	/** True while a poll runs, between {@link #tryStart()} and {@link #finish()}. */
	private boolean mRunning = false;

	/** True if a poll was asked for while one was running. */
	private boolean mRequested = false;

	/**
	 * Starts a poll if none runs.
	 *
	 * @return True if the caller may poll now, it must then call {@link #finish()} when it is done. False if a poll runs already:
	 *     {@link #finish()} then tells the running one to poll again.
	 */
	synchronized boolean tryStart() {
		if(mRunning) {
			mRequested = true;
			return false;
		}
		mRunning = true;
		mRequested = false;
		return true;
	}

	/**
	 * Ends the poll started by {@link #tryStart()}.
	 *
	 * @return True if a poll was asked for while this one was running: The caller must poll again at once.
	 */
	synchronized boolean finish() {
		if(!mRunning)
			throw new IllegalStateException("No poll is running");
		mRunning = false;
		final boolean requested = mRequested;
		mRequested = false;
		return requested;
	}
}
