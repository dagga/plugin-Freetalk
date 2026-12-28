/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import freenet.support.Logger;
import plugins.Freetalk.database.h2.H2Database;

/**
 * Opens the database, and checks it. If it is damaged or missing it is replaced by the newest of the {@link DatabaseCopies} which is not
 * damaged, or by an empty one if there is none. {@link plugins.Freetalk.WoT.WoTUserData} then restores what is only in the {@link UserDataFile},
 * and Freetalk downloads the rest again. A damaged database is renamed, never deleted.
 *
 * To start with an empty database on purpose, the user has to remove the whole directory, or all of its content.
 */
final class DatabaseOpener {

	private final File mDirectory;

	private final File mFile;

	private final UserDataFile mUserDataFile;

	private H2Database mDatabase;

	private boolean mIsNew = false;

	private boolean mWasReplaced = false;

	/** True if it was replaced by an empty one. */
	private boolean mIsEmpty = false;

	private File mUsedCopy = null;

	private File mDamagedFile = null;

	/**
	 * @param directory The directory which contains the database.
	 * @throws RuntimeException If the database cannot be opened, for a reason which may be temporary: Nothing was replaced then.
	 */
	DatabaseOpener(File directory, Date now) throws IOException {
		mDirectory = directory;
		mFile = new File(directory, Freetalk.DATABASE_FILENAME);
		mUserDataFile = new UserDataFile(directory);

		final boolean canReplace = canReplaceDatabase(directory);
		if(mFile.exists()) {
			try {
				mDatabase = openAndCheck(mFile);
			} catch(RuntimeException e) {
				if(!H2Database.isDamaged(e, mFile) && !(H2Database.isCausedByContent(e, mFile) && canOpenCopy()))
					throw e;
				Logger.error(this, "The database is damaged", e);
			}
			if(mDatabase != null && !isOld()) {
				mUserDataFile.setDatabase(mDatabase);
				return;
			}
			if(mDatabase == null) {
				mDamagedFile = new File(directory, Freetalk.PLUGIN_TITLE + ".damaged-" + now.getTime() + H2Database.FILE_EXTENSION);
				Files.move(mFile.toPath(), mDamagedFile.toPath());
				Logger.error(this, "Renamed it to " + mDamagedFile);
			}
		} else if(!canReplace) {
			mIsNew = true;
			mDatabase = openAndCheck(mFile);
			mUserDataFile.setDatabase(mDatabase);
			return;
		} else
			Logger.error(this, "The database is missing: " + mFile);

		mWasReplaced = true;
		mUserDataFile.prepareRestore(now.getTime()); // Before the new database exists, see there
		if(mDatabase == null) {
			mUsedCopy = useNewestCopy();
			mIsEmpty = mUsedCopy == null;
			mDatabase = openAndCheck(mFile);
			Logger.error(this, mUsedCopy != null ? "Replaced it by the copy " + mUsedCopy : "There is no copy of it, created an empty one");
		}
		mUserDataFile.setDatabase(mDatabase);
	}

	/**
	 * H2 may have opened a damaged file without an error, but with the content of some time ago, see {@link H2Database#getCommitCount()}. If there is
	 * a newer copy, then this closes the database, so the copy is used.
	 */
	private boolean isOld() {
		final long commits = mDatabase.getCommitCount();
		long commitsInCopies = 0;
		for(File copy : DatabaseCopies.getCopies(mDirectory)) {
			final long commitsInCopy = getCommitCount(copy);
			// A damaged copy must not count: The database would be replaced at each startup
			if(commitsInCopy > commits && isGood(copy))
				commitsInCopies = Math.max(commitsInCopies, commitsInCopy);
		}
		if(commits >= commitsInCopies && commits >= mUserDataFile.getDatabaseCommitCount())
			return false;

		Logger.error(this, "The database is damaged: It has the content of some time ago. Number of commits: " + commits + ", in the copies: "
			+ commitsInCopies + ", before: " + mUserDataFile.getDatabaseCommitCount());
		if(commitsInCopies > commits) {
			mDatabase.close();
			mDatabase = null;
		}
		return true;
	}

	/** @return 0 if the copy is damaged. */
	private static long getCommitCount(File copy) {
		try {
			return H2Database.getCommitCount(copy);
		} catch(RuntimeException e) {
			Logger.error(DatabaseOpener.class, "Cannot open the copy " + copy, e);
			return 0;
		}
	}

	private static boolean isGood(File copy) {
		try {
			H2Database.check(copy);
			return true;
		} catch(RuntimeException e) {
			if(!H2Database.isDamaged(e, copy))
				throw e;
			Logger.error(DatabaseOpener.class, "The copy is damaged, too: " + copy, e);
			return false;
		}
	}

	/** @return True if there is a copy or a {@link UserDataFile}: So a missing database was lost, it is not a new installation. */
	static boolean canReplaceDatabase(File directory) {
		return !DatabaseCopies.getCopies(directory).isEmpty() || new File(directory, UserDataFile.FILENAME).exists();
	}

	private static H2Database openAndCheck(File file) {
		if(file.exists())
			H2Database.check(file); // Does not write: Otherwise H2 may remove data from a damaged file which could still be recovered
		final H2Database result = H2Database.open(file, PersistentClasses.CLASSES);
		try {
			result.check();
		} catch(RuntimeException e) {
			try {
				result.close();
			} catch(RuntimeException e2) {
				Logger.warning(DatabaseOpener.class, "Closing the damaged database failed", e2);
			}
			throw e;
		}
		return result;
	}

	/** @return The copy which is the database now. Null if there is none which can be read. */
	private File useNewestCopy() throws IOException {
		final List<File> copies = DatabaseCopies.getCopies(mDirectory);
		// The date in the name does not tell if the copy was damaged later, see isOld(). If the values are equal, the order by date is kept.
		final Map<File, Long> commitCounts = new HashMap<File, Long>();
		for(File copy : copies)
			commitCounts.put(copy, getCommitCount(copy));
		copies.sort(Comparator.comparing(commitCounts::get, Comparator.reverseOrder()));

		for(File copy : copies) {
			if(!isGood(copy))
				continue;

			// The copy is kept, so it can be used again if this is interrupted
			Files.move(duplicate(copy).toPath(), mFile.toPath(), StandardCopyOption.ATOMIC_MOVE);
			return copy;
		}
		return null;
	}

	/** @return A temporary file with the same content. */
	private File duplicate(File copy) throws IOException {
		final File result = new File(mDirectory, "incomplete-" + Freetalk.DATABASE_FILENAME);
		Files.deleteIfExists(result.toPath());
		H2Database.createPrivateFile(result);
		final FileInputStream input = new FileInputStream(copy);
		final FileOutputStream output = new FileOutputStream(result);
		try {
			input.transferTo(output);
			output.getFD().sync();
		} finally {
			output.close();
			input.close();
		}
		return result;
	}

	/**
	 * For a database which can be read, but not be opened: Either the description of its tables is damaged, or this version of Freetalk has a bug.
	 * With a bug a copy cannot be opened either. Then the database must not be replaced.
	 */
	private boolean canOpenCopy() throws IOException {
		for(File copy : DatabaseCopies.getCopies(mDirectory)) {
			if(!isGood(copy))
				continue;
			final File temporaryFile = duplicate(copy);
			try {
				openAndCheck(temporaryFile).close();
				return true;
			} catch(RuntimeException e) {
				Logger.error(this, "Cannot open the copy either: " + copy, e);
			} finally {
				temporaryFile.delete();
			}
		}
		return false;
	}

	H2Database getDatabase() {
		return mDatabase;
	}

	UserDataFile getUserDataFile() {
		return mUserDataFile;
	}

	/** @return True if there was no database, and nothing which tells that it was lost. */
	boolean isNew() {
		return mIsNew;
	}

	/** @return True if the database was damaged or missing: It does not have the newest content. */
	boolean wasReplaced() {
		return mWasReplaced;
	}

	/** @return True if H2 opened the damaged database without an error, but with the content of some time ago, and there is no newer copy. */
	boolean hasOldContent() {
		return mWasReplaced && mUsedCopy == null && !mIsEmpty;
	}

	/** @return The copy by which the database was replaced. Null if it was replaced by an empty one, if it has old content, or if it was not replaced. */
	File getUsedCopy() {
		return mUsedCopy;
	}

	/** @return The renamed damaged database. Null if there is none. */
	File getDamagedFile() {
		return mDamagedFile;
	}

}
