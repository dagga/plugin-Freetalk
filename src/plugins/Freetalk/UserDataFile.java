/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import freenet.support.Logger;
import freenet.support.SimpleFieldSet;
import plugins.Freetalk.database.h2.H2Database;

/**
 * A small file with what cannot be downloaded again if the database is lost, see {@link plugins.Freetalk.WoT.WoTUserData} for its content. It
 * does not contain private keys, WoT has them, but it tells which own identities belong together.
 *
 * <b>Restoring:</b> When the database was lost, {@link #prepareRestore(long)} moves the content to the part "Restore.0" of the file, before the new
 * database is created: The content of the new, empty database must not replace it. What was restored is removed from that part. This can take
 * days, because for example the rating of a message can only be stored when the message was downloaded again. If the database is lost again
 * meanwhile, there is more than one such part.
 */
public final class UserDataFile {

	static final String FILENAME = Freetalk.PLUGIN_TITLE + "-user-data.txt";

	private static final String FORMAT = "Format";

	private static final String RESTORE = "Restore";

	/** When the database was lost. */
	public static final String RESTORE_SINCE = "Since";

	/**
	 * Exists until the unsent messages of the database which replaced the lost one were compared with the ones of the file: If it is an older copy it
	 * can contain some which were sent since then. In the file, so it is not forgotten if the node is killed before that.
	 */
	public static final String CHECK_UNSENT_MESSAGES = "CheckUnsentMessages";

	/** See {@link H2Database#getCommitCount()}. */
	private static final String DATABASE_COMMITS = "DatabaseCommits";

	private final File mFile;

	/** Null until {@link #setDatabase(H2Database)}. */
	private H2Database mDatabase;

	private SimpleFieldSet mContent;

	private String mWrittenText;

	/**
	 * Reads the file if it exists. If it cannot be read it is renamed, so it is not overwritten.
	 *
	 * @param directory The directory which contains the database.
	 */
	public UserDataFile(File directory) throws IOException {
		mFile = new File(directory, FILENAME);
		mContent = new SimpleFieldSet(false);
		if(!mFile.exists())
			return;

		try {
			final SimpleFieldSet content = SimpleFieldSet.readFrom(mFile, false, false);
			if(content.getInt(FORMAT, -1) != 1)
				throw new IOException("Unknown format: " + content.get(FORMAT));
			content.removeValue(FORMAT);
			content.setHeader();
			mContent = content;
		} catch(IOException e) {
			final File unreadable = new File(directory, FILENAME + ".unreadable-" + System.currentTimeMillis());
			Logger.error(this, "Cannot read " + mFile + ", renaming it to " + unreadable, e);
			Files.move(mFile.toPath(), unreadable.toPath());
		}
	}

	/** From now on {@link #write(SimpleFieldSet, List)} also writes how new the database is. */
	synchronized void setDatabase(H2Database database) {
		mDatabase = database;
	}

	/** @return {@link H2Database#getCommitCount()} when the file was written. 0 if it is not known. */
	synchronized long getDatabaseCommitCount() {
		return mContent.getLong(DATABASE_COMMITS, 0);
	}

	/** Must be called before a lost database is replaced by an older copy or by a new one. Can be repeated if the node was killed meanwhile. */
	public synchronized void prepareRestore(long now) throws IOException {
		final List<SimpleFieldSet> parts = getPartsToRestore();
		mContent.removeSubset(RESTORE);
		mContent.removeValue(DATABASE_COMMITS);
		if(!mContent.isEmpty()) {
			mContent.put(RESTORE_SINCE, now);
			mContent.put(CHECK_UNSENT_MESSAGES, true);
			parts.add(mContent);
		}
		mContent = new SimpleFieldSet(false);
		write(mContent, parts);
	}

	/** @return What was not restored yet, see {@link UserDataFile}. The oldest part first. Usually empty. */
	public synchronized List<SimpleFieldSet> getPartsToRestore() {
		final List<SimpleFieldSet> result = new ArrayList<SimpleFieldSet>();
		SimpleFieldSet part;
		while((part = mContent.subset(RESTORE + "." + result.size())) != null)
			result.add(part);
		return result;
	}

	/** Unlike the function of {@link SimpleFieldSet}, this creates "a" with the subset "b" if the key is "a.b". Does nothing if the value is empty. */
	public static void put(SimpleFieldSet target, String key, SimpleFieldSet value) {
		for(Iterator<String> keys = value.keyIterator(); keys.hasNext(); ) {
			final String subkey = keys.next();
			target.putSingle(key + "." + subkey, value.get(subkey));
		}
	}

	/**
	 * Replaces the content, unless it did not change. If the node is killed meanwhile, the old content is kept.
	 *
	 * @param content The current content of the database.
	 * @param partsToRestore The new value of {@link #getPartsToRestore()}. Empty ones are left out.
	 */
	public synchronized void write(SimpleFieldSet content, List<SimpleFieldSet> partsToRestore) throws IOException {
		final SimpleFieldSet newContent = new SimpleFieldSet(false);
		newContent.putAllOverwrite(content);
		if(mDatabase != null)
			newContent.put(DATABASE_COMMITS, mDatabase.getCommitCount());
		int i = 0;
		for(SimpleFieldSet part : partsToRestore) {
			if(!part.isEmpty())
				put(newContent, RESTORE + "." + i++, part);
		}
		mContent = newContent;

		final SimpleFieldSet withFormat = new SimpleFieldSet(newContent);
		withFormat.put(FORMAT, 1);
		withFormat.setHeader("Freetalk uses this file if its database is lost.",
			"It does not contain private keys, but it tells which identities belong to you.");
		final String text = withFormat.toOrderedString();
		if(text.equals(mWrittenText))
			return;

		final File temporaryFile = new File(mFile.getParentFile(), "incomplete-" + mFile.getName());
		Files.deleteIfExists(temporaryFile.toPath());
		H2Database.createPrivateFile(temporaryFile);
		final FileOutputStream output = new FileOutputStream(temporaryFile);
		try {
			output.write(text.getBytes(StandardCharsets.UTF_8));
			output.getFD().sync();
		} finally {
			output.close();
		}
		Files.move(temporaryFile.toPath(), mFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		mWrittenText = text;
	}

}
