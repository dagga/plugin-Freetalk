/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import freenet.node.PrioRunnable;
import freenet.support.CurrentTimeUTC;
import freenet.support.Executor;
import freenet.support.Logger;
import freenet.support.TrivialTicker;
import freenet.support.io.NativeThread;
import plugins.Freetalk.database.h2.H2Database;

/**
 * Keeps copies of the database, in case that its file is damaged: The newest {@link #COPIES} ones, at most one per {@link #PERIOD}. An old
 * copy is only deleted after a new one was written and verified, see {@link H2Database#copyTo(File)}: If the database is damaged, and thus
 * cannot be copied anymore, then the copies from before are kept.
 *
 * Like the database they contain the private keys of the own identities.
 */
final class DatabaseCopies implements PrioRunnable {

	static final int COPIES = 2;

	static final long PERIOD = 24 * 60 * 60 * 1000;

	/** Not immediately, because the node and Freetalk are busy after the startup. */
	private static final long STARTUP_DELAY = 10 * 60 * 1000;

	private static final long CHECK_PERIOD = 60 * 60 * 1000;

	private static final String DIRECTORY = "copies";

	private static final String PREFIX = Freetalk.PLUGIN_TITLE + "-";

	/** In UTC, so the names have the order of the dates. */
	private static final String DATE_FORMAT = "yyyyMMdd-HHmmss";

	private final File mDirectory;

	private final H2Database mDatabase;

	/** Null in unit tests. */
	private final TrivialTicker mTicker;

	/** @param directory The directory which contains the database. */
	DatabaseCopies(File directory, H2Database database, Executor executor) {
		mDirectory = getDirectory(directory);
		mDatabase = database;
		mTicker = executor != null ? new TrivialTicker(executor) : null;
	}

	private static File getDirectory(File databaseDirectory) {
		return new File(databaseDirectory, DIRECTORY);
	}

	void start() {
		mTicker.queueTimedJob(this, "Freetalk DatabaseCopies", STARTUP_DELAY, false, true);
	}

	void terminate() {
		mTicker.shutdown();
	}

	@Override public int getPriority() {
		return NativeThread.MIN_PRIORITY;
	}

	@Override public void run() {
		try {
			makeCopyIfDue(CurrentTimeUTC.get());
		} catch(IOException e) {
			Logger.error(this, "Copying the database failed, trying again later", e);
		} catch(RuntimeException e) {
			if(!mDatabase.isClosed()) // Freetalk was terminated meanwhile
				Logger.error(this, "Copying the database failed, trying again later. It may be damaged.", e);
		} finally {
			mTicker.queueTimedJob(this, "Freetalk DatabaseCopies", CHECK_PERIOD, false, true);
		}
	}

	/** @return True if there is a new copy. */
	boolean makeCopyIfDue(Date now) throws IOException {
		final List<File> copies = getCopies(mDirectory.getParentFile());
		if(!copies.isEmpty()) {
			final long age = now.getTime() - getDate(copies.get(0)).getTime();
			if(age >= 0 && age < PERIOD) // Negative if the clock was wrong
				return false;
		}

		if(!mDirectory.isDirectory() && !mDirectory.mkdir())
			throw new IOException("Cannot create directory " + mDirectory);

		final File copy = new File(mDirectory, PREFIX + getDateFormat().format(now) + H2Database.FILE_EXTENSION);
		final long startTime = System.currentTimeMillis();
		mDatabase.copyTo(copy);
		Logger.normal(this, "Copied the database to " + copy + " in " + (System.currentTimeMillis() - startTime) + " ms");

		int kept = 1;
		for(File oldCopy : copies) {
			if(kept < COPIES && getDate(oldCopy).before(now))
				++kept;
			else if(!oldCopy.delete())
				Logger.error(this, "Cannot delete " + oldCopy);
		}
		return true;
	}

	/**
	 * @param databaseDirectory The directory which contains the database.
	 * @return The complete copies, the newest one first. Other files are ignored.
	 */
	static List<File> getCopies(File databaseDirectory) {
		final List<File> result = new ArrayList<File>();
		final File[] files = getDirectory(databaseDirectory).listFiles();
		if(files != null) {
			for(File file : files) {
				if(getDate(file) != null)
					result.add(file);
			}
		}
		Collections.sort(result, Collections.reverseOrder(Comparator.comparing(File::getName)));
		return result;
	}

	/** @return When the copy was made. Null if the file is not a copy. */
	static Date getDate(File copy) {
		final String name = copy.getName();
		if(!name.matches(PREFIX + "[0-9]{8}-[0-9]{6}" + H2Database.FILE_EXTENSION.replace(".", "\\.")))
			return null;
		try {
			return getDateFormat().parse(name.substring(PREFIX.length(), PREFIX.length() + DATE_FORMAT.length()));
		} catch(ParseException e) {
			return null;
		}
	}

	private static SimpleDateFormat getDateFormat() {
		final SimpleDateFormat result = new SimpleDateFormat(DATE_FORMAT, Locale.ROOT);
		result.setTimeZone(TimeZone.getTimeZone("UTC"));
		return result;
	}

}
