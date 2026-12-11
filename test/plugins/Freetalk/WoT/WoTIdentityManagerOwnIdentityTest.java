/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import freenet.keys.FreenetURI;
import freenet.keys.InsertableClientSSK;

/**
 * Tests {@link WoTIdentityManager#getOwnIdentity(String)} and {@link WoTIdentityManager#getOwnIdentityWithoutLock(String)}, which the
 * web interface uses on every page.
 */
public final class WoTIdentityManagerOwnIdentityTest extends DatabaseBasedTest {

	private WoTIdentityManager mIdentityManager;
	private WoTOwnIdentity mOwnIdentity;
	private WoTIdentity mIdentity;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();

		InsertableClientSSK key = InsertableClientSSK.createRandom(mRandom, "WebOfTrust");
		mOwnIdentity = new WoTOwnIdentity(WoTIdentity.getIDFromURI(key.getURI()), key.getURI(), key.getInsertURI(), "owner");
		key = InsertableClientSSK.createRandom(mRandom, "WebOfTrust");
		final FreenetURI requestURI = key.getURI();
		mIdentity = new WoTIdentity(WoTIdentity.getIDFromURI(requestURI), requestURI, "other");
		synchronized(Persistent.transactionLock(db)) {
			for(WoTIdentity identity : new WoTIdentity[] { mOwnIdentity, mIdentity }) {
				identity.initializeTransient(mFreetalk);
				identity.storeWithoutCommit();
			}
			Persistent.checkedCommit(db, this);
		}
	}

	private void assertNoOwnIdentity(String id, boolean withoutLock) {
		try {
			if(withoutLock)
				mIdentityManager.getOwnIdentityWithoutLock(id);
			else
				mIdentityManager.getOwnIdentity(id);
			fail("Not an own identity: " + id);
		} catch(NoSuchIdentityException e) {
			// Expected
		}
	}

	public void testGetOwnIdentity() throws Exception {
		assertSame(mOwnIdentity, mIdentityManager.getOwnIdentity(mOwnIdentity.getID()));
		assertNoOwnIdentity(mIdentity.getID(), false);
		assertNoOwnIdentity("unknown", false);
	}

	public void testGetOwnIdentityWithoutLock() throws Exception {
		assertSame(mOwnIdentity, mIdentityManager.getOwnIdentityWithoutLock(mOwnIdentity.getID()));
		assertNoOwnIdentity(mIdentity.getID(), true);
		assertNoOwnIdentity("unknown", true);
	}

	/** The web interface gets the own identity of the session while another thread holds the lock of the identity manager for long. */
	public void testGetOwnIdentityWithoutLockWhileTheLockIsHeld() throws Exception {
		final CountDownLatch locked = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		final Thread holder = new Thread() {
			@Override public void run() {
				synchronized(mIdentityManager) {
					locked.countDown();
					try {
						release.await(60, TimeUnit.SECONDS);
					} catch(InterruptedException e) {
						// Ends the test
					}
				}
			}
		};
		holder.start();
		try {
			assertTrue(locked.await(10, TimeUnit.SECONDS));
			final long start = System.nanoTime();
			assertSame(mOwnIdentity, mIdentityManager.getOwnIdentityWithoutLock(mOwnIdentity.getID()));
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(10));
			assertTrue(holder.isAlive()); // Still holding the lock
		} finally {
			release.countDown();
			holder.join();
		}
	}

	/** The statistics page counts the identities while another thread holds the lock of the identity manager for long. */
	public void testCountKnownIdentitiesWhileTheLockIsHeld() throws Exception {
		assertEquals(1, mIdentityManager.countKnownIdentities());
		final CountDownLatch locked = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		final Thread holder = new Thread() {
			@Override public void run() {
				synchronized(mIdentityManager) {
					locked.countDown();
					try {
						release.await(60, TimeUnit.SECONDS);
					} catch(InterruptedException e) {
						// Ends the test
					}
				}
			}
		};
		holder.start();
		try {
			assertTrue(locked.await(10, TimeUnit.SECONDS));
			assertEquals(1, mIdentityManager.countKnownIdentities());
			assertEquals(1, mIdentityManager.ownIdentityIterator().size());
			assertTrue(holder.isAlive()); // Still holding the lock
		} finally {
			release.countDown();
			holder.join();
		}
	}
}
