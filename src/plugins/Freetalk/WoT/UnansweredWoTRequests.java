/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.HashMap;
import java.util.Iterator;

/**
 * The requests to which WoT did not reply in time while it stayed loaded. WoT does not cancel them: each one still waits in WoT,
 * usually for its global lock while it computes scores. While one of them has no reply, {@link WoTIdentityManager} sends no other
 * request to WoT, which would only wait there too, see {@link #isWaiting(long)}. Thread-safe.
 *
 * Freetalk sends its requests with {@code sendSynchronous()} and keeps the connection after a timeout: fred then passes the late reply
 * to {@link WoTIdentityManager#handlePluginFCPMessage}, which calls {@link #remove(String)}.
 */
final class UnansweredWoTRequests {

	private static final class Request {
		final String mMessage;
		final long mTimeoutTime;

		Request(final String message, final long timeoutTime) {
			mMessage = message;
			mTimeoutTime = timeoutTime;
		}
	}

	/** How long a request is waited for after it timed out, in milliseconds: In case its reply was lost. */
	private final long mMaxWait;

	/** Key = identifier of the FCP message. */
	private final HashMap<String, Request> mRequests = new HashMap<String, Request>();

	UnansweredWoTRequests(final long maxWaitMillis) {
		if(maxWaitMillis <= 0)
			throw new IllegalArgumentException();
		mMaxWait = maxWaitMillis;
	}

	/**
	 * @param identifier The identifier of the FCP message.
	 * @param message The "Message" field of the FCP message, for the logs.
	 * @param now The time at which the request timed out.
	 */
	synchronized void add(final String identifier, final String message, final long now) {
		if(identifier == null || message == null)
			throw new NullPointerException();
		mRequests.put(identifier, new Request(message, now));
	}

	/**
	 * Called when a reply arrives which was not passed to {@code sendSynchronous()}.
	 *
	 * @return The "Message" field of the request if it was waited for, else null.
	 */
	synchronized String remove(final String identifier) {
		final Request request = mRequests.remove(identifier);
		return request != null ? request.mMessage : null;
	}

	/**
	 * Drops the requests which timed out more than the maximal wait ago.
	 *
	 * @return True if WoT has not replied to a request yet: No other request should be sent.
	 */
	synchronized boolean isWaiting(final long now) {
		for(final Iterator<Request> i = mRequests.values().iterator(); i.hasNext(); ) {
			if(now - i.next().mTimeoutTime >= mMaxWait)
				i.remove();
		}
		return !mRequests.isEmpty();
	}

	/** @return The time at which the oldest request without reply timed out, or -1 if there is none. */
	synchronized long getOldestTimeoutTime() {
		long oldest = -1;
		for(final Request request : mRequests.values()) {
			if(oldest == -1 || request.mTimeoutTime < oldest)
				oldest = request.mTimeoutTime;
		}
		return oldest;
	}

	synchronized int size() {
		return mRequests.size();
	}

	/** Called when the connection is dropped or WoT is unloaded: The replies will never arrive. */
	synchronized void clear() {
		mRequests.clear();
	}

}
