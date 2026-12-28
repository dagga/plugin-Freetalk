/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Properties;
import java.util.Random;

import org.h2.Driver;

import freenet.support.SimpleFieldSet;
import junit.framework.TestCase;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.H2Database;

/** Tests {@link DatabaseOpener}, also with files which are damaged at random places. */
public final class DatabaseOpenerTest extends TestCase {

	/** Of {@link #testRandomDamage()}. Use a larger number after changing the version of H2. */
	private static final int RANDOM_TESTS = Integer.getInteger("FT_random_damage_tests", 60);

	/** 2026-12-28 10:00:00 UTC */
	private static final long NOW = 1798452000000L;

	private static final int BOARDS = 300;

	private File mDirectory;
	private File mFile;
	private DatabaseOpener mOpener;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("DatabaseOpenerTest").toFile();
		mFile = new File(mDirectory, Freetalk.DATABASE_FILENAME);
	}

	@Override protected void tearDown() throws Exception {
		close();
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

	private void open() throws Exception {
		mOpener = new DatabaseOpener(mDirectory, new Date(NOW));
	}

	private void close() {
		if(mOpener != null)
			mOpener.getDatabase().close();
		mOpener = null;
	}

	private void store(String prefix, int count) throws Exception {
		for(int i = 0; i < count; ++i) {
			mOpener.getDatabase().store(new Board(prefix + i, "The description of the board number " + i, false));
			if(i % 50 == 49)
				mOpener.getDatabase().commit();
		}
		mOpener.getDatabase().commit();
	}

	private int countBoards() {
		final Query query = mOpener.getDatabase().query();
		query.constrain(Board.class);
		return query.<Board>execute().size();
	}

	private boolean makeCopy(long date) throws IOException {
		return new DatabaseCopies(mDirectory, mOpener.getDatabase(), null).makeCopyIfDue(new Date(date));
	}

	/** Overwrites everything but the beginning and the end. */
	private void damage(File file) throws IOException {
		final RandomAccessFile content = new RandomAccessFile(file, "rw");
		content.seek(2 * 4096);
		content.write(new byte[(int)content.length() - 3 * 4096]);
		content.close();
	}

	public void testNewInstallation() throws Exception {
		open();
		assertTrue(mOpener.isNew());
		assertFalse(mOpener.wasReplaced());
		assertEquals(0, countBoards());
		store("eng.board", BOARDS);
		close();

		open();
		assertFalse(mOpener.isNew());
		assertFalse(mOpener.wasReplaced());
		assertEquals(BOARDS, countBoards());
		assertEquals("No other files", 1, mDirectory.list().length);
	}

	public void testDamagedAndCopy() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		store("eng.new", 10);
		close();
		damage(mFile);
		final byte[] damagedContent = Files.readAllBytes(mFile.toPath());

		open();
		assertTrue(mOpener.wasReplaced());
		assertEquals("Freetalk-20261228-100000.mv.db", mOpener.getUsedCopy().getName());
		assertEquals(BOARDS, countBoards());
		assertTrue("The damaged one is kept as it is", Arrays.equals(damagedContent, Files.readAllBytes(mOpener.getDamagedFile().toPath())));
		assertTrue("The copy, too", mOpener.getUsedCopy().exists());
		store("eng.later", 10); // It can be used
		close();

		open();
		assertFalse(mOpener.wasReplaced());
		assertEquals(BOARDS + 10, countBoards());
	}

	public void testNewestCopyIsDamagedToo() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		store("eng.new", 10);
		makeCopy(NOW + DatabaseCopies.PERIOD);
		close();
		damage(mFile);
		damage(DatabaseCopies.getCopies(mDirectory).get(0));

		open();
		assertEquals("Freetalk-20261228-100000.mv.db", mOpener.getUsedCopy().getName());
		assertEquals(BOARDS, countBoards());
	}

	/** Much of a damaged copy can still be read, also {@link plugins.Freetalk.database.h2.H2Database#getCommitCount()}. */
	public void testDamagedNewerCopyIsNotUsedAtEachStart() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		// What is newer than the first copy only exists in a copy whose table is empty although it should not be
		open();
		store("eng.new", BOARDS);
		makeCopy(NOW + DatabaseCopies.PERIOD);
		close();
		final File newest = DatabaseCopies.getCopies(mDirectory).get(0);
		deleteBoards(newest);
		assertTrue(H2Database.getCommitCount(newest) > H2Database.getCommitCount(DatabaseCopies.getCopies(mDirectory).get(1)));
		assertTrue(mFile.delete());

		open();
		assertTrue(mOpener.wasReplaced());
		assertFalse(mOpener.hasOldContent());
		assertEquals(BOARDS, countBoards());
		store("eng.later", 10);
		close();

		open();
		assertFalse("Only once", mOpener.wasReplaced());
		assertEquals(BOARDS + 10, countBoards());
	}

	/** All of it can be read, but Freetalk cannot use it. A copy tells whether this is because of the file. */
	public void testDamagedDescriptionOfTables() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		execute(mFile, "ALTER TABLE BOARD ALTER COLUMN OBJECT_CLASS RENAME TO OBJECT_CLASR");
		open();
		assertTrue(mOpener.wasReplaced());
		assertTrue(mOpener.getDamagedFile().exists());
		assertEquals(BOARDS, countBoards());
	}

	/** As if a bug of a new version of Freetalk prevented it from opening the database: It must not be replaced. */
	public void testNotReplacedIfCopyCannotBeOpenedEither() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		for(File file : new File[] { mFile, DatabaseCopies.getCopies(mDirectory).get(0) })
			execute(file, "ALTER TABLE BOARD ALTER COLUMN OBJECT_CLASS RENAME TO OBJECT_CLASR");
		try {
			open();
			fail();
		} catch(RuntimeException e) { }
		assertTrue(mFile.exists());
		assertEquals("Only the database and the directory of the copies", 2, mDirectory.list().length);
	}

	/** H2 can open a damaged file with the content of some time ago. Only one object is missing. */
	public void testSlightlyOlderContent() throws Exception {
		open();
		store("eng.board", BOARDS);
		close();
		final byte[] olderContent = Files.readAllBytes(mFile.toPath());
		open();
		store("eng.new", 1);
		makeCopy(NOW);
		close();
		Files.write(mFile.toPath(), olderContent);

		open();
		assertTrue(mOpener.wasReplaced());
		assertEquals("Freetalk-20261228-100000.mv.db", mOpener.getUsedCopy().getName());
		assertEquals(BOARDS + 1, countBoards());
	}

	/** The part of the file which contains the description of the tables is damaged. */
	public void testMissingTables() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		final byte[] content = Files.readAllBytes(mFile.toPath());
		for(String sql : new String[] { "DROP TABLE BOARD CASCADE", "DROP TABLE BOARD CASCADE; DROP TABLE ROW_COUNTS" }) {
			Files.write(mFile.toPath(), content);
			execute(mFile, sql);
			open();
			assertTrue(sql, mOpener.wasReplaced());
			assertEquals(sql, BOARDS, countBoards());
			assertTrue(mOpener.getDamagedFile() == null || mOpener.getDamagedFile().delete());
			close();
		}
	}

	private static void deleteBoards(File file) throws Exception {
		execute(file, "DELETE FROM BOARD");
	}

	/** Changes the file without Freetalk, so for example without updating the number of rows, as if a part of the file was damaged. */
	private static void execute(File file, String sql) throws Exception {
		final Properties login = new Properties();
		login.setProperty("user", "sa");
		login.setProperty("password", "");
		final Connection connection = new Driver().connect("jdbc:h2:" + file.getPath().replace(H2Database.FILE_EXTENSION, ""), login);
		try {
			connection.createStatement().execute(sql);
		} finally {
			connection.close();
		}
	}

	/** H2 opens it without an error, and there is no newer copy: It is used, and the user is told. */
	public void testOldContentWithoutCopy() throws Exception {
		open();
		store("eng.board", BOARDS);
		close();
		final byte[] old = Files.readAllBytes(mFile.toPath());
		open();
		store("eng.new", BOARDS);
		writeUserData();
		close();
		Files.write(mFile.toPath(), old);

		open();
		assertTrue(mOpener.wasReplaced());
		assertTrue(mOpener.hasOldContent());
		assertNull(mOpener.getDamagedFile());
		assertEquals(BOARDS, countBoards());
		assertEquals(1, mOpener.getUserDataFile().getPartsToRestore().size());
		writeUserData();
		close();

		open();
		assertFalse("Only once", mOpener.wasReplaced());
	}

	public void testDamagedWithoutCopy() throws Exception {
		open();
		store("eng.board", BOARDS);
		writeUserData();
		close();
		damage(mFile);

		open();
		assertTrue(mOpener.wasReplaced());
		assertNull(mOpener.getUsedCopy());
		assertTrue(countBoards() < BOARDS);
		assertEquals("The user data will be restored", 1, mOpener.getUserDataFile().getPartsToRestore().size());
		close();

		open();
		assertFalse("Only once", mOpener.wasReplaced());
	}

	private void writeUserData() throws IOException {
		mOpener.getUserDataFile().setDatabase(mOpener.getDatabase());
		final SimpleFieldSet content = new SimpleFieldSet(false);
		content.putSingle("Key", "Value");
		mOpener.getUserDataFile().write(content, Collections.<SimpleFieldSet>emptyList());
	}

	/** Every start must not find that a good database is old. */
	public void testNormalUse() throws Exception {
		for(int i = 0; i < 5; ++i) {
			open();
			assertFalse(mOpener.wasReplaced());
			store("eng.board" + i + ".", 30 * i);
			writeUserData();
			makeCopy(NOW + i * DatabaseCopies.PERIOD);
			if(i % 2 == 0)
				store("eng.later" + i + ".", 120);
			close();
		}
	}

	public void testMissing() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		assertTrue(mFile.delete());

		assertTrue(DatabaseOpener.canReplaceDatabase(mDirectory));
		open();
		assertTrue(mOpener.wasReplaced());
		assertNull(mOpener.getDamagedFile());
		assertEquals(BOARDS, countBoards());
	}

	/** It must neither be renamed nor replaced: The other process still uses it. */
	public void testOpenAlready() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		try {
			new DatabaseOpener(mDirectory, new Date(NOW));
			fail();
		} catch(RuntimeException e) { }
		assertEquals(BOARDS, countBoards());
		assertEquals("Only the database and the directory of the copies", 2, mDirectory.list().length);
	}

	/** The disk or the permissions are the problem, not the content. */
	public void testUnreadableFileIsNotReplaced() throws Exception {
		open();
		makeCopy(NOW);
		close();
		assertTrue(mFile.delete());
		assertTrue(mFile.mkdir()); // Cannot be read as a file, whatever the user may do
		try {
			open();
			fail();
		} catch(RuntimeException e) {
		} catch(IOException e) { }
		assertTrue(mFile.isDirectory());
		assertEquals(2, mDirectory.list().length);
	}

	/**
	 * Whatever is damaged: Either the boards are still there, because the damaged part of the file is not in use, or the copy is used. Freetalk
	 * must always start, and never with much less than that.
	 */
	public void testRandomDamage() throws Exception {
		open();
		store("eng.board", BOARDS);
		makeCopy(NOW);
		close();
		final File original = new File(mDirectory, "original");
		Files.copy(mFile.toPath(), original.toPath());

		open();
		assertFalse("Not damaged yet", mOpener.wasReplaced());
		close();

		final long firstSeed = new Random().nextLong();
		int replaced = 0;
		for(int i = 0; i < RANDOM_TESTS; ++i) {
			final long seed = firstSeed + i;
			final Random random = new Random(seed);
			Files.copy(original.toPath(), mFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
			final String damage = damageRandomly(random);
			try {
				open();
				if(mOpener.wasReplaced()) {
					++replaced;
					assertNotNull(mOpener.getUsedCopy());
					assertTrue(mOpener.getDamagedFile().delete());
					assertEquals(BOARDS, countBoards());
				} else
					assertEquals(BOARDS, countBoards());
				close();
			} catch(Throwable e) {
				throw new AssertionError(damage + ", seed " + seed + ", number " + i + ", " + replaced + " replaced before: " + e, e);
			}
		}
		System.out.println("Replaced " + replaced + " of " + RANDOM_TESTS);
		assertTrue(replaced > 0);
	}

	private String damageRandomly(Random random) throws IOException {
		final RandomAccessFile content = new RandomAccessFile(mFile, "rw");
		try {
			final long length = content.length();
			switch(random.nextInt(4)) {
				case 0:
					content.setLength((long)(random.nextDouble() * length));
					return "Length " + content.length() + " of " + length;
				case 1: { // Zeros, like after a power failure
					final byte[] zeros = new byte[4096 * (1 + random.nextInt(16))];
					content.seek((long)(random.nextDouble() * length) / 4096 * 4096);
					content.write(zeros);
					return zeros.length + " zeros before " + content.getFilePointer() + " of " + length;
				}
				case 2: { // Other data
					final byte[] bytes = new byte[1 + random.nextInt(20000)];
					random.nextBytes(bytes);
					content.seek((long)(random.nextDouble() * length));
					content.write(bytes);
					return bytes.length + " random bytes before " + content.getFilePointer() + " of " + length;
				}
				default: // Single bytes
					for(int i = 1 + random.nextInt(50); i > 0; --i) {
						content.seek((long)(random.nextDouble() * length));
						content.write(random.nextInt(256));
					}
					return "Single bytes";
			}
		} finally {
			content.close();
		}
	}

}
