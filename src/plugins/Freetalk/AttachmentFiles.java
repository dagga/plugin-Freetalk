/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;

import freenet.support.Logger;
import plugins.Freetalk.database.h2.H2Database;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.util.MimeType;

/**
 * The content of the files which the user attaches to messages, until they are inserted: See {@link OutgoingAttachment}. They are not in the
 * database, because large transactions are a risk there.
 *
 * Each file has a random name, so nothing which the user or a web browser chose is part of a path. The files only exist here if they are needed:
 * A file is stored before the message which refers to it, and deleted after the message does not refer to it anymore. If the node is killed
 * in between, a file without a message remains, which {@link #deleteAllExcept(Set)} removes at the next start.
 *
 * Does not need locking: A file is never changed after {@link #store(InputStream, long)} returned its name.
 */
public final class AttachmentFiles {

	private static final String DIRECTORY = "attachments";

	private final File mDirectory;

	/** @param freetalkDirectory The directory which contains the database. */
	public AttachmentFiles(File freetalkDirectory) {
		mDirectory = new File(freetalkDirectory, DIRECTORY);
	}

	/**
	 * Copies a file, which can take long: Do not call this while holding a lock, or in a transaction. The caller has to {@link #delete(String)} the
	 * file if it is not used for a message.
	 *
	 * @param maximalSize In bytes.
	 * @return The name for the other functions. The file is on the disk completely.
	 * @throws InvalidParameterException If the file is larger. Then nothing is stored.
	 */
	public String store(InputStream content, long maximalSize) throws IOException, InvalidParameterException {
		return store(content, null, maximalSize);
	}

	/**
	 * Same as {@link #store(InputStream, long)}, but if it is a picture the metadata are removed, for example the position. They never are on the disk.
	 *
	 * @param mimeType What the name of the file says.
	 * @throws PictureMetadata.UnreadablePictureException If it is damaged or not of that type. Then nothing is stored.
	 */
	public String storeWithoutMetadata(InputStream content, MimeType mimeType, long maximalSize) throws IOException, InvalidParameterException {
		return store(content, mimeType.toString(), maximalSize);
	}

	/** @param mimeType Null if the metadata shall not be removed. */
	private String store(InputStream content, String mimeType, long maximalSize) throws IOException, InvalidParameterException {
		createDirectory();
		final String name = UUID.randomUUID().toString();
		final File file = getFile(name);
		boolean isComplete = false;
		try {
			H2Database.createPrivateFile(file);
			final FileOutputStream output = new FileOutputStream(file);
			try {
				final InputStream limited = new LimitedInputStream(content, maximalSize);
				final BufferedOutputStream buffered = new BufferedOutputStream(output, 64 * 1024);
				if(mimeType != null)
					PictureMetadata.remove(limited, mimeType, buffered);
				else
					limited.transferTo(buffered);
				buffered.flush();
				output.getFD().sync(); // The message which refers to it must not be stored before
			} finally {
				output.close();
			}
			isComplete = true;
			return name;
		} catch(FileTooLargeException e) {
			throw new InvalidParameterException("The file is larger than " + maximalSize + " bytes");
		} finally {
			if(!isComplete)
				delete(name);
		}
	}

	private static final class FileTooLargeException extends IOException {
		private static final long serialVersionUID = 1L;
	}

	/** Throws if there are more bytes than allowed. */
	private static final class LimitedInputStream extends FilterInputStream {
		private long mRemainingSize;

		private LimitedInputStream(InputStream content, long maximalSize) {
			super(content);
			mRemainingSize = maximalSize;
		}

		@Override public int read() throws IOException {
			final byte[] result = new byte[1];
			return read(result, 0, 1) == -1 ? -1 : result[0] & 0xFF;
		}

		@Override public int read(byte[] target, int offset, int length) throws IOException {
			final int result = in.read(target, offset, length);
			if(result > mRemainingSize)
				throw new FileTooLargeException();
			if(result > 0)
				mRemainingSize -= result;
			return result;
		}

		@Override public long skip(long count) {
			return 0; // Only read() counts
		}

		@Override public boolean markSupported() {
			return false;
		}
	}

	/** Other users of the computer cannot read it, if the file system supports that. */
	private void createDirectory() throws IOException {
		if(mDirectory.isDirectory())
			return;
		try {
			Files.createDirectories(mDirectory.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
		} catch(UnsupportedOperationException e) { // Windows
			Files.createDirectories(mDirectory.toPath());
		}
	}

	/** @return The file with the given name, which may be missing if something else deleted it, see {@link #getSize(String)}. */
	public File getFile(String name) {
		if(!isValidName(name))
			throw new IllegalArgumentException("Not a name of a stored file: " + name);
		return new File(mDirectory, name);
	}

	/** Names can come from a form of the web interface, so a name must not be able to refer to another file of the computer. */
	static boolean isValidName(String name) {
		return name.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
	}

	/** @return In bytes. -1 if the file does not exist. */
	public long getSize(String name) {
		final File file = getFile(name);
		return file.isFile() ? file.length() : -1;
	}

	/** Does nothing if it does not exist. If it cannot be deleted this is tried again at the next start, see {@link #deleteAllExcept(Set)}. */
	public void delete(String name) {
		try {
			Files.deleteIfExists(getFile(name).toPath());
		} catch(IOException e) {
			Logger.error(this, "Cannot delete an attached file, trying again at the next start", e);
		}
	}

	/** Must only be called at startup: A file which was just stored does not belong to a message yet. */
	public void deleteAllExcept(Set<String> names) {
		final String[] files = mDirectory.list();
		if(files == null)
			return;
		for(String name : files) {
			if(isValidName(name) && !names.contains(name)) {
				Logger.normal(this, "Deleting a file which does not belong to a message anymore: " + name);
				delete(name);
			}
		}
	}

}
