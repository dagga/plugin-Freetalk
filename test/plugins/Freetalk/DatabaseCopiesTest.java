/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

import junit.framework.TestCase;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.H2Database;

/** Tests {@link DatabaseCopies} and {@link H2Database#copyTo(File)}. */
public final class DatabaseCopiesTest extends TestCase {

	/** 2026-12-28 10:00:00 UTC */
	private static final long NOW = 1798452000000L;

	private static final int BOARDS = 2500; // More than H2Database reads at once

	private File mDirectory;
	private H2Database mDatabase;
	private DatabaseCopies mCopies;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("DatabaseCopies'Test").toFile(); // The ' must be escaped in the SQL
		mDatabase = H2Database.open(new File(mDirectory, Freetalk.DATABASE_FILENAME), PersistentClasses.CLASSES);
		for(int i = 0; i < BOARDS; ++i)
			mDatabase.store(new Board("eng.board" + i, "description", false));
		mDatabase.commit();
		mCopies = new DatabaseCopies(mDirectory, mDatabase, null);
	}

	@Override protected void tearDown() throws Exception {
		mDatabase.close();
		delete(mDirectory);
		super.tearDown();
	}

	private static void delete(File file) {
		final File[] files = file.listFiles();
		if(files != null) {
			for(File child : files)
				delete(child);
		}
		assertTrue(file.getName(), file.delete()); // Fails on Windows if it was not closed
	}

	private List<String> getCopies() {
		final List<String> result = new ArrayList<String>();
		for(File copy : DatabaseCopies.getCopies(mDirectory))
			result.add(copy.getName());
		return result;
	}

	private int getFileCount() {
		return new File(mDirectory, "copies").list().length;
	}

	private static int countBoards(H2Database database) {
		final Query query = database.query();
		query.constrain(Board.class);
		return query.<Board>execute().size();
	}

	public void testCopy() throws Exception {
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW)));
		assertEquals(Arrays.asList("Freetalk-20261228-100000.mv.db"), getCopies());
		assertEquals("No temporary files", 1, getFileCount());
		assertEquals(new Date(NOW), DatabaseCopies.getDate(DatabaseCopies.getCopies(mDirectory).get(0)));

		// The database can still be used, and does not change the copy
		mDatabase.store(new Board("eng.later", "description", false));
		mDatabase.commit();
		assertEquals(BOARDS + 1, countBoards(mDatabase));

		final File file = DatabaseCopies.getCopies(mDirectory).get(0);
		final Map<String, Long> rows = H2Database.check(file);
		assertEquals(Long.valueOf(BOARDS), rows.get("BOARD"));

		final H2Database copy = H2Database.open(file, PersistentClasses.CLASSES);
		try {
			final Query query = copy.query();
			query.constrain(Board.class);
			query.descend("mName").constrain("eng.board1234");
			final ObjectSet<Board> result = query.execute();
			assertEquals(1, result.size());
			assertEquals(BOARDS, countBoards(copy));
		} finally {
			copy.close();
		}
	}

	public void testOnlyReadableByOwner() throws Exception {
		mCopies.makeCopyIfDue(new Date(NOW));
		final PosixFileAttributeView view = Files.getFileAttributeView(DatabaseCopies.getCopies(mDirectory).get(0).toPath(), PosixFileAttributeView.class);
		if(view != null) // Not on Windows
			assertEquals("rw-------", PosixFilePermissions.toString(view.readAttributes().permissions()));
	}

	public void testPeriodAndNumberOfCopies() throws Exception {
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW)));
		assertFalse(mCopies.makeCopyIfDue(new Date(NOW + DatabaseCopies.PERIOD - 1)));
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW + DatabaseCopies.PERIOD)));
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW + 2 * DatabaseCopies.PERIOD)));
		assertEquals(Arrays.asList("Freetalk-20261230-100000.mv.db", "Freetalk-20261229-100000.mv.db"), getCopies());
		assertEquals(2, getFileCount());
	}

	/** Otherwise there would be no copies until the date of the last one. */
	public void testClockWasWrong() throws Exception {
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW + 1000 * DatabaseCopies.PERIOD)));
		assertTrue(mCopies.makeCopyIfDue(new Date(NOW)));
		assertEquals("The one with the wrong date is deleted", Arrays.asList("Freetalk-20261228-100000.mv.db"), getCopies());
	}

	public void testOtherFilesAreIgnored() throws Exception {
		mCopies.makeCopyIfDue(new Date(NOW));
		final File directory = new File(mDirectory, "copies");
		for(String name : new String[] { "incomplete-Freetalk-20270101-000000.mv.db", "Freetalk-20270101-000000.mv.db.bak", "Freetalk-mine.mv.db" })
			assertTrue(new File(directory, name).createNewFile());
		assertEquals(Arrays.asList("Freetalk-20261228-100000.mv.db"), getCopies());
		mCopies.makeCopyIfDue(new Date(NOW + DatabaseCopies.PERIOD));
		mCopies.makeCopyIfDue(new Date(NOW + 2 * DatabaseCopies.PERIOD));
		assertEquals(DatabaseCopies.COPIES + 3, getFileCount());
	}

	public void testNoCopyInTransaction() throws Exception {
		mDatabase.store(new Board("eng.uncommitted", "description", false));
		try {
			mCopies.makeCopyIfDue(new Date(NOW));
			fail("H2 would commit the changes");
		} catch(IllegalStateException e) { }
		assertEquals(0, getFileCount());
		mDatabase.rollback();
		assertEquals(BOARDS, countBoards(mDatabase));
	}

	/** Then the copies from before are the only good ones. */
	public void testDamagedDatabaseDoesNotReplaceCopies() throws Exception {
		mCopies.makeCopyIfDue(new Date(NOW));
		mCopies.makeCopyIfDue(new Date(NOW + DatabaseCopies.PERIOD));
		final List<String> copies = getCopies();
		mDatabase.close();

		// H2 only notices the damage of some blocks when it opens the file. Find one which it notices later.
		final File file = new File(mDirectory, Freetalk.DATABASE_FILENAME);
		final byte[] content = Files.readAllBytes(file.toPath());
		final int blockSize = 4096;
		boolean isTested = false;
		for(int position = 2 * blockSize; position < content.length - blockSize && !isTested; position += blockSize) {
			final byte[] damagedContent = content.clone();
			Arrays.fill(damagedContent, position, position + blockSize, (byte)0);
			Files.write(file.toPath(), damagedContent); // Fails on Windows if the file is still open
			final H2Database damaged;
			try {
				damaged = H2Database.open(file, PersistentClasses.CLASSES);
			} catch(RuntimeException e) {
				continue;
			}
			try {
				final File copy = new File(mDirectory, "test.mv.db");
				try {
					damaged.copyTo(copy);
					assertTrue(copy.delete());
					continue; // This block is not in use
				} catch(RuntimeException e) { }

				isTested = true;
				try {
					new DatabaseCopies(mDirectory, damaged, null).makeCopyIfDue(new Date(NOW + 2 * DatabaseCopies.PERIOD));
					fail("The copy is damaged, too");
				} catch(RuntimeException e) { }
			} finally {
				try {
					damaged.close();
				} catch(RuntimeException e) { }
			}
		}
		assertTrue(isTested);
		assertEquals(copies, getCopies());
		assertEquals(2, getFileCount());
	}

	public void testCheckNoticesDamage() throws Exception {
		mCopies.makeCopyIfDue(new Date(NOW));
		final File file = DatabaseCopies.getCopies(mDirectory).get(0);
		final RandomAccessFile content = new RandomAccessFile(file, "rw");
		final byte[] zeros = new byte[(int)content.length() - 3 * 4096]; // Not the header, and not the end
		content.seek(2 * 4096);
		content.write(zeros);
		content.close();
		try {
			H2Database.check(file);
			fail();
		} catch(RuntimeException e) { }
	}

}
