/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

/** Runs the {@link DatabaseContractTest} with {@link Db4oDatabase}. */
public final class Db4oDatabaseContractTest extends DatabaseContractTest {

	@Override protected Freetalk openFreetalk(String databaseFilename) {
		return new Freetalk(databaseFilename);
	}

	public void testDatabaseIsDb4o() {
		assertTrue(db instanceof Db4oDatabase);
	}

}
