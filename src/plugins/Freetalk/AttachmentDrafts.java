/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import plugins.Freetalk.util.MimeType;

/**
 * The files which the user chose in a form for a new message, until the message is posted.
 *
 * Which files belong to a message is only in the form itself, which has the name of each stored file in a hidden field. So two tabs do not disturb
 * each other, and if the user goes back in the browser, what the page shows is what will be sent. This class knows to which own identity each file
 * belongs, so a changed form cannot get other files.
 *
 * This is only in memory: After a restart the forms have lost their files, {@link AttachmentFiles#deleteAllExcept(java.util.Set)} deletes them.
 */
public final class AttachmentDrafts {

	/** A form does not tell us when it is closed. The user may write a long message, or continue on the next evening. */
	static final long TIMEOUT = TimeUnit.HOURS.toNanos(48);

	private static final class Draft {
		private final String mOwnerID;
		private final String mFilename;
		private final MimeType mMIMEType;
		private final long mSize;
		private long mLastUse;
		/** The file belongs to a message, this only remains to be able to tell that. */
		private boolean mWasSent = false;

		private Draft(String ownerID, String filename, MimeType mimeType, long size) {
			mOwnerID = ownerID;
			mFilename = filename;
			mMIMEType = mimeType;
			mSize = size;
		}
	}

	private final AttachmentFiles mFiles;

	/** As {@link System#nanoTime()}. */
	private final LongSupplier mClock;

	/** Key = name of the stored file. */
	private final Map<String, Draft> mDrafts = new HashMap<String, Draft>();

	/** When the forms were sent. Key = ID of the form. */
	private final Map<String, Long> mSentForms = new HashMap<String, Long>();

	public AttachmentDrafts(AttachmentFiles files) {
		this(files, System::nanoTime);
	}

	AttachmentDrafts(AttachmentFiles files, LongSupplier clock) {
		mFiles = files;
		mClock = clock;
	}

	/**
	 * @param ownerID The {@link OwnIdentity} which will send it.
	 * @param storedFile See {@link AttachmentFiles#store(java.io.InputStream, long)}. It is deleted if no message with it is posted.
	 */
	public synchronized void add(String ownerID, String storedFile, String filename, MimeType mimeType, long size) {
		final Draft draft = new Draft(ownerID, filename, mimeType, size);
		draft.mLastUse = mClock.getAsLong();
		mDrafts.put(storedFile, draft);
	}

	/** @return Null if the owner has no such file, or if it was sent. */
	private Draft getDraft(String ownerID, String storedFile) {
		final Draft draft = mDrafts.get(storedFile);
		return draft != null && draft.mOwnerID.equals(ownerID) && !draft.mWasSent ? draft : null;
	}

	/**
	 * Must be called whenever a form with the file is received, so the file is kept longer.
	 *
	 * @param storedFile Can be anything, it comes from the form.
	 * @return A new object, which can be used to post a message. Null if the owner has no such file (anymore).
	 */
	public synchronized OutgoingAttachment get(String ownerID, String storedFile) {
		final Draft draft = getDraft(ownerID, storedFile);
		if(draft == null || mFiles.getSize(storedFile) != draft.mSize)
			return null;
		draft.mLastUse = mClock.getAsLong();
		return new OutgoingAttachment(storedFile, draft.mFilename, draft.mMIMEType, draft.mSize);
	}

	/** @return True if a message with the file was posted already: The user sent the form twice, or went back after it was sent. */
	public synchronized boolean wasSent(String ownerID, String storedFile) {
		final Draft draft = mDrafts.get(storedFile);
		return draft != null && draft.mOwnerID.equals(ownerID) && draft.mWasSent;
	}

	/** Deletes the file, because the user does not want to attach it anymore. */
	public synchronized void remove(String ownerID, String storedFile) {
		if(getDraft(ownerID, storedFile) != null) {
			mDrafts.remove(storedFile);
			mFiles.delete(storedFile);
		}
	}

	/**
	 * Must be called before a message with the files is posted. From now on they belong to the message.
	 *
	 * @return False if the owner does not have all of them, for example because another thread is posting them. Then nothing changes.
	 */
	public synchronized boolean take(String ownerID, Collection<String> storedFiles) {
		for(String storedFile : storedFiles) {
			if(getDraft(ownerID, storedFile) == null)
				return false;
		}
		for(String storedFile : storedFiles)
			mDrafts.get(storedFile).mWasSent = true;
		return true;
	}

	/** Must be called if posting the message failed after {@link #take(String, Collection)}, but only for files which do not belong to a message. */
	public synchronized void giveBack(Collection<String> storedFiles) {
		for(String storedFile : storedFiles) {
			final Draft draft = mDrafts.get(storedFile);
			if(draft != null)
				draft.mWasSent = false;
		}
	}

	/**
	 * Must be called before the message of a form is posted. If the user presses the button twice, or loads the next page again, the browser sends newly
	 * chosen files again: They are stored as other files, so only this prevents a second message.
	 *
	 * @param formID A random ID, each page with the form has another one.
	 * @return False if it was sent already.
	 */
	public synchronized boolean addSentForm(String formID) {
		return mSentForms.putIfAbsent(formID, mClock.getAsLong()) == null;
	}

	/** Must be called if posting the message failed after {@link #addSentForm(String)}. */
	public synchronized void removeSentForm(String formID) {
		mSentForms.remove(formID);
	}

	/** Must be called from time to time: Deletes the files of forms which the user seems to have closed. */
	public synchronized void deleteExpired() {
		final long now = mClock.getAsLong();
		for(Iterator<Map.Entry<String, Draft>> drafts = mDrafts.entrySet().iterator(); drafts.hasNext(); ) {
			final Map.Entry<String, Draft> draft = drafts.next();
			if(now - draft.getValue().mLastUse < TIMEOUT)
				continue;
			if(!draft.getValue().mWasSent)
				mFiles.delete(draft.getKey());
			drafts.remove();
		}
		mSentForms.values().removeIf(date -> now - date >= TIMEOUT);
	}
}
