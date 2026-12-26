/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.db4o.Db4o;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.db4o.config.Configuration;
import plugins.Freetalk.db4o.config.WildcardAlias;
import plugins.Freetalk.db4o.ext.ExtObjectContainer;
import plugins.Freetalk.db4o.ext.StoredClass;
import plugins.Freetalk.db4o.ext.StoredField;
import plugins.Freetalk.db4o.reflect.jdk.JdkReflector;
import freenet.keys.FreenetURI;

/**
 * Tests the upgrade from database format version 3, in which the field
 * {@link SubscribedBoard#DESCRIPTION_FIELD} was named {@link SubscribedBoard#LEGACY_DESCRIPTION_FIELD}.
 *
 * The database of version 3 is created by storing the boards with the current code, then renaming
 * the field back to its old name with db4o: That is the class metadata which a Freetalk using
 * version 3 has written.
 */
public final class SubscribedBoardDescriptionUpgradeTest extends DatabaseBasedTest {

	private static final String BOARD_NAME = "eng.test";
	private static final String BOARD_DESCRIPTION = "Board description";
	private static final String SUBSCRIBER_DESCRIPTION = "Subscriber description";

	private String mSubscriberWithDescription;
	private String mSubscriberWithoutDescription;

	/** Always uses db4o: Only its databases can have the old format. */
	@Override protected Freetalk openFreetalk(String databaseFilename) {
		return new Freetalk(databaseFilename);
	}

	@Override protected void setUp() throws Exception {
		super.setUp();

		mSubscriberWithDescription = storeOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT",
			"nickname0");
		mSubscriberWithoutDescription = storeOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT",
			"nickname1");

		final MessageManager messageManager = mFreetalk.getMessageManager();
		final Board board = messageManager.getOrCreateBoard(BOARD_NAME);
		synchronized(Persistent.transactionLock(db)) {
			board.setDescription(BOARD_DESCRIPTION);
			board.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}

		final SubscribedBoard withDescription = messageManager.subscribeToBoard(
			mFreetalk.getIdentityManager().getOwnIdentity(mSubscriberWithDescription), BOARD_NAME);
		messageManager.subscribeToBoard(
			mFreetalk.getIdentityManager().getOwnIdentity(mSubscriberWithoutDescription), BOARD_NAME);

		// There is no setter for the description of the subscriber yet.
		final Field field = SubscribedBoard.class.getDeclaredField(SubscribedBoard.DESCRIPTION_FIELD);
		field.setAccessible(true);
		synchronized(Persistent.transactionLock(db)) {
			field.set(withDescription, SUBSCRIBER_DESCRIPTION);
			withDescription.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}

		setDatabaseFormatVersion(3);
		db.close();

		// Rename the field back to its name in version 3. detectSchemaChanges(false) prevents db4o
		// from adding the field of the current SubscribedBoard to the class metadata again.
		final Configuration cfg = newRawConfiguration();
		cfg.detectSchemaChanges(false);
		cfg.objectClass(SubscribedBoard.class).objectField(SubscribedBoard.DESCRIPTION_FIELD)
			.rename(SubscribedBoard.LEGACY_DESCRIPTION_FIELD);
		final ExtObjectContainer legacyDb = Db4o.openFile(cfg, getDatabaseFilename()).ext();
		try {
			assertEquals(set(SubscribedBoard.LEGACY_DESCRIPTION_FIELD),
				storedDescriptionFields(legacyDb));
			assertEquals(set(SUBSCRIBER_DESCRIPTION, null),
				storedValues(legacyDb, SubscribedBoard.LEGACY_DESCRIPTION_FIELD));
		} finally {
			legacyDb.close();
		}
	}

	/** @return The ID of the identity. */
	private String storeOwnIdentity(String requestURI, String insertURI, String nickname)
			throws Exception {
		final FreenetURI request = new FreenetURI(requestURI);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(request),
			request, new FreenetURI(insertURI), nickname);
		identity.initializeTransient(mFreetalk);
		synchronized(Persistent.transactionLock(db)) {
			identity.storeWithoutCommit();
			Persistent.checkedCommit(db, this);
		}
		return identity.getID();
	}

	/** {@link plugins.Freetalk.Configuration#setDatabaseFormatVersion(int)} only allows increasing it. */
	private void setDatabaseFormatVersion(int version) throws Exception {
		final plugins.Freetalk.Configuration config = mFreetalk.getConfig();
		final Field field
			= plugins.Freetalk.Configuration.class.getDeclaredField("mDatabaseFormatVersion");
		field.setAccessible(true);
		field.setInt(config, version);
		config.storeAndCommit();
	}

	/** A configuration with the parts of the one of {@link Freetalk} which are needed to read the
	 *  class metadata, but without its rename of the field. */
	private static Configuration newRawConfiguration() {
		final Configuration cfg = Db4o.newConfiguration();
		cfg.reflectWith(new JdkReflector(Freetalk.class.getClassLoader()));
		final String db4oClass = Db4o.class.getName();
		cfg.addAlias(new WildcardAlias("com.db4o.*",
			db4oClass.substring(0, db4oClass.lastIndexOf('.')) + ".*"));
		return cfg;
	}

	/** The fields of the stored class SubscribedBoard, without those of its parent classes, which
	 *  hold a description. */
	private static Set<String> storedDescriptionFields(ExtObjectContainer database) {
		final StoredClass storedClass = database.storedClass(SubscribedBoard.class);
		assertNotNull(storedClass);
		final Set<String> result = new HashSet<String>();
		for(StoredField field : storedClass.getStoredFields()) {
			if(field.getName().equals(SubscribedBoard.LEGACY_DESCRIPTION_FIELD)
					|| field.getName().equals(SubscribedBoard.DESCRIPTION_FIELD))
				result.add(field.getName());
		}
		return result;
	}

	private static Set<Object> storedValues(ExtObjectContainer database, String fieldName) {
		StoredField storedField = null;
		for(StoredField field : database.storedClass(SubscribedBoard.class).getStoredFields()) {
			if(field.getName().equals(fieldName))
				storedField = field;
		}
		assertNotNull(storedField);

		final plugins.Freetalk.db4o.query.Query q = database.query();
		q.constrain(SubscribedBoard.class);
		final List<Object> values = new ArrayList<Object>();
		for(Object board : q.execute())
			values.add(storedField.get(board));
		assertEquals(2, values.size());
		return new HashSet<Object>(values);
	}

	private static <T> Set<T> set(@SuppressWarnings("unchecked") T... values) {
		final Set<T> result = new HashSet<T>();
		for(T value : values)
			result.add(value);
		return result;
	}

	private void openWithFreetalk() {
		mFreetalk = new Freetalk(getDatabaseFilename());
		db = mFreetalk.getDatabase();
	}

	private ExtObjectContainer container() {
		return ((Db4oDatabase)db).getContainer();
	}

	private SubscribedBoard getSubscription(String subscriberID) throws Exception {
		return mFreetalk.getMessageManager().getSubscription(
			mFreetalk.getIdentityManager().getOwnIdentity(subscriberID), BOARD_NAME);
	}

	private void assertDescriptions() throws Exception {
		assertEquals(Freetalk.DATABASE_FORMAT_VERSION, mFreetalk.getConfig().getDatabaseFormatVersion());

		final MessageManager messageManager = mFreetalk.getMessageManager();
		final SubscribedBoard withDescription = getSubscription(mSubscriberWithDescription);
		final SubscribedBoard withoutDescription = getSubscription(mSubscriberWithoutDescription);
		assertEquals(SUBSCRIBER_DESCRIPTION, withDescription.getDescription());
		assertEquals(BOARD_DESCRIPTION, withoutDescription.getDescription());

		// Queries on both fields are not ambiguous anymore.
		final Query bySubscriberDescription = db.query();
		bySubscriberDescription.constrain(SubscribedBoard.class);
		bySubscriberDescription.descend(SubscribedBoard.DESCRIPTION_FIELD).constrain(SUBSCRIBER_DESCRIPTION);
		final ObjectSet<SubscribedBoard> result1 = bySubscriberDescription.execute();
		assertEquals(1, result1.size());
		assertSame(withDescription, result1.next());

		final Query byBoardDescription = db.query();
		byBoardDescription.constrain(SubscribedBoard.class);
		byBoardDescription.descend("mDescription").constrain(BOARD_DESCRIPTION);
		assertEquals(2, byBoardDescription.execute().size());
	}

	public void testUpgradeFromFormat3() throws Exception {
		openWithFreetalk();

		assertEquals(set(SubscribedBoard.DESCRIPTION_FIELD), storedDescriptionFields(container()));
		assertDescriptions();

		// Opening again does not change anything.
		db.close();
		openWithFreetalk();
		assertEquals(set(SubscribedBoard.DESCRIPTION_FIELD), storedDescriptionFields(container()));
		assertDescriptions();
	}

	/** If db4o could not rename the field, because the stored class has both fields, the upgrade
	 *  copies the values. */
	public void testUpgradeFromFormat3CopiesValuesIfFieldWasNotRenamed() throws Exception {
		// Opening without the rename makes db4o add the current field to the class metadata.
		final ExtObjectContainer database
			= Db4o.openFile(newRawConfiguration(), getDatabaseFilename()).ext();
		try {
			assertEquals(set(SubscribedBoard.LEGACY_DESCRIPTION_FIELD, SubscribedBoard.DESCRIPTION_FIELD),
				storedDescriptionFields(database));
			assertEquals(set((Object)null), storedValues(database, SubscribedBoard.DESCRIPTION_FIELD));
		} finally {
			database.close();
		}

		openWithFreetalk();
		assertEquals(set(SubscribedBoard.LEGACY_DESCRIPTION_FIELD, SubscribedBoard.DESCRIPTION_FIELD),
			storedDescriptionFields(container()));
		assertEquals(set(SUBSCRIBER_DESCRIPTION, null),
			storedValues(container(), SubscribedBoard.DESCRIPTION_FIELD));
		assertEquals(SUBSCRIBER_DESCRIPTION, getSubscription(mSubscriberWithDescription).getDescription());
		assertEquals(Freetalk.DATABASE_FORMAT_VERSION, mFreetalk.getConfig().getDatabaseFormatVersion());
	}

}
