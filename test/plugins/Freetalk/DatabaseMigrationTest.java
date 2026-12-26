/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.nio.file.Files;

import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.H2Database;

/** Tests when {@link DatabaseMigration} copies the database. What it copies is tested by {@link DatabaseMigrationContractTest}. */
public final class DatabaseMigrationTest extends DatabaseBasedTest {

	private File mDb4oFile;
	private File mFile;
	private File mIncompleteFile;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mDb4oFile = new File(getDatabaseFilename()).getAbsoluteFile();
		mFile = new File(mDb4oFile.getPath() + H2Database.FILE_EXTENSION);
		mIncompleteFile = new File(mFile.getParentFile(), "incomplete-" + mFile.getName());
	}

	@Override protected void tearDown() throws Exception {
		super.tearDown();
		assertFalse(mIncompleteFile.exists());
	}

	/** The database before the migration. */
	@Override protected Freetalk openFreetalk(String databaseFilename) {
		return new Freetalk(databaseFilename);
	}

	private void migrate() {
		db.close();
		openAgain();
	}

	private void openAgain() {
		db = DatabaseMigration.openDatabase(null, mFile, mDb4oFile);
		mFreetalk = new Freetalk(db);
	}

	private static Board storeBoard(Freetalk freetalk, String name) throws Exception {
		final Database database = freetalk.getDatabase();
		final Board board = new Board(name, "description", false);
		board.initializeTransient(freetalk);
		database.store(board);
		database.commit();
		return board;
	}

	private int countBoards(String name) {
		final Query query = db.query();
		query.constrain(Board.class);
		query.descend("mName").constrain(name);
		return query.execute().size();
	}

	public void testDb4oFileIsKeptAndNotCopiedAgain() throws Exception {
		storeBoard(mFreetalk, "eng.a");
		migrate();
		assertTrue(db instanceof H2Database);
		assertEquals(1, countBoards("eng.a"));
		storeBoard(mFreetalk, "eng.b");

		migrate();
		assertTrue(db instanceof H2Database);
		assertEquals(1, countBoards("eng.a"));
		assertEquals(1, countBoards("eng.b"));

		db.close();
		final Database db4o = Db4oDatabase.open(null, mDb4oFile, false);
		try {
			final Query query = db4o.query();
			query.constrain(Board.class);
			assertEquals("An older version of Freetalk must be able to use the old file", 1, query.execute().size());
		} finally {
			db4o.close();
		}
		openAgain();
	}

	public void testNewObjectsDoNotGetTheIDOfACopiedOne() throws Exception {
		long highestID = 0;
		for(int i = 0; i < 20; ++i)
			highestID = Math.max(highestID, db.getID(storeBoard(mFreetalk, "eng.a" + i)));
		migrate();
		assertTrue(db.getID(storeBoard(mFreetalk, "eng.b")) > highestID);
	}

	public void testNewInstallationDoesNotUseDb4o() throws Exception {
		db.close();
		assertTrue(mDb4oFile.delete());
		openAgain();
		assertTrue(db instanceof H2Database);
		assertFalse(mDb4oFile.exists());
	}

	/** Such a file remains if the node was killed while it copied the database. */
	public void testIncompleteCopyIsReplaced() throws Exception {
		storeBoard(mFreetalk, "eng.a");
		Files.write(mIncompleteFile.toPath(), new byte[12345]);
		migrate();
		assertTrue(db instanceof H2Database);
		assertEquals(1, countBoards("eng.a"));
	}

	public void testDb4oIsUsedIfTheCopyFails() throws Exception {
		storeBoard(mFreetalk, "eng.a");
		assertTrue(mIncompleteFile.mkdir());
		final File content = new File(mIncompleteFile, "file");
		assertTrue(content.createNewFile()); // So the directory cannot be deleted
		migrate();
		assertTrue(db instanceof Db4oDatabase);
		assertEquals(1, countBoards("eng.a"));
		assertFalse(mFile.exists());
		storeBoard(mFreetalk, "eng.b");

		assertTrue(content.delete());
		migrate();
		assertTrue("Must be tried again", db instanceof H2Database);
		assertEquals(1, countBoards("eng.b"));
	}

	public void testDb4oIsOpenedAgainIfItClosedItself() throws Exception {
		storeBoard(mFreetalk, "eng.a");
		db.close();
		db = DatabaseMigration.useDb4o(null, (Db4oDatabase)db, mDb4oFile, new Exception("Test"));
		mFreetalk = new Freetalk(db);
		assertEquals(1, countBoards("eng.a"));
	}

	/** The code which upgrades old formats needs db4o. */
	public void testOldFormatIsUpgradedFirst() throws Exception {
		storeBoard(mFreetalk, "eng.a");
		final java.lang.reflect.Field version = Configuration.class.getDeclaredField("mDatabaseFormatVersion");
		version.setAccessible(true);
		version.set(mFreetalk.getConfig(), Freetalk.DATABASE_FORMAT_VERSION - 1);
		mFreetalk.getConfig().storeAndCommit();

		migrate();
		assertTrue(db instanceof Db4oDatabase);
		assertEquals(Freetalk.DATABASE_FORMAT_VERSION, mFreetalk.getConfig().getDatabaseFormatVersion());
		migrate();
		assertTrue(db instanceof H2Database);
		assertEquals(1, countBoards("eng.a"));
	}

}
