/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.h2.H2Database;
import freenet.support.Logger;

/**
 * Opens the database, and replaces the db4o database of older versions of Freetalk by a {@link H2Database}.
 *
 * The db4o database is copied to a temporary file, which is renamed when the copy is complete. So if the node is killed meanwhile, the
 * copy is repeated at the next start. The db4o file is kept, and not used anymore: An older version of Freetalk can be started with it.
 */
final class DatabaseMigration {

	/**
	 * @param file The file of the {@link H2Database}.
	 * @param db4oFile The database of older versions of Freetalk. It does not have to exist.
	 * @return The {@link H2Database}, which is empty if there was no database. The db4o database if its format is an old one, so it is upgraded
	 * first and replaced at the next start, or if copying it failed.
	 */
	static Database openDatabase(Freetalk freetalk, File file, File db4oFile) {
		if(!file.exists() && db4oFile.exists()) {
			final Db4oDatabase db4o = Db4oDatabase.open(freetalk, db4oFile, false);
			final int formatVersion = Configuration.peekDatabaseFormatVersion(freetalk, db4o);
			if(formatVersion != Freetalk.DATABASE_FORMAT_VERSION) {
				Logger.normal(DatabaseMigration.class, "Not replacing the db4o database yet, its format version is " + formatVersion);
				return db4o;
			}

			try {
				copy(db4o, file);
			} catch(IOException e) {
				return useDb4o(freetalk, db4o, db4oFile, e);
			} catch(RuntimeException e) {
				return useDb4o(freetalk, db4o, db4oFile, e);
			}
			db4o.close();
		}

		return H2Database.open(file, PersistentClasses.CLASSES);
	}

	/** Opens the database again, because db4o closes it after some errors. */
	static Database useDb4o(Freetalk freetalk, Db4oDatabase db4o, File db4oFile, Exception reason) {
		Logger.error(DatabaseMigration.class, "Replacing the db4o database failed, trying again at the next start", reason);
		db4o.close();
		return Db4oDatabase.open(freetalk, db4oFile, false);
	}

	private static void copy(Db4oDatabase db4o, File file) throws IOException {
		final long startTime = System.currentTimeMillis();
		Logger.normal(DatabaseMigration.class, "Replacing the db4o database...");

		final File temporaryFile = new File(file.getParentFile(), "incomplete-" + file.getName());
		Files.deleteIfExists(temporaryFile.toPath());

		final int objects;
		boolean isComplete = false;
		try {
			final H2Database database = H2Database.open(temporaryFile, PersistentClasses.CLASSES);
			try {
				objects = database.copyFrom(db4o);
			} finally {
				database.close();
			}
			isComplete = true;
		} finally {
			if(!isComplete)
				temporaryFile.delete(); // The disk may be full
		}
		Files.move(temporaryFile.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE);

		Logger.normal(DatabaseMigration.class, "Copied " + objects + " objects in " + (System.currentTimeMillis() - startTime) + " ms");
	}

	private DatabaseMigration() { }

}
