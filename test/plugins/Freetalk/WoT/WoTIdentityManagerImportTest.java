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
import plugins.Freetalk.db4o.events.Event4;
import plugins.Freetalk.db4o.events.EventArgs;
import plugins.Freetalk.db4o.events.EventListener4;
import plugins.Freetalk.db4o.events.EventRegistry;
import plugins.Freetalk.db4o.events.EventRegistryFactory;
import plugins.Freetalk.db4o.events.ObjectEventArgs;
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

	/**
	 * An identity which is in the database as own identity and listed as a non-own one is kept as own identity: Own identities are
	 * never deleted automatically, see {@link IdentityGarbageCollectionPolicy}. The batch import does not stop at it.
	 */
	public void testOwnIdentityListedAsNonOwnIsKept() throws Exception {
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
		final List<Listed> listed = new ArrayList<Listed>(identities);
		listed.add(2, new Listed(id, requestURI, "owner"));
		mIdentityManager.importIdentities(snapshot(listed));

		assertImported(identities);
		assertEquals(5, mIdentityManager.countKnownIdentities()); // Not own identities
		assertEquals(1, mIdentityManager.ownIdentityIterator().size());
		assertTrue(mIdentityManager.getIdentity(id) instanceof WoTOwnIdentity);
	}

	/**
	 * The import does not hold the lock of the identity manager during the whole import: the web interface, which needs it on every
	 * page, gets it meanwhile.
	 * Imports at least 5 batches, so the test thread has 4 pauses to get the lock: on Windows its Thread.sleep(1) lasts about 15 ms,
	 * and with a single pause of 20 ms it missed it on a slow CI machine.
	 */
	public void testOtherThreadsGetTheLockDuringTheImport() throws Exception {
		final List<Listed> identities = randomIdentities(5 * WoTIdentityManager.IMPORT_BATCH_SIZE);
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

	/** Counts the commits of the database. */
	private AtomicInteger countCommits() {
		final AtomicInteger commits = new AtomicInteger();
		EventRegistryFactory.forObjectContainer(db).committed().addListener(new EventListener4() {
			@Override public void onEvent(Event4 e, EventArgs args) {
				commits.incrementAndGet();
			}
		});
		return commits;
	}

	/**
	 * The import commits once per batch, not once per identity: Each commit syncs the database to the disk and holds the lock of db4o
	 * meanwhile, which the pages of the web interface need.
	 */
	public void testImportCommitsInBatches() throws Exception {
		final List<Listed> identities = randomIdentities(3 * WoTIdentityManager.IMPORT_BATCH_SIZE + 10);
		final WoTScoreSnapshot snapshot = snapshot(identities);
		final AtomicInteger commits = countCommits();
		mIdentityManager.importIdentities(snapshot);

		assertImported(identities);
		assertEquals(identities.size(), getLastIdentityFetchIDs().size());
		// At least 4 batches. A batch also ends after some time, so a slow computer makes more of them.
		assertTrue("Commits: " + commits.get(), commits.get() >= 4);
		assertTrue("Commits: " + commits.get(), commits.get() <= identities.size() / 10);
	}

	/**
	 * If the transaction of a batch fails, its identities are imported one by one: Only the one which fails is not imported, and it is
	 * left out of mLastIdentityFetchIDs so the next poll tries again.
	 */
	public void testFailingBatchIsImportedOneByOne() throws Exception {
		final List<Listed> identities = randomIdentities(60);
		final Listed poison = randomIdentity("poison");
		identities.add(30, poison);
		final EventRegistry events = EventRegistryFactory.forObjectContainer(db);
		events.creating().addListener(new EventListener4() {
			@Override public void onEvent(Event4 e, EventArgs args) {
				final Object object = ((ObjectEventArgs)args).object();
				if(object instanceof WoTIdentity && ((WoTIdentity)object).getNickname().equals("poison"))
					throw new RuntimeException("Storing the poison fails");
			}
		});

		mIdentityManager.importIdentities(snapshot(identities));

		identities.remove(poison);
		assertImported(identities);
		assertEquals(identities.size(), mIdentityManager.countKnownIdentities());
		try {
			mIdentityManager.getIdentity(poison.id);
			fail("The identity whose storing failed is in the database");
		} catch(NoSuchIdentityException e) {
			// Expected
		}
		final HashSet<String> lastIDs = getLastIdentityFetchIDs();
		assertEquals(identities.size(), lastIDs.size());
		assertFalse(lastIDs.contains(poison.id));
	}
}
