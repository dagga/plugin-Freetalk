/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;
import freenet.support.SimpleFieldSet;

/**
 * Tests {@link WoTIdentityManager#importIdentities(WoTScoreSnapshot)}, which stores the identities of a poll of WoT which are not in
 * the database. After a restart or a rebuild of WoT, a poll lists thousands of them.
 */
public final class WoTIdentityManagerImportTest extends DatabaseBasedTest {

	private static final String OWN_ID = "own";

	/** An identity as WoT lists it in its reply to {@code GetIdentitiesByScore}. */
	private static final class Listed {
		final String id;
		final FreenetURI requestURI;
		final String nickname;

		Listed(String id, FreenetURI requestURI, String nickname) {
			this.id = id;
			this.requestURI = requestURI;
			this.nickname = nickname;
		}
	}

	private WoTIdentityManager mIdentityManager;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();
	}

	private Listed randomIdentity(String nickname) {
		final InsertableClientSSK key = InsertableClientSSK.createRandom(mRandom, "WebOfTrust");
		final FreenetURI requestURI = key.getURI();
		return new Listed(WoTIdentity.getIDFromURI(requestURI), requestURI, nickname);
	}

	private List<Listed> randomIdentities(int amount) {
		final ArrayList<Listed> result = new ArrayList<Listed>(amount);
		for(int i = 0; i < amount; ++i)
			result.add(randomIdentity("nick" + i));
		return result;
	}

	/** Builds a snapshot in which {@link #OWN_ID} gives a positive score to the given identities. */
	private static WoTScoreSnapshot snapshot(List<Listed> identities) throws Exception {
		final SimpleFieldSet positive = new SimpleFieldSet(true);
		positive.putOverwrite("Message", "Identities");
		int i = 0;
		for(Listed identity : identities) {
			positive.putOverwrite("Identity" + i, identity.id);
			positive.putOverwrite("RequestURI" + i, identity.requestURI.toString());
			positive.putOverwrite("Nickname" + i, identity.nickname);
			positive.putOverwrite("Score" + i, "10");
			positive.putOverwrite("Trust" + i, "null");
			++i;
		}
		positive.put("Amount", i);
		final SimpleFieldSet negative = new SimpleFieldSet(true);
		negative.putOverwrite("Message", "Identities");
		negative.put("Amount", 0);

		final WoTScoreSnapshot snapshot = new WoTScoreSnapshot();
		snapshot.addReply(OWN_ID, positive);
		snapshot.addReply(OWN_ID, negative);
		return snapshot;
	}

	@SuppressWarnings("unchecked")
	private HashSet<String> getLastIdentityFetchIDs() throws Exception {
		final Field field = WoTIdentityManager.class.getDeclaredField("mLastIdentityFetchIDs");
		field.setAccessible(true);
		synchronized(mIdentityManager) {
			return (HashSet<String>)field.get(mIdentityManager);
		}
	}

	private void assertImported(List<Listed> identities) throws NoSuchIdentityException {
		for(Listed listed : identities) {
			final WoTIdentity stored = mIdentityManager.getIdentity(listed.id);
			assertFalse(stored instanceof WoTOwnIdentity);
			assertEquals(listed.nickname, stored.getNickname());
			assertEquals(listed.requestURI, stored.getRequestURI());
		}
	}

	public void testImportsAllNewIdentities() throws Exception {
		final List<Listed> identities = randomIdentities(150);
		mIdentityManager.importIdentities(snapshot(identities));

		assertEquals(identities.size(), mIdentityManager.countKnownIdentities());
		assertImported(identities);
		final HashSet<String> expectedIDs = new HashSet<String>();
		for(Listed listed : identities)
			expectedIDs.add(listed.id);
		assertEquals(expectedIDs, getLastIdentityFetchIDs());
	}

	public void testImportingAgainAddsOnlyTheNewIdentities() throws Exception {
		final List<Listed> identities = randomIdentities(40);
		mIdentityManager.importIdentities(snapshot(identities.subList(0, 25)));
		assertEquals(25, mIdentityManager.countKnownIdentities());

		// The next poll lists the same ones and 15 new ones: no duplicate
		mIdentityManager.importIdentities(snapshot(identities));
		assertEquals(40, mIdentityManager.countKnownIdentities());
		assertImported(identities);
		assertEquals(40, getLastIdentityFetchIDs().size());

		// After a restart, mLastIdentityFetchIDs is empty: the identities are looked up in the database and not imported twice
		reopenDatabase();
		mIdentityManager = mFreetalk.getIdentityManager();
		mIdentityManager.importIdentities(snapshot(identities));
		assertEquals(40, mIdentityManager.countKnownIdentities());
		assertImported(identities);
	}

	/** An identity whose import fails is left out of mLastIdentityFetchIDs, so the next poll tries again, and does not stop the others. */
	public void testFailedIdentityIsRetriedByTheNextPoll() throws Exception {
		final List<Listed> identities = randomIdentities(30);
		// Valid for WoT, invalid for Freetalk: WoTIdentity refuses it.
		final Listed invalid = randomIdentity("in@valid");
		final ArrayList<Listed> listed = new ArrayList<Listed>(identities);
		listed.add(10, invalid);

		mIdentityManager.importIdentities(snapshot(listed));
		assertEquals(30, mIdentityManager.countKnownIdentities());
		assertImported(identities);
		try {
			mIdentityManager.getIdentity(invalid.id);
			fail("The identity with the invalid nickname was imported");
		} catch(NoSuchIdentityException e) {
			// Expected
		}
		final HashSet<String> lastIDs = getLastIdentityFetchIDs();
		assertEquals(30, lastIDs.size());
		assertFalse(lastIDs.contains(invalid.id));
	}

	/** An identity which is in the database as own identity and listed as a non-own one is replaced by a non-own identity. */
	public void testOwnIdentityListedAsNonOwnIsReplaced() throws Exception {
		final InsertableClientSSK key = InsertableClientSSK.createRandom(mRandom, "WebOfTrust");
		final FreenetURI requestURI = key.getURI();
		final String id = WoTIdentity.getIDFromURI(requestURI);
		final WoTOwnIdentity own = new WoTOwnIdentity(id, requestURI, key.getInsertURI(), "owner");
		own.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			own.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}

		final List<Listed> identities = randomIdentities(5);
		identities.add(new Listed(id, requestURI, "owner"));
		mIdentityManager.importIdentities(snapshot(identities));

		assertImported(identities);
		assertEquals(6, mIdentityManager.countKnownIdentities());
		assertEquals(0, mIdentityManager.ownIdentityIterator().size());
	}

	/**
	 * The import does not hold the lock of the identity manager during the whole import: the web interface, which needs it on every
	 * page, gets it meanwhile.
	 */
	public void testOtherThreadsGetTheLockDuringTheImport() throws Exception {
		final List<Listed> identities = randomIdentities(400);
		final WoTScoreSnapshot snapshot = snapshot(identities);
		final AtomicBoolean importFinished = new AtomicBoolean(false);
		final AtomicInteger acquiredDuringImport = new AtomicInteger();

		final Thread importer = new Thread() {
			@Override public void run() {
				try {
					mIdentityManager.importIdentities(snapshot);
				} finally {
					importFinished.set(true);
				}
			}
		};
		importer.start();
		while(!importFinished.get()) {
			synchronized(mIdentityManager) {
				if(!importFinished.get() && mIdentityManager.countKnownIdentities() > 0)
					acquiredDuringImport.incrementAndGet();
			}
			Thread.sleep(1);
		}
		importer.join();

		assertEquals(identities.size(), mIdentityManager.countKnownIdentities());
		assertTrue("The lock was never available during the import", acquiredDuringImport.get() > 0);
	}
}
