/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import freenet.support.JarClassLoader;
import freenet.support.io.FileUtil;
import junit.framework.TestCase;

/**
 * Tests that the H2 database engine which build.gradle bundles in the JAR works when the class
 * loader of plugins loads it, without the directory META-INF of H2, see the task bundleH2.
 */
public final class H2BundleTest extends TestCase {

	/**
	 * The class loader which the node uses for plugins. It asks its parent first, which is always
	 * the class path. That of the node does not contain H2, but that of the tests does because it
	 * contains the test JAR. So this doesn't ask the parent for H2.
	 */
	private static final class H2ClassLoader extends JarClassLoader {
		H2ClassLoader(File jar) throws IOException {
			super(jar);
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			if(!name.startsWith("org.h2."))
				return super.loadClass(name, resolve);

			synchronized(getClassLoadingLock(name)) {
				Class<?> result = findLoadedClass(name);
				if(result == null)
					result = findClass(name);
				if(resolve)
					resolveClass(result);
				return result;
			}
		}

		@Override
		public URL getResource(String name) {
			return findResource(name);
		}
	}

	private H2ClassLoader mClassLoader;
	private Driver mDriver;
	private File mDirectory;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("H2BundleTest").toFile();
		mClassLoader = new H2ClassLoader(new File(System.getProperty("FT_test_jar")));
		mDriver = (Driver)mClassLoader.loadClass("org.h2.Driver").getConstructor().newInstance();
	}

	@Override
	protected void tearDown() throws Exception {
		// The class registers itself at java.sql.DriverManager when it is loaded.
		if(mDriver != null)
			mDriver.getClass().getMethod("unload").invoke(null);
		if(mClassLoader != null)
			mClassLoader.close();
		FileUtil.removeAll(mDirectory);
		super.tearDown();
	}

	private Connection connect() throws Exception {
		return mDriver.connect("jdbc:h2:file:" + new File(mDirectory, "test").getAbsolutePath(),
			new Properties());
	}

	public void testDatabaseFile() throws Exception {
		assertSame(mClassLoader, mDriver.getClass().getClassLoader());

		try(Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.execute(
				"CREATE TABLE Message(ID BIGINT PRIMARY KEY, Title VARCHAR NOT NULL)");
			try(PreparedStatement insert =
					connection.prepareStatement("INSERT INTO Message VALUES(?, ?)")) {
				insert.setLong(1, 123);
				insert.setString(2, "Title \u20ac");
				assertEquals(1, insert.executeUpdate());
			}
		}
		assertTrue(new File(mDirectory, "test.mv.db").isFile());

		try(Connection connection = connect(); Statement statement = connection.createStatement();
				ResultSet row = statement.executeQuery("SELECT ID, Title FROM Message")) {
			assertTrue(row.next());
			assertEquals(123, row.getLong(1));
			assertEquals("Title \u20ac", row.getString(2));
			assertFalse(row.next());
		}

		// Fails on Windows if H2 did not close the files.
		for(File file : mDirectory.listFiles())
			assertTrue(file.getName(), file.delete());
	}

	public void testVersion() throws Exception {
		try(Connection connection = connect(); Statement statement = connection.createStatement();
				ResultSet version = statement.executeQuery("SELECT H2VERSION()")) {
			assertTrue(version.next());
			assertEquals("2.6.260", version.getString(1));
		}
	}

	/** The resources of H2, e.g. its error messages, are in the file data.zip in the JAR. */
	public void testResources() throws Exception {
		try(Connection connection = connect(); Statement statement = connection.createStatement();
				ResultSet help = statement.executeQuery("HELP SELECT")) {
			assertTrue(help.next());
		}
	}

	/** This file of H2 is for java.sql.DriverManager, which is not needed to use H2. */
	public void testServiceIsNotBundled() {
		assertNull(mClassLoader.getResource("META-INF/services/java.sql.Driver"));
	}
}
