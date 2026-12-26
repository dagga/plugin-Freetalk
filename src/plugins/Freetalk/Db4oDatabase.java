/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Iterator;
import java.util.concurrent.CopyOnWriteArrayList;

import plugins.Freetalk.database.Constraint;
import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.DatabaseListener;
import plugins.Freetalk.database.ObjectSet;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.db4o.Db4o;
import plugins.Freetalk.db4o.ObjectContainer;
import plugins.Freetalk.db4o.config.WildcardAlias;
import plugins.Freetalk.db4o.defragment.Defragment;
import plugins.Freetalk.db4o.defragment.DefragmentConfig;
import plugins.Freetalk.db4o.ext.ExtObjectContainer;
import plugins.Freetalk.db4o.ext.ObjectInfo;
import plugins.Freetalk.db4o.io.CachedIoAdapter;
import plugins.Freetalk.db4o.io.RandomAccessFileAdapter;
import plugins.Freetalk.db4o.reflect.jdk.JdkReflector;

import freenet.support.Logger;
import freenet.support.SizeUtil;
import freenet.support.io.FileUtil;

/** A {@link Database} which is stored with db4o. All of Freetalk's use of db4o is in this class, except the upgrade of format 3, see
 *  {@link SubscribedBoard#upgradeDatabaseFormat3WithoutCommit(Freetalk, Db4oDatabase)}. */
final class Db4oDatabase implements Database {

	/**
	 * FIXME: Test various values of this and {@link #CACHE_PAGE_COUNT}, especially
	 * considering that db4o implements the cache using a linked list and iterating over to find a
	 * key at every read may be slow for large page counts.
	 * TODO: Make configurable. */
	private static final int CACHE_PAGE_SIZE_BYTES = 4096;
	/** TODO: Make configurable. */
	private static final int CACHE_PAGE_COUNT = 4096;

	private final ExtObjectContainer mContainer;

	private final Collection<DatabaseListener> mListeners = new CopyOnWriteArrayList<DatabaseListener>();

	private static transient volatile boolean logDEBUG = false;

	static {
		Logger.registerClass(Db4oDatabase.class);
	}


	private Db4oDatabase(ExtObjectContainer container) {
		mContainer = container;
	}

	/**
	 * Opens the database, creates it if the file does not exist.
	 *
	 * @param defragment True to make the file smaller before.
	 */
	static Db4oDatabase open(Freetalk freetalk, File file, boolean defragment) {
		Logger.normal(Db4oDatabase.class, "Opening database using db4o " + Db4o.version());

		renameFields(file);

		if(defragment) {
			try {
				defragment(freetalk, file);
			} catch(IOException e) {
				throw new RuntimeException(e);
			}
		}

		return new Db4oDatabase(Db4o.openFile(getNewConfiguration(), file.getAbsolutePath()).ext());
	}

	/** Only for code which needs db4o itself. */
	ExtObjectContainer getContainer() {
		return mContainer;
	}

	@Override public Query query() {
		return new Db4oQuery(mContainer.query());
	}

	@Override public void store(Object object) {
		for(DatabaseListener listener : mListeners)
			listener.beforeStore(object);

		mContainer.store(object);
	}

	@Override public void storeCollection(Object collection, int depth) {
		mContainer.store(collection, depth);
	}

	@Override public void delete(Object object) {
		mContainer.delete(object);
	}

	@Override public void deleteCollection(Object collection) {
		mContainer.delete(collection);
	}

	@Override public void activate(Object object, int depth) {
		mContainer.activate(object, depth);
	}

	@Override public boolean isStored(Object object) {
		return mContainer.isStored(object);
	}

	@Override public long getID(Object object) {
		final ObjectInfo info = mContainer.getObjectInfo(object);
		return info != null ? info.getInternalID() : 0;
	}

	@Override public void commit() {
		mContainer.commit();

		for(DatabaseListener listener : mListeners)
			listener.afterCommit();
	}

	@Override public void rollback() {
		// As of db4o 7.4 it seems necessary to call gc(); to cause rollback() to work.
		System.gc();
		mContainer.rollback();
		System.gc();
	}

	@Override public void purge() {
		System.gc();
		mContainer.purge();
		System.gc();
	}

	@Override public void close() {
		if(isClosed())
			return;

		rollback(); // Without this, close() would commit.
		mContainer.close();
	}

	@Override public boolean isClosed() {
		return mContainer.isClosed();
	}

	@Override public void addListener(DatabaseListener listener) {
		mListeners.add(listener);
	}


	private static final class Db4oQuery implements Query {

		private final plugins.Freetalk.db4o.query.Query mQuery;

		Db4oQuery(plugins.Freetalk.db4o.query.Query query) {
			mQuery = query;
		}

		@Override public Constraint constrain(Object classOrValue) {
			return new Db4oConstraint(mQuery.constrain(classOrValue));
		}

		@Override public Query descend(String fieldName) {
			return new Db4oQuery(mQuery.descend(fieldName));
		}

		@Override public Query orderAscending() {
			mQuery.orderAscending();
			return this;
		}

		@Override public Query orderDescending() {
			mQuery.orderDescending();
			return this;
		}

		@Override public <Type> ObjectSet<Type> execute() {
			return new Db4oObjectSet<Type>(mQuery.<Type>execute());
		}

	}


	private static final class Db4oConstraint implements Constraint {

		private final plugins.Freetalk.db4o.query.Constraint mConstraint;

		Db4oConstraint(plugins.Freetalk.db4o.query.Constraint constraint) {
			mConstraint = constraint;
		}

		@Override public Constraint identity() {
			mConstraint.identity();
			return this;
		}

		@Override public Constraint greater() {
			mConstraint.greater();
			return this;
		}

		@Override public Constraint smaller() {
			mConstraint.smaller();
			return this;
		}

		@Override public Constraint not() {
			mConstraint.not();
			return this;
		}

	}


	private static final class Db4oObjectSet<Type> implements ObjectSet<Type> {

		private final plugins.Freetalk.db4o.ObjectSet<Type> mObjectSet;

		Db4oObjectSet(plugins.Freetalk.db4o.ObjectSet<Type> objectSet) {
			mObjectSet = objectSet;
		}

		@Override public boolean hasNext() {
			return mObjectSet.hasNext();
		}

		@Override public Type next() {
			return mObjectSet.next();
		}

		@Override public Type get(int index) {
			return mObjectSet.get(index);
		}

		@Override public int size() {
			return mObjectSet.size();
		}

		@Override public boolean isEmpty() {
			return mObjectSet.isEmpty();
		}

		@Override public Iterator<Type> iterator() {
			return mObjectSet.iterator();
		}

	}


	private static plugins.Freetalk.db4o.config.Configuration getNewConfiguration() {
		final plugins.Freetalk.db4o.config.Configuration cfg = Db4o.newConfiguration();
		
		// Required config options:
		
		cfg.reflectWith(new JdkReflector(Db4oDatabase.class.getClassLoader())); // Needed because the node uses it's own classloader for plugins
		// Freetalk.jar contains db4o with its package renamed from com.db4o, see build.gradle.
		// db4o stores objects of some of its own classes in the database, e.g.
		// com.db4o.ext.Db4oDatabase. Without this alias db4o would load them from the com.db4o of
		// the node and fail with a ClassCastException. With it existing databases can be opened,
		// and the database keeps using com.db4o so Freetalk builds without the renamed package can
		// still open it.
		final String db4oClass = Db4o.class.getName();
		cfg.addAlias(new WildcardAlias("com.db4o.*",
			db4oClass.substring(0, db4oClass.lastIndexOf('.')) + ".*"));
		cfg.exceptionsOnNotStorable(true); // Notify us if we tried to store a class which db4o won't store
		cfg.activationDepth(1); // TODO: Optimization: Check whether 0 is better. All database code was written to also work with 0.
		cfg.updateDepth(1); // This must not be changed: We only activate(this, 1) before store(this).
        cfg.automaticShutDown(false); // The shutdown hook does auto-commit() but we want to rollback(), we MUST NOT commit half-finished transactions
        
        // Performance config options:
        
        cfg.callbacks(false); // We don't use callbacks yet. TODO: Investigate whether we might want to use them
        cfg.classActivationDepthConfigurable(false);
		cfg.io(new CachedIoAdapter(new RandomAccessFileAdapter(),
			CACHE_PAGE_SIZE_BYTES,
			CACHE_PAGE_COUNT));

        // Registration of indices (also performance)
        
        // Class Persistent canot apply its annotations to itself, we need to configure the index for it manually.
        // We need an index on Persistent because we query all Persistent-objects for startup database validation.
        cfg.objectClass(Persistent.class).indexed(true);
        
        for(Class<? extends Persistent> clazz : PersistentClasses.CLASSES) {
        	boolean classHasIndex = clazz.getAnnotation(Persistent.IndexedClass.class) != null;
        	
        	// TODO: We enable class indexes for all classes to make sure nothing breaks because it is the db4o default, check whether enabling them only
        	// for the classes where we need them does not cause any harm.
        	classHasIndex = true;
        	
        	if(logDEBUG) Logger.debug(Db4oDatabase.class, "Persistent class: " + clazz.getCanonicalName() + "; hasIndex==" + classHasIndex);
        	
        	// TODO: Make very sure that it has no negative side effects if we disable class indices for some classes
        	// Maybe benchmark in comparison to a database which has class indices enabled for ALL classes.
        	cfg.objectClass(clazz).indexed(classHasIndex);
   
        	// Check the class' fields for @IndexedField annotations
        	for(Field field : clazz.getDeclaredFields()) {
        		if(field.getAnnotation(Persistent.IndexedField.class) != null) {
        			if(logDEBUG) Logger.debug(Db4oDatabase.class, "Registering indexed field " + clazz.getCanonicalName() + '.' + field.getName());
        			cfg.objectClass(clazz).objectField(field.getName()).indexed(true);
        		}
        	}
        	
    		// Check whether the class itself has an @IndexedField annotation
    		final Persistent.IndexedField annotation =  clazz.getAnnotation(Persistent.IndexedField.class);
    		if(annotation != null) {
        		for(String fieldName : annotation.names()) {
        			if(logDEBUG) Logger.debug(Db4oDatabase.class, "Registering indexed field " + clazz.getCanonicalName() + '.' + fieldName);
        			cfg.objectClass(clazz).objectField(fieldName).indexed(true);
        		}
    		}
        }
        
        SubscribedBoard.configureDatabase(cfg);
        
        // TODO: We should check whether db4o inherits the indexed attribute to child classes, for example for this one:
        // Unforunately, db4o does not provide any way to query the indexed() property of fields, you can only set it
        // We might figure out whether inheritance works by writing a benchmark.
        
        return cfg;
	}
	
	/**
	 * Applies the renames of fields which {@link #getNewConfiguration()} configures, see
	 * {@link SubscribedBoard#configureDatabase(plugins.Freetalk.db4o.config.Configuration)}.
	 * 
	 * db4o only renames a field if the stored class has no field with the new name yet. With
	 * detectSchemaChanges, which is enabled by default, db4o adds the fields of the current
	 * classes to the stored classes before it applies the renames, so they would never happen.
	 * Thus we open the database once without it. */
	private static void renameFields(File file) {
		if(!file.exists())
			return;
		
		final plugins.Freetalk.db4o.config.Configuration cfg = getNewConfiguration();
		cfg.detectSchemaChanges(false);
		final ObjectContainer database = Db4o.openFile(cfg, file.getAbsolutePath());
		while(!database.close());
	}
	
	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private static void restoreBackup(File databaseFile, File backupFile) throws IOException {
		Logger.warning(Db4oDatabase.class, "Trying to restore database backup: " + backupFile.getAbsolutePath());
		
		if(backupFile.exists()) {
			try {
				FileUtil.secureDelete(databaseFile);
			} catch(IOException e) {
				Logger.warning(Db4oDatabase.class, "Deleting of the database failed: " + databaseFile.getAbsolutePath());
			}
			
			if(backupFile.renameTo(databaseFile)) {
				Logger.warning(Db4oDatabase.class, "Backup restored!");
			} else {
				throw new IOException("Unable to rename backup file back to database file: " + databaseFile.getAbsolutePath());
			}

		} else {
			throw new IOException("Cannot restore backup, it does not exist!");
		}
	}

	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private static void defragment(Freetalk freetalk, File databaseFile) throws IOException {
		Logger.normal(Db4oDatabase.class, "Defragmenting database ...");
		
		// Open it first, because defrag will throw if it needs to upgrade the file.
		{
			final ObjectContainer database = Db4o.openFile(getNewConfiguration(), databaseFile.getAbsolutePath());
			
			// Db4o will throw during defragmentation if new fields were added to classes and we didn't initialize their values on existing
			// objects before defragmenting. So we just don't defragment if the database format version has changed.
			final boolean canDefragment = Configuration.peekDatabaseFormatVersion(freetalk, new Db4oDatabase(database.ext())) == Freetalk.DATABASE_FORMAT_VERSION;

			while(!database.close());
			
			if(!canDefragment) {
				Logger.normal(Db4oDatabase.class, "Not defragmenting, database format version changed!");
				return;
			}
			
			if(!databaseFile.exists()) {
				Logger.error(Db4oDatabase.class, "Database file does not exist after openFile: " + databaseFile.getAbsolutePath());
				return;
			}
		}

		final File backupFile = new File(databaseFile.getAbsolutePath() + ".backup");
		
		if(backupFile.exists()) {
			Logger.error(Db4oDatabase.class, "Not defragmenting database: Backup file exists, maybe the node was shot during defrag: " + backupFile.getAbsolutePath());
			return;
		}	

		final File tmpFile = new File(databaseFile.getAbsolutePath() + ".temp");
		FileUtil.secureDelete(tmpFile);

		/* As opposed to the default, BTreeIDMapping uses an on-disk file instead of in-memory for mapping IDs. 
		/* Reduces memory usage during defragmentation while being slower.
		/* However as of db4o 7.4.63.11890, it is bugged and prevents defragmentation from succeeding for my database, so we don't use it for now. */
		final DefragmentConfig config = new DefragmentConfig(databaseFile.getAbsolutePath(), 
																backupFile.getAbsolutePath()
															//	,new BTreeIDMapping(tmpFile.getAbsolutePath())
															);
		
		/* Delete classes which are not known to the classloader anymore - We do NOT do this because:
		/* - It is buggy and causes exceptions often as of db4o 7.4.63.11890
		/* - Freetalk has always had proper database upgrade code (function upgradeDB()) and does not rely on automatic schema evolution.
		/*   If we need to get rid of certain objects we should do it in the database upgrade code, */
		// config.storedClassFilter(new AvailableClassFilter());
		
		config.db4oConfig(getNewConfiguration());
		
		try {
			Defragment.defrag(config);
		} catch (Exception e) {
			Logger.error(Db4oDatabase.class, "Defragment failed", e);
			
			try {
				restoreBackup(databaseFile, backupFile);
				return;
			} catch(IOException e2) {
				Logger.error(Db4oDatabase.class, "Unable to restore backup", e2);
				throw new IOException(e);
			}
		}

		final long oldSize = backupFile.length();
		final long newSize = databaseFile.length();

		if(newSize <= 0) {
			Logger.error(Db4oDatabase.class, "Defrag produced an empty file! Trying to restore old database file...");
			
			databaseFile.delete();
			try {
				restoreBackup(databaseFile, backupFile);
			} catch(IOException e2) {
				Logger.error(Db4oDatabase.class, "Unable to restore backup", e2);
				throw new IOException(e2);
			}
		} else {
			final double change = 100.0 * (((double)(oldSize - newSize)) / ((double)oldSize));
			FileUtil.secureDelete(tmpFile);
			FileUtil.secureDelete(backupFile);
			Logger.normal(Db4oDatabase.class, "Defragment completed. "+SizeUtil.formatSize(oldSize)+" ("+oldSize+") -> "
					+SizeUtil.formatSize(newSize)+" ("+newSize+") ("+(int)change+"% shrink)");
		}

	}

}
