/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import junit.framework.TestCase;

import plugins.Freetalk.db4o.reflect.ReflectClass;
import plugins.Freetalk.db4o.reflect.ReflectField;
import plugins.Freetalk.db4o.reflect.jdk.JdkReflector;

/**
 * Tests that the db4o of Freetalk does not set the fields of java.lang.Enum, see relocateDb4oSources
 * in build.gradle: db4o reads the stored fields of an enum constant into the constant when it opens
 * the database. Java 26 warns when reflection changes the final fields name and ordinal, a later
 * Java will deny it, see JEP 500 "Prepare to Make Final Mean Final".
 */
public final class Db4oEnumFieldsTest extends TestCase {

	private static enum TestEnum {
		A,
		B
	}

	private static final class TestClass {
		String mValue = "before";
	}

	private final JdkReflector mReflector = new JdkReflector(getClass().getClassLoader());

	private ReflectField field(Class<?> c, String name) {
		final ReflectClass reflectClass = mReflector.forClass(c);
		final ReflectField field = reflectClass.getDeclaredField(name);
		assertNotNull(name, field);
		return field;
	}

	public void testFieldsOfEnumAreNotSet() {
		field(Enum.class, "name").set(TestEnum.A, "B");
		field(Enum.class, "ordinal").set(TestEnum.A, 1);

		assertEquals("A", TestEnum.A.name());
		assertEquals(0, TestEnum.A.ordinal());
		assertSame(TestEnum.A, TestEnum.valueOf("A"));
	}

	/** The fields of other classes are still set. */
	public void testOtherFieldsAreSet() {
		final TestClass object = new TestClass();
		field(TestClass.class, "mValue").set(object, "after");
		assertEquals("after", object.mValue);
	}
}
