/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTOwnIdentities;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.ui.web.CreateIdentityWizard.KeyUse;
import freenet.keys.FreenetURI;
import freenet.support.SimpleFieldSet;

/**
 * Tests {@link CreateIdentityWizard#getIdentityID(FreenetURI, FreenetURI)} and
 * {@link CreateIdentityWizard#getKeyUse(WoTIdentityManager, WoTOwnIdentities, String)}: The wizard must not let WoT "create" an
 * identity with the key of an existing one.
 */
public final class CreateIdentityWizardKeyTest extends DatabaseBasedTest {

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

	private static String usk(String ssk) {
		return ssk.replace("SSK@", "USK@").replace("/WoT", "/WebOfTrust/3");
	}

	/** WoT derives the ID from the insert URI: A request URI which does not match it does not matter. */
	public void testGetIdentityID() throws Exception {
		for(int i = 0; i < REQUEST_SSKS.length; ++i) {
			assertEquals(id(i), CreateIdentityWizard.getIdentityID(new FreenetURI(INSERT_SSKS[i]), new FreenetURI(REQUEST_SSKS[i])));
			assertEquals(id(i), CreateIdentityWizard.getIdentityID(new FreenetURI(INSERT_SSKS[i]),
				new FreenetURI(REQUEST_SSKS[(i + 1) % REQUEST_SSKS.length])));
			// As USK, like WoT shows them
			assertEquals(id(i), CreateIdentityWizard.getIdentityID(new FreenetURI(usk(INSERT_SSKS[i])),
				new FreenetURI(usk(REQUEST_SSKS[i]))));
		}
		// Not an insert URI: from the request URI
		assertEquals(id(1), CreateIdentityWizard.getIdentityID(new FreenetURI(REQUEST_SSKS[0]), new FreenetURI(REQUEST_SSKS[1])));
	}

	public void testGetKeyUse() throws Exception {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final WoTOwnIdentity own = new WoTOwnIdentity(id(0), new FreenetURI(REQUEST_SSKS[0]), new FreenetURI(INSERT_SSKS[0]), "own");
		own.initializeTransient(mFreetalk);
		own.storeWithoutCommit();
		final WoTIdentity known = new WoTIdentity(id(1), new FreenetURI(REQUEST_SSKS[1]), "known");
		known.initializeTransient(mFreetalk);
		Persistent.checkedCommit(db, this);
		known.storeAndCommit();

		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Message", "OwnIdentities");
		reply.putOverwrite("Identity0", id(0));
		reply.putOverwrite("Nickname0", "own");
		reply.putOverwrite("Identity1", id(2)); // Not imported by Freetalk, e.g. without the Freetalk context
		reply.putOverwrite("Nickname1", "other");
		final WoTOwnIdentities wot = WoTOwnIdentities.parse(reply);

		assertEquals(KeyUse.OWN_IDENTITY, CreateIdentityWizard.getKeyUse(identityManager, wot, id(0)));
		assertEquals(KeyUse.KNOWN_IDENTITY, CreateIdentityWizard.getKeyUse(identityManager, wot, id(1)));
		assertEquals(KeyUse.WOT_OWN_IDENTITY, CreateIdentityWizard.getKeyUse(identityManager, wot, id(2)));
		assertEquals(KeyUse.NONE, CreateIdentityWizard.getKeyUse(identityManager, wot, id(3)));
		assertEquals(KeyUse.NONE, CreateIdentityWizard.getKeyUse(identityManager, null, id(2))); // WoT did not answer
		assertEquals(KeyUse.OWN_IDENTITY, CreateIdentityWizard.getKeyUse(identityManager, null, id(0)));
	}
}
