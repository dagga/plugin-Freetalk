/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import junit.framework.TestCase;

/** Tests what the database needs of the classes in {@link PersistentClasses}. */
public final class PersistentClassesTest extends TestCase {

	/** The list contains all subclasses of {@link Persistent} in the JAR. */
	public void testListIsComplete() throws Exception {
		final Set<String> found = new TreeSet<String>();
		final ZipFile jar = new ZipFile(System.getProperty("FT_test_jar"));
		try {
			for(ZipEntry entry : Collections.list(jar.entries())) {
				final String name = entry.getName();
				if(!name.startsWith("plugins/Freetalk/") || name.startsWith("plugins/Freetalk/db4o/") || !name.endsWith(".class"))
					continue;
				final Class<?> c = Class.forName(name.substring(0, name.length() - ".class".length()).replace('/', '.'), false,
					getClass().getClassLoader());
				if(Persistent.class.isAssignableFrom(c))
					found.add(c.getName());
			}
		} finally {
			jar.close();
		}

		final Set<String> listed = new TreeSet<String>();
		for(Class<?> c : PersistentClasses.CLASSES)
			listed.add(c.getName());
		assertEquals(found, listed);
	}

	/** The database creates the objects with this constructor, and then sets the fields. */
	public void testClassesHaveAConstructorWithoutParameters() throws Exception {
		for(Class<? extends Persistent> c : PersistentClasses.CLASSES) {
			if(!Modifier.isAbstract(c.getModifiers()))
				c.getDeclaredConstructor(); // Throws if there is none
		}
	}

	/** The simple name of a class is its name in the database. */
	public void testSimpleNamesAreUnique() {
		final Set<String> names = new HashSet<String>();
		for(Class<?> c : PersistentClasses.CLASSES)
			assertTrue("Two classes have the name " + c.getSimpleName(), names.add(c.getSimpleName()));
	}

}
