/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.lang.reflect.Field;
import java.sql.Connection;

import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.database.h2.H2Database;
import freenet.keys.FreenetURI;

/** After a commit failed, for example because the disk was full, Freetalk must continue to work with what was committed before. */
public final class FailedCommitTest extends DatabaseBasedTest {

	@Override protected Freetalk openFreetalk(String databaseFilename) {
		return openFreetalkWithH2(databaseFilename);
	}

	/** Closes the database like H2 does it if it cannot write. Everything fails until the next rollback. */
	private void breakDatabase() throws Exception {
		final Field connection = H2Database.class.getDeclaredField("mConnection");
		connection.setAccessible(true);
		((Connection)connection.get(db)).createStatement().execute("SHUTDOWN IMMEDIATELY");
	}

	public void testConfiguration() throws Exception {
		final Configuration config = mFreetalk.getConfig();
		config.set("test", "old");
		config.storeAndCommit();

		config.set("test", "lost");
		breakDatabase();
		try {
			config.storeAndCommit();
			fail();
		} catch(RuntimeException e) { }
		assertEquals("old", config.getString("test"));

		config.set("test", "new");
		config.storeAndCommit();
		reopenDatabase();
		assertEquals("new", mFreetalk.getConfig().getString("test"));
	}

	public void testIdentity() throws Exception {
		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "nickname");
		identity.initializeTransient(mFreetalk);
		breakDatabase();
		try {
			identity.storeAndCommit();
			fail();
		} catch(RuntimeException e) { }
		assertFalse(db.isStored(identity));
		identity.storeAndCommit();
		assertTrue(db.isStored(identity));
	}

}
