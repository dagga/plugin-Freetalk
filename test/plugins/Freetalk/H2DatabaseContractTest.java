/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import plugins.Freetalk.database.h2.H2Database;

/** Runs the tests of the interface {@link plugins.Freetalk.database.Database} with {@link H2Database}. */
public final class H2DatabaseContractTest extends DatabaseContractTest {

	@Override protected Freetalk openFreetalk(String databaseFilename) {
		return openFreetalkWithH2(databaseFilename);
	}

	public void testDatabaseIsH2() {
		assertTrue(db instanceof H2Database);
	}

}
