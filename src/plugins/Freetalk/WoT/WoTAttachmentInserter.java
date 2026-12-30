/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static freenet.client.InsertException.InsertExceptionMode.CANCELLED;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import freenet.client.ClientMetadata;
import freenet.client.HighLevelSimpleClient;
import freenet.client.InsertException;
import freenet.client.InsertException.InsertExceptionMode;
import freenet.client.async.BaseClientPutter;
import freenet.client.async.ClientContext;
import freenet.client.async.ClientPutCallback;
import freenet.client.async.ClientPutter;
import freenet.keys.FreenetURI;
import freenet.node.Node;
import freenet.node.PrioRunnable;
import freenet.node.RequestClient;
import freenet.node.RequestStarter;
import freenet.support.Logger;
import freenet.support.TrivialTicker;
import freenet.support.api.Bucket;
import freenet.support.io.FileBucket;
import freenet.support.io.NativeThread;
import freenet.support.io.ResumeFailedException;
import plugins.Freetalk.AttachmentDrafts;
import plugins.Freetalk.AttachmentFiles;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnMessage;

/**
 * Inserts the files which are attached to messages, see {@link OutgoingAttachment}. When all files of a message are inserted, the
 * {@link WoTMessageInserter} sends the message. It does not touch messages which wait for a file, so they do not delay others.
 *
 * What must be inserted is only in the database: After a restart, the files whose insert was not finished are inserted from the beginning.
 *
 * Locks: This object must be locked before the {@link WoTMessageInserter} and the {@link WoTMessageManager}.
 */
public final class WoTAttachmentInserter implements PrioRunnable, ClientPutCallback {

	private static final long STARTUP_DELAY = Freetalk.FAST_DEBUG_MODE ? (10 * 1000) : (5 * 60 * 1000);

	/** Only needed for retries and for restored messages: {@link #onFilesToInsert()} is called when a message is posted. */
	private static final long PERIOD = Freetalk.FAST_DEBUG_MODE ? (2 * 60 * 1000) : (5 * 60 * 1000);

	/** The others have to wait. More than one, so a small file does not have to wait for a large one. */
	static final int MAX_PARALLEL_INSERTS = 3;

	/** Doubles after each failure. The node has already tried each block several times before it reports a failure. */
	static final long MINIMAL_RETRY_DELAY = 5 * 60 * 1000;

	static final long MAXIMAL_RETRY_DELAY = 60 * 60 * 1000;

	private static final String NAME = "Freetalk WoTAttachmentInserter";

	/** What is needed of the node, so unit tests can replace it. */
	interface Client {

		/** @return An insert which was not started yet. */
		BaseClientPutter create(File content, OutgoingAttachment attachment, ClientPutCallback callback);

		/** Can call {@link ClientPutCallback#onFailure(InsertException, BaseClientPutter)} before it returns. */
		void start(BaseClientPutter insert) throws InsertException;

		void cancel(BaseClientPutter insert);
	}

	private final WoTMessageManager mMessageManager;

	private final AttachmentFiles mFiles;

	private final AttachmentDrafts mDrafts;

	private final Client mClient;

	/** Gets the ID of a message when its last file was inserted. */
	private final Consumer<String> mMessageInserter;

	/** Null in unit tests. */
	private final TrivialTicker mTicker;

	private final Random mRandom;

	/** Value = {@link OutgoingAttachment#getStoredFile()}. */
	private final Map<BaseClientPutter, String> mInserts = new HashMap<BaseClientPutter, String>();

	/** Key = {@link OutgoingAttachment#getStoredFile()}. */
	private final Map<String, Failures> mFailures = new HashMap<String, Failures>();

	/** False until the startup delay is over, see {@link #onFilesToInsert()}. */
	private volatile boolean mIsStartupDelayOver = false;

	private boolean mIsTerminated = false;

	private static final class Failures {
		private int mCount = 0;

		/** As {@link System#nanoTime()}. */
		private long mNextTry;

		/** Trying again would not help. The user may repair the reason, for example a full disk, so it is tried again after a restart. */
		private boolean mIsFatal = false;
	}

	public WoTAttachmentInserter(Freetalk freetalk, Node node, HighLevelSimpleClient client, WoTMessageInserter messageInserter) {
		this(freetalk, new NodeClient(node.clientCore.clientContext, client), messageInserter::insertSoon, new TrivialTicker(node.executor),
			node.fastWeakRandom);
	}

	WoTAttachmentInserter(Freetalk freetalk, Client client, Consumer<String> messageInserter, TrivialTicker ticker, Random random) {
		mMessageManager = freetalk.getMessageManager();
		mFiles = freetalk.getAttachmentFiles();
		mDrafts = freetalk.getAttachmentDrafts();
		mClient = client;
		mMessageInserter = messageInserter;
		mTicker = ticker;
		mRandom = random;
	}

	private static final class NodeClient implements Client {
		private final ClientContext mContext;
		private final HighLevelSimpleClient mClient;

		NodeClient(ClientContext context, HighLevelSimpleClient client) {
			mContext = context;
			mClient = client;
		}

		/** Not with the {@link HighLevelSimpleClient}: It cannot encrypt with a random key, see {@link OutgoingAttachment#getCryptoKey()}. */
		@Override public BaseClientPutter create(File content, OutgoingAttachment attachment, ClientPutCallback callback) {
			// The node must not delete the file, neither at the end of the insert nor if it exits
			final FileBucket data = new FileBucket(content, true, false, false, false);
			// Messages have a higher priority: They are small, and somebody waits for them
			return new ClientPutter(callback, data, FreenetURI.EMPTY_CHK_URI, new ClientMetadata(attachment.getMIMEType().toString()),
				mClient.getInsertContext(true), RequestStarter.IMMEDIATE_SPLITFILE_PRIORITY_CLASS, false, attachment.getFilename(), false, mContext,
				attachment.getCryptoKey(), -1);
		}

		@Override public void start(BaseClientPutter insert) throws InsertException {
			((ClientPutter)insert).start(mContext);
		}

		@Override public void cancel(BaseClientPutter insert) {
			insert.cancel(mContext);
		}
	}

	public void start() {
		mMessageManager.setFilesToInsertListener(this::onFilesToInsert);
		mTicker.queueTimedJob(this, NAME, STARTUP_DELAY/2 + mRandom.nextInt((int)STARTUP_DELAY), false, true);
	}

	/** Cancels the inserts. They start again when Freetalk is loaded the next time. */
	public void terminate() {
		mTicker.shutdown();
		terminateInserts();
	}

	synchronized void terminateInserts() {
		mIsTerminated = true;
		cancel(new HashSet<String>(mInserts.values()));
	}

	@Override public int getPriority() {
		return NativeThread.NORM_PRIORITY;
	}

	@Override public RequestClient getRequestClient() {
		return mMessageManager.mRequestClient;
	}

	@Override public void run() {
		mIsStartupDelayOver = true;
		try {
			insertFiles();
			mDrafts.deleteExpired(); // Nothing to insert, but this runs from time to time
		} catch(RuntimeException e) {
			Logger.error(this, "Inserting files failed, trying again later", e);
		} finally {
			mTicker.queueTimedJob(this, NAME, PERIOD/2 + mRandom.nextInt((int)PERIOD), false, true);
		}
	}

	/**
	 * Inserts the files of a message which was just posted, instead of waiting for the next periodic check. Does not wait for anything, another
	 * thread does it. Before the end of the startup delay this does nothing: The files are inserted then.
	 */
	void onFilesToInsert() {
		if(mIsStartupDelayOver)
			mTicker.rescheduleTimedJob(this, NAME, 0);
	}

	/** Starts inserts until {@link #MAX_PARALLEL_INSERTS} are running. */
	synchronized void insertFiles() {
		if(mIsTerminated)
			return;

		final List<OutgoingAttachment> attachments = mMessageManager.getAttachmentsToInsert();
		final Set<String> neededFiles = new HashSet<String>();
		for(OutgoingAttachment attachment : attachments)
			neededFiles.add(attachment.getStoredFile());
		// If the identity of the author was deleted, nobody called abortInserts()
		final Set<String> obsoleteFiles = new HashSet<String>(mInserts.values());
		obsoleteFiles.removeAll(neededFiles);
		cancel(obsoleteFiles);
		mFailures.keySet().retainAll(neededFiles);

		for(OutgoingAttachment attachment : attachments) {
			if(mInserts.size() >= MAX_PARALLEL_INSERTS)
				break;
			final String file = attachment.getStoredFile();
			final Failures failures = mFailures.get(file);
			if(mInserts.containsValue(file) || (failures != null && (failures.mIsFatal || failures.mNextTry - System.nanoTime() > 0)))
				continue;
			if(mFiles.getSize(file) != attachment.getSize())
				mMessageManager.onAttachedFileMissing(file);
			else
				insert(attachment);
		}
	}

	private void insert(OutgoingAttachment attachment) {
		final BaseClientPutter insert = mClient.create(mFiles.getFile(attachment.getStoredFile()), attachment, this);
		mInserts.put(insert, attachment.getStoredFile()); // Before the start, because that can call onFailure()
		try {
			mClient.start(insert);
			Logger.normal(this, "Started insert of an attached file, size: " + attachment.getSize());
		} catch(InsertException e) {
			onFailure(e, insert);
		} catch(RuntimeException e) {
			onFailure(new InsertException(InsertExceptionMode.INTERNAL_ERROR, e, null), insert);
		}
	}

	/**
	 * Must be called before a message is deleted. To prevent that the inserts start again before that, the caller must hold the lock of this object
	 * until the message is deleted.
	 */
	public synchronized void abortInserts(OwnMessage message) {
		final Set<String> files = new HashSet<String>();
		for(OutgoingAttachment attachment : message.getOutgoingAttachments())
			files.add(attachment.getStoredFile());
		cancel(files);
	}

	private void cancel(Set<String> files) {
		for(Map.Entry<BaseClientPutter, String> insert : new HashMap<BaseClientPutter, String>(mInserts).entrySet()) {
			if(files.contains(insert.getValue())) {
				mInserts.remove(insert.getKey()); // So onFailure(), which this calls, ignores it
				mClient.cancel(insert.getKey());
			}
		}
	}

	@Override public synchronized void onSuccess(BaseClientPutter insert) {
		final String file = mInserts.remove(insert);
		if(file == null) // Was cancelled at the same time
			return;

		try {
			final String completeMessage = mMessageManager.onAttachedFileInserted(file, insert.getURI());
			mFailures.remove(file);
			if(completeMessage != null)
				mMessageInserter.accept(completeMessage);
		} catch(RuntimeException e) {
			Logger.error(this, "Cannot store that a file was inserted, inserting it again later", e);
			addFailure(file, false);
		}
		startNextInsert();
	}

	@Override public synchronized void onFailure(InsertException e, BaseClientPutter insert) {
		final String file = mInserts.remove(insert);
		if(file == null) // Was cancelled
			return;

		final boolean isFatal = e.isFatal() && e.getMode() != CANCELLED; // Not cancelled by us: Maybe the node is shutting down
		Logger.error(this, "Insert of an attached file failed, " + (isFatal ? "not trying again before the next start" : "trying again later"), e);
		addFailure(file, isFatal);
		if(e.getMode() != CANCELLED) {
			try {
				mMessageManager.onAttachedFileInsertFailed(file, e.getMode());
			} catch(RuntimeException e2) {
				Logger.error(this, "Cannot store the reason", e2);
			}
		}
		startNextInsert();
	}

	private void addFailure(String file, boolean isFatal) {
		final Failures failures = mFailures.computeIfAbsent(file, key -> new Failures());
		failures.mNextTry = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(getRetryDelay(failures.mCount++));
		failures.mIsFatal = isFatal;
	}

	/** @param failures How often the insert failed before the last time. */
	static long getRetryDelay(int failures) {
		return Math.min(MAXIMAL_RETRY_DELAY, MINIMAL_RETRY_DELAY << Math.min(failures, 10));
	}

	/** In another thread: This is called by the threads of the node. */
	private void startNextInsert() {
		if(mTicker != null) // Null in unit tests
			mTicker.rescheduleTimedJob(this, NAME, 0);
	}


	/* Not needed */

	@Override public void onGeneratedURI(FreenetURI uri, BaseClientPutter state) { }

	@Override public void onGeneratedMetadata(Bucket metadata, BaseClientPutter state) {
		metadata.free();
		throw new UnsupportedOperationException();
	}

	@Override public void onFetchable(BaseClientPutter state) { }

	@Override public void onResume(ClientContext context) throws ResumeFailedException {
		throw new ResumeFailedException("This class does not create persistent requests!");
	}

}
