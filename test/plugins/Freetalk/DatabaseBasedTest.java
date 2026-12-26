/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static java.lang.Math.abs;

import java.io.File;

import junit.framework.TestCase;
import java.util.Random;

import org.junit.Ignore;

import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.h2.H2Database;

import freenet.crypt.DummyRandomSource;

/**
 * A JUnit <code>TestCase</code> which opens a database in setUp() and closes it in tearDown().
 * The filename of the database is chosen as the name of the test function currently run plus a
 * random number, and the file is deleted after the database has been closed.
 * When setting up the test, it is assured that the database file does not exist.
 * 
 * The database can be accessed through the member variable <code>db</code>.
 * The library which stores it is chosen in {@link #openFreetalk(String)} only.
 * 
 * You have to call super.setUp() and super.tearDown() if you override one of those methods.
 * 
 * TODO: Code quality: Rename to AbstractJUnit3Test to reflect its purpose as base-class for most
 * tests and partly match the naming of the similar WoT class. Also adapt the above JavaDoc to that.
 * 
 * @author xor
 */
@Ignore("Is abstract.")
public abstract class DatabaseBasedTest extends TestCase {

	private static final boolean USE_H2 = !"db4o".equals(System.getProperty("FT_test_database"));

	protected Freetalk mFreetalk;

	private String mDatabaseFilename;

	/**
	 * The database used by this test.
	 */
	protected Database db;

	/** A weak PRNG the seed of which will be shown on stdout so you can reproduce failing tests. */
	protected DummyRandomSource mRandom;

	/**
	 * @return Returns the filename of the database. This is the name of the current test function plus ".db4o".
	 */
	public String getDatabaseFilename() {
		return mDatabaseFilename;
	}

	/**
	 * Creates the Freetalk of the test, which opens the database, and creates the database if it does not exist. All instances which use
	 * the database of the test are created here: Override this, and {@link #getDatabaseFiles()}, to run a test with a different
	 * implementation of {@link Database}. The default one is {@link H2Database}, or db4o if the system property "FT_test_database" is "db4o".
	 */
	protected Freetalk openFreetalk(String databaseFilename) {
		return USE_H2 ? openFreetalkWithH2(databaseFilename) : new Freetalk(databaseFilename);
	}

	protected static final Freetalk openFreetalkWithH2(String databaseFilename) {
		return new Freetalk(H2Database.open(new File(databaseFilename + H2Database.FILE_EXTENSION), PersistentClasses.CLASSES));
	}

	/** @return The files in which the database is stored: They must not exist before the test, and are deleted after it. */
	protected File[] getDatabaseFiles() {
		return new File[] { new File(getDatabaseFilename()), new File(getDatabaseFilename() + H2Database.FILE_EXTENSION) };
	}

	/**
	 * You have to call super.setUp() if you override this method.
	 */
	@Override protected void setUp() throws Exception {
		super.setUp();
		
		Long seed = null; // Insert a seed here to re-run with it.
		mRandom = new DummyRandomSource(seed != null ? seed : (seed = new Random().nextLong()));
		System.out.println(this + " Random seed: " + seed);
		
		// Use a fresh Random to not obey the seed when generating the filename to ensure re-running
		// with the same seed will not cause collision with the file of the last run.
		mDatabaseFilename = getName() + abs(new Random().nextLong()) + ".db4o";
		
		for(File databaseFile : getDatabaseFiles()) {
			if(databaseFile.exists())
				throw new RuntimeException("Database file exists already: " + databaseFile);
			databaseFile.deleteOnExit(); // Safeguard against tearDown() not being called.
		}

		mFreetalk = openFreetalk(getDatabaseFilename());
		db = mFreetalk.getDatabase();
		
		// Test if the developer has correctly configured his test launcher to set the
		// is_FT_unit_test system property which is the backened of Configuration.IS_UNIT_TEST.
		// We do this here instead of in a class ConfigurationTest because the most likely place
		// where one might forget to set the property is when launching tests through the IDE to
		// be able to repeat a single failing test in a debugger - and that single test won't be
		// ConfigurationTest.
		// This class here however is the base class of most Freetalk unit tests so it is likely
		// that we will catch failure to set the property.
		assertTrue("Please launch the JVM with -Dis_FT_unit_test=true for all unit tests!",
			Configuration.IS_UNIT_TEST);
	}

	/**
	 * You have to call super.tearDown() if you override this method. 
	 */
	@Override protected void tearDown() throws Exception {
		super.tearDown();
		
		db.close();
		db = null;
		for(File databaseFile : getDatabaseFiles())
			databaseFile.delete(); // Also done by Java's deleteOnExit() via setUp()
	}

	/**
	 * Closes the database and opens it again with a new {@link Freetalk}, like a restart of Freetalk: The objects are read from the
	 * database again. Objects which were obtained before must be obtained again.
	 */
	protected void reopenDatabase() {
		db.close();
		mFreetalk = openFreetalk(getDatabaseFilename());
		db = mFreetalk.getDatabase();
	}

}
