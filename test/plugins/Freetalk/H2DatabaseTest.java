/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.DatabaseException;
import plugins.Freetalk.database.h2.H2Database;
import junit.framework.TestCase;

/** Tests what {@link H2Database} does with its file. What all databases do is tested by {@link H2DatabaseContractTest}. */
public final class H2DatabaseTest extends TestCase {

	private static final int BLOCK_SIZE = 4096;

	private static final Field BOARD_NAME;

	static {
		try {
			BOARD_NAME = Board.class.getDeclaredField("mName");
			BOARD_NAME.setAccessible(true);
		} catch(NoSuchFieldException e) {
			throw new RuntimeException(e);
		}
	}

	private File mDirectory;
	private File mFile;
	private H2Database mDatabase;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("H2DatabaseTest").toFile();
		mFile = new File(mDirectory, "test" + H2Database.FILE_EXTENSION);
		open();
	}

	@Override protected void tearDown() throws Exception {
		Thread.interrupted();
		mDatabase.close();
		for(File file : mDirectory.listFiles())
			assertTrue(file.getName(), file.delete()); // Fails on Windows if it was not closed
		assertTrue(mDirectory.delete());
		super.tearDown();
	}

	private void open() {
		mDatabase = H2Database.open(mFile, PersistentClasses.CLASSES);
	}

	/** Like after a crash: The database is opened again without closing it first. */
	private void crashAndOpen() throws Exception {
		crash();
		open();
	}

	/** Closes the file without writing anything. */
	private void crash() throws Exception {
		execute("SHUTDOWN IMMEDIATELY");
	}

	private Connection getConnection() throws Exception {
		final Field connection = H2Database.class.getDeclaredField("mConnection");
		connection.setAccessible(true);
		return (Connection)connection.get(mDatabase);
	}

	private void execute(String sql) throws Exception {
		final Statement statement = getConnection().createStatement();
		try {
			statement.execute(sql);
		} finally {
			try {
				statement.close();
			} catch(SQLException e) { } // After SHUTDOWN
		}
	}

	/** @return The first column of the first row. */
	private String select(String sql) throws Exception {
		final Statement statement = getConnection().createStatement();
		try {
			final ResultSet result = statement.executeQuery(sql);
			return result.next() ? result.getString(1) : null;
		} finally {
			statement.close();
		}
	}

	private Board storeBoard(String name) throws Exception {
		final Board board = new Board(name, "description of " + name, false);
		mDatabase.store(board);
		return board;
	}

	/** @param name Null for all boards. */
	private List<String> getNames(String name) throws Exception {
		final Query query = mDatabase.query();
		query.constrain(Board.class);
		if(name != null)
			query.descend("mName").constrain(name);
		query.descend("mName").orderAscending();
		final List<String> result = new ArrayList<String>();
		final ObjectSet<Board> boards = query.execute();
		for(Board board : boards)
			result.add((String)BOARD_NAME.get(board)); // Board.getName() needs a Freetalk
		return result;
	}

	private void assertNames(String... names) throws Exception {
		assertEquals(Arrays.asList(names), getNames(null));
		for(String name : names) // Uses the index
			assertEquals(Arrays.asList(name), getNames(name));
	}

	public void testCommittedObjectsSurviveACrash() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		storeBoard("eng.b");
		crashAndOpen();
		assertNames("eng.a");
	}

	/** If the last block of a commit is missing the previous commit is used, see SafeFilePath. */
	public void testIncompleteCommitIsIgnored() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		storeBoard("eng.b");
		final long length = mFile.length();
		mDatabase.commit();
		crash();
		assertTrue(mFile.length() > length);
		final RandomAccessFile file = new RandomAccessFile(mFile, "rw");
		file.setLength(mFile.length() - BLOCK_SIZE);
		file.close();
		open();
		assertNames("eng.a");

		storeBoard("eng.c");
		mDatabase.commit();
		crashAndOpen();
		assertNames("eng.a", "eng.c");
	}

	/** H2 writes a part of the changes before the commit if there are many. */
	public void testLargeTransactionIsUndoneAfterACrash() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		final char[] text = new char[100 * 1000];
		Arrays.fill(text, 'x');
		final List<Board> boards = new ArrayList<Board>(); // Keeps them in memory
		for(int i = 0; i < 300; ++i) {
			final Board board = new Board("eng.b" + i, new String(text), false);
			mDatabase.store(board);
			boards.add(board);
		}
		crashAndOpen();
		assertNames("eng.a");

		for(Board board : boards)
			mDatabase.store(board);
		mDatabase.rollback();
		assertNames("eng.a");
		for(Board board : boards)
			assertFalse(mDatabase.isStored(board));
		mDatabase.commit();
		crashAndOpen();
		assertNames("eng.a");
	}

	public void testCommitWithoutChangesDoesNotWrite() throws Exception {
		final String countWrites = "SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS WHERE SETTING_NAME = 'info.FILE_WRITE'";
		storeBoard("eng.a");
		mDatabase.commit();
		final long writes = Long.parseLong(select(countWrites));
		mDatabase.commit();
		assertNames("eng.a");
		mDatabase.commit();
		assertEquals(writes, Long.parseLong(select(countWrites)));

		storeBoard("eng.b");
		mDatabase.commit();
		assertTrue(Long.parseLong(select(countWrites)) > writes);
	}

	/** Freetalk interrupts its threads to stop them. This must neither close the file nor be forgotten. */
	public void testInterruptedThread() throws Exception {
		Thread.currentThread().interrupt();
		storeBoard("eng.a");
		mDatabase.commit();
		mDatabase.purge();
		assertNames("eng.a");
		assertTrue(Thread.interrupted());

		Thread.currentThread().interrupt();
		crashAndOpen();
		assertNames("eng.a");
		assertTrue(Thread.interrupted());
	}

	/** H2 closes the database if it cannot write, for example because the disk is full. */
	public void testRollbackOpensTheDatabaseAgainAfterAnError() throws Exception {
		final Board a = storeBoard("eng.a");
		mDatabase.commit();
		final long id = mDatabase.getID(a);
		final Board b = storeBoard("eng.b");
		crash();

		try {
			getNames(null);
			fail("Must not return an empty result");
		} catch(DatabaseException e) { }
		try {
			mDatabase.commit();
			fail();
		} catch(DatabaseException e) { }

		assertFalse(mDatabase.isClosed());
		mDatabase.rollback();
		assertNames("eng.a");
		assertEquals(id, mDatabase.getID(a));
		assertFalse(mDatabase.isStored(b));
		mDatabase.store(b);
		mDatabase.commit();
		assertTrue(mDatabase.getID(b) > id);
		crashAndOpen();
		assertNames("eng.a", "eng.b");
	}

	/** The ID of an object which was rolled back may be used again only if no other object got it. */
	public void testIDsAreNotUsedTwice() throws Exception {
		storeBoard("eng.a");
		mDatabase.rollback();
		final long id = mDatabase.getID(storeBoard("eng.b"));
		mDatabase.commit();
		crashAndOpen();
		assertTrue(mDatabase.getID(storeBoard("eng.c")) > id);
		mDatabase.commit();
		assertNames("eng.b", "eng.c");
	}

	/** The write of a commit may have failed after it was complete, so it is not undone when the database is opened again. */
	public void testRollbackAfterACommitWhichWasWritten() throws Exception {
		final Board a = storeBoard("eng.a");
		mDatabase.commit();
		final Board b = storeBoard("eng.b");
		mDatabase.delete(a);
		getConnection().commit();
		crash();
		try {
			mDatabase.commit();
			fail();
		} catch(DatabaseException e) { }

		mDatabase.rollback();
		assertNames("eng.b");
		assertTrue(mDatabase.isStored(b));
		assertFalse(mDatabase.isStored(a));
	}

	public void testCloseAfterAnError() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		crash();
		mDatabase.close();
		assertTrue(mDatabase.isClosed());
		open();
		assertNames("eng.a");
	}

	/** An index or a column which was added by a new version of Freetalk is added when the database is opened. */
	public void testMissingIndexAndColumnAreAdded() throws Exception {
		storeBoard("eng.a");
		storeBoard("eng.b");
		mDatabase.commit();
		final String countIndices = "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE INDEX_NAME = 'INDEX_BOARD_NAME'";
		assertEquals("1", select(countIndices));
		execute("DROP INDEX \"INDEX_BOARD_NAME\"");
		assertEquals("0", select(countIndices));
		execute("ALTER TABLE \"BOARD\" DROP COLUMN \"DESCRIPTION\"");
		execute("ALTER TABLE \"BOARD\" DROP COLUMN \"HAS_SUBSCRIPTIONS\"");

		crashAndOpen();
		assertNames("eng.a", "eng.b");
		assertEquals("1", select(countIndices));
		assertEquals("2", select("SELECT COUNT(*) FROM \"BOARD\" WHERE \"DESCRIPTION\" IS NULL AND NOT \"HAS_SUBSCRIPTIONS\""));
	}

	/** H2 replaces the table by a copy with this name to add a column. The node may be killed before it renames the copy. */
	public void testInterruptedAdditionOfColumnIsFinished() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		execute("ALTER TABLE \"BOARD\" DROP COLUMN \"DESCRIPTION\"");
		execute("ALTER TABLE \"BOARD\" RENAME TO \"BOARD_COPY_12_0\"");
		crashAndOpen();
		assertNames("eng.a");

		execute("CREATE TABLE \"BOARD_COPY_13_0\"(\"OBJECT_ID\" BIGINT)");
		crashAndOpen();
		assertNames("eng.a");
		assertEquals("0", select("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME LIKE '%COPY%'"));
	}

	/** After a new version of Freetalk was used, which added a column. */
	public void testUnknownColumnIsIgnored() throws Exception {
		execute("ALTER TABLE \"BOARD\" ADD COLUMN \"NEW\" BIGINT DEFAULT 0 NOT NULL");
		crashAndOpen();
		storeBoard("eng.a");
		mDatabase.commit();
		crashAndOpen();
		assertNames("eng.a");
	}

	/** The queries of Freetalk must use the indices, otherwise it gets slow with many messages. */
	public void testIndexIsUsed() throws Exception {
		assertIndexIsUsed("BOARD", "NAME", "'eng.a'");
		// These also have an index for the class of the object, or for a reference
		assertIndexIsUsed("MESSAGE", "ID", "'a'");
		assertIndexIsUsed("WOT_IDENTITY", "ID", "'a'");
	}

	private void assertIndexIsUsed(String table, String column, String value) throws Exception {
		final String plan = select("EXPLAIN SELECT \"OBJECT_ID\" FROM \"" + table + "\" WHERE \"OBJECT_CLASS\" IN ('a', 'b') AND \"" + column + "\" = " + value);
		assertTrue(plan, plan.contains("INDEX_" + table + "_" + column));
	}

	/** They would not use SafeFilePath. */
	public void testLargeResultsAreNotWrittenToTemporaryFiles() throws Exception {
		assertEquals(Integer.toString(Integer.MAX_VALUE),
			select("SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS WHERE SETTING_NAME = 'MAX_MEMORY_ROWS'"));
	}

	/** Such a file remains if the node was killed while it created the database. */
	public void testIncompleteNewDatabaseIsReplaced() throws Exception {
		mDatabase.close();
		assertTrue(mFile.delete());
		Files.write(new File(mDirectory, "test.new" + H2Database.FILE_EXTENSION).toPath(), new byte[BLOCK_SIZE]);
		open();
		storeBoard("eng.a");
		mDatabase.commit();
		crashAndOpen();
		assertNames("eng.a");
		assertEquals(1, mDirectory.list().length);
	}

	public void testDatabaseCannotBeOpenedTwice() throws Exception {
		storeBoard("eng.a");
		mDatabase.commit();
		try {
			H2Database.open(mFile, PersistentClasses.CLASSES);
			fail();
		} catch(DatabaseException e) { }
		assertNames("eng.a");
	}

}
