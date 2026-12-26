/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;

import plugins.Freetalk.database.h2.H2Database;

/**
 * Runs the {@link DatabaseContractTest} with a db4o database which is replaced by a {@link H2Database} when a test opens the database again.
 * So everything which a test stored before must have been copied correctly by {@link DatabaseMigration}.
 */
public final class DatabaseMigrationContractTest extends DatabaseContractTest {

	@Override protected Freetalk openFreetalk(String databaseFilename) {
		final File db4oFile = new File(databaseFilename);
		if(!db4oFile.exists())
			return new Freetalk(databaseFilename);
		return new Freetalk(DatabaseMigration.openDatabase(null, new File(databaseFilename + H2Database.FILE_EXTENSION), db4oFile));
	}

	public void testDatabaseIsReplaced() {
		assertTrue(db instanceof Db4oDatabase);
		reopenDatabase();
		assertTrue(db instanceof H2Database);
	}

}
