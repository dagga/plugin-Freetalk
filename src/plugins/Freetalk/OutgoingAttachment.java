/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.net.MalformedURLException;
import java.security.SecureRandom;

import freenet.client.InsertException.InsertExceptionMode;
import freenet.keys.FreenetURI;
import freenet.support.HexUtil;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.util.MimeType;
import plugins.Freetalk.util.MimeTypeParseException;

/**
 * An attachment of an {@link OwnMessage} which cannot be sent yet, because at least one of its files is not inserted. When all are inserted, the
 * message gets normal {@link Attachment}s instead, see {@link OwnMessage#publishAttachments()}. So messages which are complete, and
 * those without attachments, do not have objects of this class.
 *
 * It is either a file whose content is in the {@link AttachmentFiles} until it is inserted, or a file which is in Freenet already.
 */
public final class OutgoingAttachment extends Persistent {

	/** For messages which the web interface sends. {@link Message#MAX_ATTACHMENTS_PER_MESSAGE} is the limit for received ones. */
	public static final int MAX_ATTACHMENTS = 10;

	/**
	 * The size of a file in bytes. The message is only sent when its files are inserted: 32 MiB are about 64 MiB with the redundancy of Freenet, which
	 * takes more than half an hour at 30 KiB/s. FProxy would accept up to 2 GiB per upload, but it stores an upload twice on the disk, to
	 * which our copy and the encoded blocks are added. All of them are on the disk, not in memory.
	 */
	public static final long MAX_FILE_SIZE = 32 * 1024 * 1024;

	/** The size of all files of a message which must be inserted, in bytes. A form with all of them is one upload for FProxy. */
	public static final long MAX_SIZE_OF_ALL_FILES = 64 * 1024 * 1024;

	/** In characters. File systems allow 255 bytes, of which a character can need up to 4. */
	private static final int MAX_FILENAME_LENGTH = 60;

	private static final int MAX_EXTENSION_LENGTH = 10;

	/** The value of {@link #mError} if the file was deleted or changed by something else. The other values are names of {@link InsertExceptionMode}. */
	private static final String FILE_IS_MISSING = "FILE_IS_MISSING";

	/** See {@link #getMessage()}. */
	private OwnMessage mMessage;

	/** The index in the list of the attachments of the message. */
	private int mPosition;

	/** Null if the file was in Freenet already. */
	private String mStoredFile;

	/** The name which is published, see {@link #cleanFilename(String)}. */
	private String mFilename;

	private String mMIMEType;

	/** In bytes. -1 if unknown, which is only possible for a file which was in Freenet already. */
	private long mSize;

	/**
	 * The key for the encryption, in hexadecimal. It is random: With the normal one, which is derived from the content, everybody who has the same
	 * file could recognise its insert. It is stored, so after a restart the file is inserted with the same URI again, not twice.
	 */
	private String mCryptoKey;

	/** Null until the file is inserted. Actually is a {@link FreenetURI} - stored as String, a type which the database supports. */
	private String mFreenetURI;

	/** Why the last insert failed. Null if none failed. */
	private String mError;

	/** Only for the database, which sets the fields. */
	private OutgoingAttachment() { }

	/**
	 * A file which must be inserted.
	 *
	 * @param storedFile See {@link AttachmentFiles#store(java.io.InputStream, long)}.
	 * @param filename Will be published. Can be what the browser sent, {@link #cleanFilename(String)} is applied to it.
	 * @param size In bytes.
	 */
	public OutgoingAttachment(String storedFile, String filename, MimeType mimeType, long size) {
		this(storedFile, filename, mimeType, size, createCryptoKey(), null);
	}

	/** A file which is in Freenet already. The parameters are the ones of {@link Attachment}. */
	public OutgoingAttachment(FreenetURI uri, MimeType mimeType, long size) {
		this(null, uri.getPreferredFilename(), mimeType, size, null, uri);
	}

	/** For a message which is created again after the database was lost, see {@link plugins.Freetalk.WoT.WoTUserData}. */
	public OutgoingAttachment(String storedFile, String filename, MimeType mimeType, long size, byte[] cryptoKey, FreenetURI uri) {
		if(storedFile == null && uri == null)
			throw new IllegalArgumentException("Neither a file nor an URI");
		if(storedFile != null && !AttachmentFiles.isValidName(storedFile))
			throw new IllegalArgumentException("Not a name of a stored file: " + storedFile);
		if(uri == null && cryptoKey == null)
			throw new IllegalArgumentException("No key for the encryption");
		if(size < -1 || (size == -1 && uri == null))
			throw new IllegalArgumentException("Illegal size: " + size);

		mStoredFile = storedFile;
		mFilename = cleanFilename(filename);
		mMIMEType = mimeType.toString();
		mSize = size;
		mCryptoKey = cryptoKey != null ? HexUtil.bytesToHex(cryptoKey) : null;
		mFreenetURI = uri != null ? uri.toString() : null;
	}

	private static byte[] createCryptoKey() {
		final byte[] result = new byte[32];
		new SecureRandom().nextBytes(result);
		return result;
	}

	/**
	 * Makes a name which can be published out of the one which the browser sent, or which the user entered: Some browsers send the whole path. It would
	 * tell others the name of the user and the directories.
	 *
	 * Also removes invisible characters, some of which could make "gpj.exe" look like "exe.jpg".
	 *
	 * Characters which need two chars in Java, such as emojis, become "_": FProxy replaces each of them by "??" when it reads the address of a
	 * link, so nobody could open the file.
	 *
	 * @return Never empty.
	 */
	public static String cleanFilename(String filename) {
		final String withoutPath = filename.substring(Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\')) + 1);
		final StringBuilder name = new StringBuilder();
		withoutPath.codePoints().filter(OutgoingAttachment::isVisible)
			.forEach(c -> name.append(Character.isBmpCodePoint(c) ? (char)c : '_'));
		final String visible = name.toString().trim();
		if(visible.matches("\\.*")) // "." and ".." are directories
			return "file";

		final int length = visible.codePointCount(0, visible.length());
		if(length <= MAX_FILENAME_LENGTH)
			return visible;
		final int dot = visible.lastIndexOf('.');
		final String extension = dot > 0 && visible.length() - dot <= MAX_EXTENSION_LENGTH ? visible.substring(dot) : "";
		return visible.substring(0, visible.offsetByCodePoints(0, MAX_FILENAME_LENGTH - extension.length())) + extension;
	}

	private static boolean isVisible(int character) {
		switch(Character.getType(character)) {
			case Character.CONTROL:
			case Character.FORMAT:
			case Character.LINE_SEPARATOR:
			case Character.PARAGRAPH_SEPARATOR:
			case Character.PRIVATE_USE:
			case Character.SURROGATE:
			case Character.UNASSIGNED:
				return false;
			default:
				return true;
		}
	}

	/** It is used before it is stored, too: The form for new messages shows it. */
	private void activate() {
		if(mDB != null)
			checkedActivate(1);
	}

	@Override public void databaseIntegrityTest() throws Exception {
		activate();

		if(mMessage == null)
			throw new NullPointerException("mMessage==null");

		if(mMessage.wasInserted())
			throw new IllegalStateException("The message was sent without its attachments: " + mMessage);

		if(mStoredFile == null && mFreenetURI == null)
			throw new NullPointerException("mStoredFile==null and mFreenetURI==null");

		if(mFilename == null)
			throw new NullPointerException("mFilename==null");

		if(mFreenetURI != null)
			new FreenetURI(mFreenetURI); // Throws MalformedURLException if invalid.
		else if(getCryptoKey().length != 32)
			throw new IllegalStateException("mCryptoKey has the wrong length");

		new MimeType(mMIMEType); // Throws MimeTypeParseException if invalid.
	}

	/** Must be called before the attachment is stored. */
	public void setMessage(OwnMessage message, int position) {
		mMessage = message;
		mPosition = position;
	}

	/** @return Null if version 0.5 or older, which does not know this class, deleted the message. */
	public OwnMessage getMessage() {
		activate();
		if(mMessage != null)
			mMessage.initializeTransient(mFreetalk);
		return mMessage;
	}

	public int getPosition() {
		activate();
		return mPosition;
	}

	/** @return The name for {@link AttachmentFiles}. Null if the file was in Freenet already when it was attached. */
	public String getStoredFile() {
		activate();
		return mStoredFile;
	}

	public String getFilename() {
		activate();
		return mFilename;
	}

	public MimeType getMIMEType() {
		activate();
		try {
			return new MimeType(mMIMEType);
		} catch(MimeTypeParseException e) {
			throw new RuntimeException(e);
		}
	}

	/** @return In bytes, -1 if unknown. */
	public long getSize() {
		activate();
		return mSize;
	}

	/** @return The key with which the file has to be encrypted. Null if it was in Freenet already when it was attached. */
	public byte[] getCryptoKey() {
		activate();
		return mCryptoKey != null ? HexUtil.hexToBytes(mCryptoKey) : null;
	}

	public boolean wasInserted() {
		activate();
		return mFreenetURI != null;
	}

	/** @return Null if the file is not inserted yet. */
	public FreenetURI getURI() {
		activate();
		try {
			return mFreenetURI != null ? new FreenetURI(mFreenetURI) : null;
		} catch(MalformedURLException e) {
			throw new RuntimeException(e);
		}
	}

	/** @return What others get with the message. The file must be inserted. */
	public Attachment toAttachment() {
		return new Attachment(getURI(), getMIMEType(), getSize());
	}

	/** Must be stored afterwards. */
	public void markAsInserted(FreenetURI uri) {
		activate();
		if(!uri.isCHK())
			throw new IllegalArgumentException("Not a CHK: " + uri);
		mFreenetURI = uri.toString();
		mError = null;
	}

	/** @return True if something else deleted or changed the file before it was inserted: The message cannot be sent, the user has to delete it. */
	public boolean isFileMissing() {
		activate();
		return FILE_IS_MISSING.equals(mError);
	}

	/** Must be stored afterwards. */
	public void setFileMissing(boolean isMissing) {
		activate();
		mError = isMissing ? FILE_IS_MISSING : null;
	}

	/** @return Why the last insert failed. Null if it did not fail. */
	public InsertExceptionMode getInsertError() {
		activate();
		if(mError == null || mError.equals(FILE_IS_MISSING))
			return null;
		try {
			return InsertExceptionMode.valueOf(mError);
		} catch(IllegalArgumentException e) { // Of another version of the node
			return InsertExceptionMode.INTERNAL_ERROR;
		}
	}

	/** Must be stored afterwards. */
	public void setInsertError(InsertExceptionMode error) {
		activate();
		mError = error.name();
	}

	@Override public void storeWithoutCommit() {
		super.storeWithoutCommit();
	}

	/** Does not delete the file: This must be done after the commit. */
	@Override public void deleteWithoutCommit() {
		super.deleteWithoutCommit();
	}

	@Override public String toString() {
		return mDB != null ? "Attachment " + getPosition() + " of " + getMessage() : super.toString();
	}

}
