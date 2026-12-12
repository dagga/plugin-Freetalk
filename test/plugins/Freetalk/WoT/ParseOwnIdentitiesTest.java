/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.HashSet;
import java.util.Set;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Freetalk;
import freenet.keys.FreenetURI;
import freenet.support.SimpleFieldSet;

/**
 * Tests {@link WoTIdentityManager#parseOwnIdentities(SimpleFieldSet)}: Freetalk imports only the own identities of WoT which have the
 * Freetalk context, and does not add it to the others, since WoT publishes it: the user chooses them on the log-in page.
 */
public final class ParseOwnIdentitiesTest extends DatabaseBasedTest {

	private static final String[] REQUEST_SSKS = {
		"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
		"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
		"SSK@OHIaAMNpKIgdbkWPCOb9phCQoa015NAoiA0ud-9a4TM,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQACAAE/WoT",
		"SSK@VMFi2tyuli54KgLNmMHz4k-XHKlNhlDVGOCFdLL5VRU,00v-jVRVF8P5xrd3kuiAWXHN7RPDxb5kJP9Z8XUqe~A,AQACAAE/WoT"
	};

	private static final String[] INSERT_SSKS = {
		"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
		"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
		"SSK@RGNZ2LrmnS3DjX5DfpUfDpaqWnMmaLBVH9X8uB9CgRc,5Jp16w6-yS~AiQweFljj-gJck0AYxzu-Nfs6BjKXPsk,AQECAAE/WoT",
		"SSK@XjHet73nz3vIKRHc-Km8GtWCEMuzo6AEMIw16Pft6HA,00v-jVRVF8P5xrd3kuiAWXHN7RPDxb5kJP9Z8XUqe~A,AQECAAE/WoT"
	};

	private static String id(int i) throws Exception {
		return WoTIdentity.getIDFromURI(new FreenetURI(REQUEST_SSKS[i]));
	}

	private Set<String> storedOwnIdentityIDs() {
		final HashSet<String> result = new HashSet<String>();
		for(WoTOwnIdentity identity : mFreetalk.getIdentityManager().ownIdentityIterator())
			result.add(identity.getID());
		return result;
	}

	public void testOnlyOwnIdentitiesWithTheFreetalkContextAreImported() throws Exception {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		// Imported before, without the context: it stays imported
		final WoTOwnIdentity legacy = new WoTOwnIdentity(id(3), new FreenetURI(REQUEST_SSKS[3]), new FreenetURI(INSERT_SSKS[3]),
			"legacy");
		legacy.initializeTransient(mFreetalk);
		legacy.storeAndCommit();

		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Message", "OwnIdentities");
		final String[] nicknames = { "withContext", "withoutContext", "", "legacy" };
		for(int i = 0; i < 4; ++i) {
			reply.putOverwrite("Identity" + i, id(i));
			reply.putOverwrite("RequestURI" + i, REQUEST_SSKS[i]);
			reply.putOverwrite("InsertURI" + i, INSERT_SSKS[i]);
			reply.putOverwrite("Nickname" + i, nicknames[i]);
			reply.putOverwrite("Contexts" + i + ".Context0", "Introduction");
		}
		reply.putOverwrite("Contexts0.Context1", Freetalk.WOT_CONTEXT);
		reply.putOverwrite("Contexts2.Context1", Freetalk.WOT_CONTEXT); // No nickname yet, e.g. being restored: not imported
		reply.put("Amount", 4);

		identityManager.parseOwnIdentities(reply);

		final HashSet<String> expected = new HashSet<String>();
		expected.add(id(0));
		expected.add(id(3));
		assertEquals(expected, storedOwnIdentityIDs());
		assertEquals("withContext", identityManager.getOwnIdentity(id(0)).getNickname());

		// The user chose to use it with Freetalk: WoT then lists it with the context
		reply.putOverwrite("Contexts1.Context1", Freetalk.WOT_CONTEXT);
		identityManager.parseOwnIdentities(reply);
		expected.add(id(1));
		assertEquals(expected, storedOwnIdentityIDs());
	}
}
