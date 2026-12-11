/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;

import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;

import freenet.clients.fcp.FCPPluginMessage;
import freenet.support.Logger;
import freenet.support.SimpleFieldSet;

/**
 * The requests which {@link WoTIdentityManager} sent to WoT with the asynchronous {@code FCPPluginConnection.send()} and whose reply
 * has not arrived yet. fred passes the replies to {@link WoTIdentityManager#handlePluginFCPMessage}, which calls
 * {@link #onReply(FCPPluginMessage, long)}: the reply is matched with its request by the identifier of the message, checked, and
 * passed to the {@link Request#getResult() result} of the request. Thread-safe. No callback is called while holding the lock of this
 * object.
 *
 * WoT handles each request in a thread of fred, which waits for the global lock of WoT for most messages: while WoT computes scores,
 * for up to an hour, each request sent meanwhile keeps a thread waiting. So WoT is {@link #isBusy(long) busy} while a request has
 * waited for more than the busy delay and WoT did not reply to any request which needs its lock during the busy delay:
 * {@link WoTIdentityManager} then sends no other request except the ones which keep the connection and this object working, and the
 * {@link Listener} is told when WoT replies again. A WoT which is slow but keeps replying, for example while it imports its whole
 * graph again and answers each request after several seconds, is not busy: Freetalk sends several chains of requests, each one when
 * WoT replied to the previous one, and a request which only waits for its turn must not make the next request of the other chains
 * fail.
 *
 * WoT replies to every request, also with an error: a reply is only lost if WoT or fred has a bug. A lost reply must not stop the
 * requests to WoT: a request is considered lost, and failed with a {@link WoTDisconnectedException}, when WoT replied to a request sent
 * after it, then did not reply to it for the lost delay. A request sent later is answered first only if WoT does not wait for its
 * lock or if the lock is not fair: the one sent before then gets it within seconds. {@code Ping} and {@code GetIntroductionPuzzle},
 * which WoT answers without its lock, neither keep WoT busy nor make a request lost.
 */
final class PendingWoTRequests {

	/** Called without holding the lock of the {@link PendingWoTRequests}. */
	interface Listener {
		/** WoT was {@link PendingWoTRequests#isBusy(long) busy} and is not anymore: it replied again, or the requests were found lost. */
		void onWoTAvailable();
	}

	/** A request sent to WoT. */
	static final class Request {
		final String mIdentifier;
		/** The "Message" field of the request. */
		final String mMessage;
		final String mExpectedReply;
		final long mSequenceNumber;
		final long mSendTime;
		/** False for the messages which WoT answers without waiting for its lock, see {@link #needsWoTLock(String)}. */
		final boolean mNeedsWoTLock;
		/** When WoT replied to a request which was sent after this one and needs the lock of WoT, -1 if it did not yet. */
		private long mLaterReplyTime = -1;
		private final CompletableFuture<SimpleFieldSet> mResult = new CompletableFuture<SimpleFieldSet>();

		Request(final String identifier, final String message, final String expectedReply, final long sequenceNumber,
				final long sendTime) {
			if(identifier == null || message == null || expectedReply == null)
				throw new NullPointerException();
			mIdentifier = identifier;
			mMessage = message;
			mExpectedReply = expectedReply;
			mSequenceNumber = sequenceNumber;
			mSendTime = sendTime;
			mNeedsWoTLock = needsWoTLock(message);
		}

		/**
		 * Whether WoT takes its lock, the one of the WebOfTrust object, to answer the message: It does for all messages which
		 * Freetalk sends, through synchronized methods of WebOfTrust, its IntroductionClient or synchronized(mWoT) in its
		 * FCPInterface, except these:
		 * - {@code Ping}: FCPInterface.handlePing() replies at once.
		 * - {@code GetIntroductionPuzzle}: FCPInterface.handleGetIntroductionPuzzle() only synchronizes on the IntroductionPuzzleStore
		 *   (WoT 0.4.5), so WoT answers it while it computes scores.
		 * A reply to one of them does not tell that WoT got its lock: It must not make the older requests lost.
		 */
		static boolean needsWoTLock(final String message) {
			return !message.equals("Ping") && !message.equals("GetIntroductionPuzzle");
		}

		/**
		 * The params of the reply, or the failure: {@link NoSuchIdentityException} if WoT does not know an identity of the request,
		 * {@link WoTDisconnectedException} if the connection was dropped or the reply was lost, another {@link Exception} if WoT
		 * replied with an error or not with the expected message.
		 * The callbacks added to it are called in the thread which completes it, without holding the lock of the
		 * {@link PendingWoTRequests}, or at once if it is complete.
		 */
		CompletableFuture<SimpleFieldSet> getResult() {
			return mResult;
		}

		@Override public String toString() {
			return mMessage + " (" + mIdentifier + ")";
		}
	}

	/** After how long a request without reply makes WoT {@link #isBusy(long) busy}, in milliseconds. */
	private final long mBusyDelay;

	/** How long a request is waited for after WoT replied to one sent after it, in milliseconds, see {@link PendingWoTRequests}. */
	private final long mLostDelay;

	private final Listener mListener;

	/** Key = {@link Request#mIdentifier}. */
	private final HashMap<String, Request> mRequests = new HashMap<String, Request>();

	private long mNextSequenceNumber = 0;

	/** When WoT last replied to a request which needs its lock, -1 if it did not yet. See {@link #isBusy(long)}. */
	private long mLastLockReplyTime = -1;

	PendingWoTRequests(final long busyDelayMillis, final long lostDelayMillis, final Listener listener) {
		if(busyDelayMillis <= 0 || lostDelayMillis <= 0)
			throw new IllegalArgumentException();
		if(listener == null)
			throw new NullPointerException();
		mBusyDelay = busyDelayMillis;
		mLostDelay = lostDelayMillis;
		mListener = listener;
	}

	/**
	 * Adds a request which is about to be sent. Must be called before sending it, since the reply may arrive before
	 * {@code send()} returns. If sending fails, call {@link #onSendFailed(Request, Exception)}.
	 *
	 * @param message The message which will be sent, see {@link FCPPluginMessage#construct(SimpleFieldSet, freenet.support.api.Bucket)}.
	 * @param expectedReply The "Message" field of the reply which WoT sends if the request succeeds.
	 */
	synchronized Request add(final FCPPluginMessage message, final String expectedReply, final long now) {
		final Request request = new Request(message.identifier, message.params.get("Message"), expectedReply, mNextSequenceNumber++,
			now);
		if(mRequests.containsKey(request.mIdentifier))
			throw new IllegalArgumentException("Sent twice: " + request);
		mRequests.put(request.mIdentifier, request);
		return request;
	}

	/** Removes the request which could not be sent and fails it with the given exception. */
	void onSendFailed(final Request request, final Exception failure) {
		synchronized(this) {
			mRequests.remove(request.mIdentifier);
		}
		request.mResult.completeExceptionally(failure);
	}

	/**
	 * Passes the reply to its request, see {@link Request#getResult()}, and calls the {@link Listener} if WoT is not busy anymore.
	 *
	 * @return The request, or null if the message is no reply to a request of this object: a reply to a request which was failed
	 *     meanwhile, for example because the connection was replaced, or a message which WoT sent on its own.
	 */
	Request onReply(final FCPPluginMessage reply, final long now) {
		if(!reply.isReplyMessage())
			return null;

		final Request request;
		final boolean available;
		synchronized(this) {
			if(!mRequests.containsKey(reply.identifier))
				return null;
			final boolean wasBusy = computeBusy(now);
			request = mRequests.remove(reply.identifier);
			if(request.mNeedsWoTLock) {
				mLastLockReplyTime = now; // WoT got its lock: it is not busy, see isBusy()
				for(final Request older : mRequests.values()) {
					if(older.mSequenceNumber < request.mSequenceNumber && older.mLaterReplyTime == -1)
						older.mLaterReplyTime = now;
				}
			}
			available = wasBusy && !computeBusy(now);
		}

		if(now - request.mSendTime >= mBusyDelay)
			Logger.warning(this, "WoT replied after " + (now - request.mSendTime) / 1000 + " s to " + request);

		try {
			request.mResult.complete(parseReply(request, reply));
		} catch(Exception e) {
			request.mResult.completeExceptionally(e);
		}

		if(available)
			mListener.onWoTAvailable();
		return request;
	}

	/**
	 * Checks the reply of WoT.
	 *
	 * @return The params of the reply if it is the expected one.
	 * @throws NoSuchIdentityException If WoT does not know an identity of the request.
	 * @throws Exception If WoT replied with an error or not with the expected message.
	 */
	static SimpleFieldSet parseReply(final Request request, final FCPPluginMessage reply) throws Exception {
		// fred sends a reply without params if the message handler of WoT threw.
		if(reply.params == null)
			throw new Exception("FCP message " + request.mMessage + " failed: " + reply.errorMessage);

		final String message = reply.params.get("Message");
		if("Error".equals(message)) {
			final String description = reply.params.get("Description");

			if(description != null && description.indexOf("UnknownIdentityException") >= 0)
				throw new NoSuchIdentityException(description);

			throw new Exception("FCP message " + reply.params.get("OriginalMessage") + " failed: " + description);
		}

		if(!request.mExpectedReply.equals(message))
			throw new Exception("FCP message " + request.mMessage + " received unexpected reply: " + message);

		return reply.params;
	}

	/**
	 * Fails the requests which are lost, see {@link PendingWoTRequests}, then tells whether WoT is busy. Calls the {@link Listener} if
	 * WoT is not busy anymore because requests were lost.
	 *
	 * @return True if a request which needs the lock of WoT has waited for more than the busy delay, and WoT did not reply to a request
	 *     which needs its lock during the busy delay: WoT is busy, usually computing scores, and a new request would only wait too.
	 */
	boolean isBusy(final long now) {
		final ArrayList<Request> lost = new ArrayList<Request>();
		final boolean busy;
		final boolean available;
		synchronized(this) {
			final boolean wasBusy = computeBusy(now);
			for(final Iterator<Request> i = mRequests.values().iterator(); i.hasNext(); ) {
				final Request request = i.next();
				if(request.mLaterReplyTime != -1 && now - request.mLaterReplyTime >= mLostDelay) {
					i.remove();
					lost.add(request);
				}
			}
			busy = computeBusy(now);
			available = wasBusy && !busy;
		}

		for(final Request request : lost) {
			Logger.error(this, "WoT replied to a later request " + (now - request.mLaterReplyTime) / 1000 + " s ago, but not to "
				+ request + " sent " + (now - request.mSendTime) / 1000 + " s ago: its reply was lost");
			request.mResult.completeExceptionally(new WoTDisconnectedException());
		}
		if(available)
			mListener.onWoTAvailable();
		return busy;
	}

	/** @see #isBusy(long) Must be called while holding the lock of this object. Does not fail the lost requests. */
	private boolean computeBusy(final long now) {
		if(mLastLockReplyTime != -1 && now - mLastLockReplyTime < mBusyDelay)
			return false; // Slow maybe, but alive: the waiting requests get the lock soon
		for(final Request request : mRequests.values()) {
			if(request.mNeedsWoTLock && now - request.mSendTime >= mBusyDelay)
				return true;
		}
		return false;
	}

	/** @return The request with the given identifier, null if it is not waiting for its reply. */
	synchronized Request get(final String identifier) {
		return mRequests.get(identifier);
	}

	/** @return The oldest request without reply which needs the lock of WoT, null if there is none. */
	synchronized Request getOldest() {
		Request oldest = null;
		for(final Request request : mRequests.values()) {
			if(request.mNeedsWoTLock && (oldest == null || request.mSequenceNumber < oldest.mSequenceNumber))
				oldest = request;
		}
		return oldest;
	}

	synchronized int size() {
		return mRequests.size();
	}

	/**
	 * Fails all requests with a {@link WoTDisconnectedException}: Called when the connection is dropped or WoT is unloaded, their
	 * replies will never arrive.
	 */
	void failAll() {
		final ArrayList<Request> failed;
		synchronized(this) {
			failed = new ArrayList<Request>(mRequests.values());
			mRequests.clear();
		}
		for(final Request request : failed)
			request.mResult.completeExceptionally(new WoTDisconnectedException());
	}

}
