/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.util.Map;

import freenet.support.JarClassLoader;
import freenet.support.io.FileUtil;
import junit.framework.TestCase;

/**
 * Tests that MVStore, which build.gradle bundles in the JAR, works when the class loader of plugins
 * loads it, without its directory META-INF, see the task bundleMVStore.
 */
public final class MVStoreBundleTest extends TestCase {

	/**
	 * The class loader which the node uses for plugins. It asks its parent first, which is always
	 * the class path. That of the node does not contain MVStore, but that of the tests does because
	 * it contains the test JAR. So this doesn't ask the parent for MVStore.
	 */
	private static final class MVStoreClassLoader extends JarClassLoader {
		MVStoreClassLoader(File jar) throws IOException {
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

	private MVStoreClassLoader mClassLoader;
	private Class<?> mStoreClass;
	private File mDirectory;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		mDirectory = Files.createTempDirectory("MVStoreBundleTest").toFile();
		mClassLoader = new MVStoreClassLoader(new File(System.getProperty("FT_test_jar")));
		mStoreClass = mClassLoader.loadClass("org.h2.mvstore.MVStore");
	}

	@Override
	protected void tearDown() throws Exception {
		if(mClassLoader != null)
			mClassLoader.close();
		FileUtil.removeAll(mDirectory);
		super.tearDown();
	}

	private Object open(File file) throws Exception {
		return mStoreClass.getMethod("open", String.class).invoke(null, file.getAbsolutePath());
	}

	@SuppressWarnings("unchecked")
	private Map<Long, String> openMap(Object store) throws Exception {
		return (Map<Long, String>)mStoreClass.getMethod("openMap", String.class).invoke(store, "Titles");
	}

	private void close(Object store) throws Exception {
		mStoreClass.getMethod("close").invoke(store);
	}

	public void testDatabaseFile() throws Exception {
		assertSame(mClassLoader, mStoreClass.getClassLoader());
		final File file = new File(mDirectory, "test.mv");

		Object store = open(file);
		openMap(store).put(123L, "Title \u20ac");
		close(store);

		store = open(file);
		final Map<Long, String> titles = openMap(store);
		assertEquals(1, titles.size());
		assertEquals("Title \u20ac", titles.get(123L));
		close(store);

		assertTrue(file.delete()); // Fails on Windows if MVStore did not close it.
	}

	public void testVersion() throws Exception {
		assertEquals("2.6.260", mClassLoader.loadClass("org.h2.engine.Constants")
			.getField("VERSION").get(null));
	}

	public void testMetaInfIsNotBundled() throws Exception {
		assertNull(mClassLoader.getResource("META-INF/versions/21/org/h2/util/Utils21.class"));
	}
}
