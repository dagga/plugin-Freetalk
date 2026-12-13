/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.function.Consumer;

import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageFetcher;
import plugins.Freetalk.WoT.WoTMessageInserter;
import plugins.Freetalk.WoT.WoTMessageList;
import plugins.Freetalk.WoT.WoTMessageListInserter;
import plugins.Freetalk.WoT.WoTMessageListXML;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTMessageRating;
import plugins.Freetalk.WoT.WoTMessageURI;
import plugins.Freetalk.WoT.WoTMessageXML;
import plugins.Freetalk.WoT.WoTNewMessageListFetcher;
import plugins.Freetalk.WoT.WoTOldMessageListFetcher;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import plugins.Freetalk.WoT.WoTOwnMessageList;
import plugins.Freetalk.tasks.NewBoardTask;
import plugins.Freetalk.tasks.OwnMessageTask;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.tasks.PersistentTaskManager;
import plugins.Freetalk.tasks.SubscribeToAllBoardsTask;
import plugins.Freetalk.tasks.WoT.IntroduceIdentityTask;
import plugins.Freetalk.ui.FCP.FCPInterface;
import plugins.Freetalk.ui.NNTP.FreetalkNNTPServer;
import plugins.Freetalk.ui.web.WebInterface;

import plugins.Freetalk.db4o.Db4o;
import plugins.Freetalk.db4o.ObjectContainer;
import plugins.Freetalk.db4o.config.WildcardAlias;
import plugins.Freetalk.db4o.defragment.Defragment;
import plugins.Freetalk.db4o.defragment.DefragmentConfig;
import plugins.Freetalk.db4o.ext.ExtObjectContainer;
import plugins.Freetalk.db4o.io.CachedIoAdapter;
import plugins.Freetalk.db4o.io.RandomAccessFileAdapter;
import plugins.Freetalk.db4o.query.Query;
import plugins.Freetalk.db4o.reflect.jdk.JdkReflector;

import freenet.clients.fcp.FCPPluginConnection;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.clients.http.PageMaker.THEME;
import freenet.l10n.BaseL10n;
import freenet.l10n.PluginL10n;
import freenet.pluginmanager.FredPlugin;
import freenet.pluginmanager.FredPluginBaseL10n;
import freenet.pluginmanager.FredPluginFCP;
import freenet.pluginmanager.FredPluginFCPMessageHandler.ServerSideFCPMessageHandler;
import freenet.pluginmanager.FredPluginL10n;
import freenet.pluginmanager.FredPluginRealVersioned;
import freenet.pluginmanager.FredPluginThemed;
import freenet.pluginmanager.FredPluginThreadless;
import freenet.pluginmanager.FredPluginVersioned;
import freenet.pluginmanager.PluginManager;
import freenet.pluginmanager.PluginManager.PluginProgress;
import freenet.pluginmanager.PluginReplySender;
import freenet.pluginmanager.PluginRespirator;
import freenet.support.Logger;
import freenet.support.SimpleFieldSet;
import freenet.support.SizeUtil;
import freenet.support.api.Bucket;
import freenet.support.io.FileUtil;

/**
 * @author xor@freenetproject.org
 * @author saces
 * @author bback
 */
public final class Freetalk implements FredPlugin, ServerSideFCPMessageHandler, FredPluginFCP, FredPluginL10n, FredPluginBaseL10n, FredPluginThemed, FredPluginThreadless,
	FredPluginVersioned, FredPluginRealVersioned {

	/* Constants */
	
	/**
	 * If set to true, all thread periods will be set to very low values, resulting in very fast message downloading.
	 * It is volatile to prevent compiler warnings about unreachable code.
	 */
	public static volatile boolean FAST_DEBUG_MODE = false;
	
	public static final String PLUGIN_URI = "/Freetalk";
	public static final String PLUGIN_TITLE = "Freetalk";
	public static final String WEB_OF_TRUST_NAME = "WebOfTrust";
	public static final String WOT_PLUGIN_NAME = "plugins.WebOfTrust.WebOfTrust";
	
	/**
	 * Part of the name by which the node loads WoT: The name of the official plugin, or the file
	 * name of WoT's JAR, or its URL. Used by {@link #waitForWoTStartup()}. */
	private static final String WOT_PLUGIN_FILENAME = "WebOfTrust";
	
	/**
	 * Maximal time for which {@link #waitForWoTStartup()} waits. Opening the database of WoT can
	 * include its defragmentation, which may take a while on large databases. */
	private static final long WOT_STARTUP_MAX_WAIT = 10 * 60 * 1000;
	
	private static final long WOT_STARTUP_POLL_DELAY = 500;
	public static final String WOT_PLUGIN_URI = "/WebOfTrust";
	public static final String WOT_CONTEXT = PLUGIN_TITLE;
	public static final String DATABASE_FILENAME = PLUGIN_TITLE + ".db4o";
	/**
	 * Version 4: The field mDescription of {@link SubscribedBoard} was renamed, see
	 * {@link SubscribedBoard#configureDatabase(plugins.Freetalk.db4o.config.Configuration)}.
	 * Freetalk versions which use version 3 refuse to start with a database of version 4. */
	public static final int DATABASE_FORMAT_VERSION = 4;
	/**
	 * FIXME: Test various values of this and {@link #DATABASE_CACHE_PAGE_COUNT}, especially
	 * considering that db4o implements the cache using a linked list and iterating over to find a
	 * key at every read may be slow for large page counts.
	 * TODO: Make configurable. */
	public static final int DATABASE_CACHE_PAGE_SIZE_BYTES = 4096;
	/** TODO: Make configurable. */
	public static final int DATABASE_CACHE_PAGE_COUNT = 4096;

	/* References from the node */
	
	private PluginRespirator mPluginRespirator;

	private static PluginL10n l10n;
	
	private THEME mTheme;

	
	/* The plugin's own references */
	
	private ExtObjectContainer db;
	
	private Configuration mConfig;
	
	private WoTIdentityManager mIdentityManager;
	
	private WoTMessageManager mMessageManager;
	
	private WoTMessageXML mMessageXML;
	
	private WoTMessageListXML mMessageListXML;
	
	private WoTMessageFetcher mMessageFetcher;
	
	private WoTMessageInserter mMessageInserter;
	
	private WoTOldMessageListFetcher mOldMessageListFetcher;
	
	private WoTNewMessageListFetcher mNewMessageListFetcher;
	
	private WoTMessageListInserter mMessageListInserter;
	
	private PersistentTaskManager mTaskManager;

	private WebInterface mWebInterface;
	
	private FCPInterface mFCPInterface;
	
	private FreetalkNNTPServer mNNTPServer;
	
	/* These booleans are used for preventing the construction of log-strings if logging is disabled (for saving some cpu cycles) */
	
	private static transient volatile boolean logDEBUG = false;
	@SuppressWarnings("unused")
	private static transient volatile boolean logMINOR = false;
	
	static {
		Logger.registerClass(Freetalk.class);
	}
	
	
	/**
	 * Constructor for the node.
	 */
	public Freetalk() {
		if(logDEBUG) Logger.debug(this, "Freetalk plugin constructed.");
	}

	/**
	 * Constructor for unit tests.
	 */
	public Freetalk(String databaseFilename) {
		db = openDatabase(new File(databaseFilename));
		
		mConfig = Configuration.loadOrCreate(this, db);
		if(mConfig.getDatabaseFormatVersion() > Freetalk.DATABASE_FORMAT_VERSION)
			throw new RuntimeException("The Freetalk plugin's database format is newer than the Freetalk plugin which is being used.");
		
		mIdentityManager = new WoTIdentityManager(this);
		mMessageManager = new WoTMessageManager(this);
		mTaskManager = new PersistentTaskManager(this, db);
		
		upgradeDatabase();
	}

	@Override public void runPlugin(PluginRespirator myPR) {
		try {
		Logger.normal(this, "Plugin starting up...");

		mPluginRespirator = myPR;

		waitForWoTStartup();

		if(logDEBUG) Logger.debug(this, "Opening database...");
		db = openDatabase(new File(getUserDataDirectory(), DATABASE_FILENAME));
		if(logDEBUG) Logger.debug(this, "Database opened.");
		
		mConfig = Configuration.loadOrCreate(this, db);
		// FIXME: We need to open the database in read-only mode to decide this, like WoT was
		// somewhat recently changed to do. I don't recall the reason of it right now but it should
		// be possible to obtain from the commit history of WoT. What I can say is that it caused
		// severe database breakage to not do so so please DO investigate this before a release.
		if(mConfig.getDatabaseFormatVersion() > Freetalk.DATABASE_FORMAT_VERSION)
			throw new RuntimeException("The Freetalk plugin's database format is newer than the Freetalk plugin which is being used.");
		
		// Create & start the core classes
		
		if(logDEBUG) Logger.debug(this, "Creating identity manager...");
		mIdentityManager = new WoTIdentityManager(this, mPluginRespirator.getNode().executor);
		
		if(logDEBUG) Logger.debug(this, "Creating message manager...");
		mMessageManager = new WoTMessageManager(db, mIdentityManager, this, mPluginRespirator);
		
		if(logDEBUG) Logger.debug(this, "Creating task manager...");
		mTaskManager = new PersistentTaskManager(this, db);
		
		upgradeDatabase();
		
		// Before the fetchers start: The ghost lists of the versions before hide the first lists of identities (#117).
		mMessageManager.deleteNewestDataNotFoundGhostLists();
		
		// We only do this if debug logging is enabled since the integrity verification cannot repair anything anyway,
		// if the user does not read his logs there is no need to check the integrity.
		// TODO: Do this once every few startups and notify the user in the web ui if errors are found.
		if(logDEBUG)
			databaseIntegrityTest(); // Some tests need the Identity-/Message-/TaskManager so we call this after creating them.
		
		if(logDEBUG) Logger.debug(this, "Creating message XML...");
		mMessageXML = new WoTMessageXML();
		
		if(logDEBUG) Logger.debug(this, "Creating message list XML...");
		mMessageListXML = new WoTMessageListXML();
		
		if(logDEBUG) Logger.debug(this, "Creating old-messagelist fetcher...");
		mOldMessageListFetcher = new WoTOldMessageListFetcher(this, "Freetalk WoTOldMessageListFetcher", mMessageListXML);
		
		if(logDEBUG) Logger.debug(this, "Creating new-messagelist fetcher...");
		mNewMessageListFetcher = new WoTNewMessageListFetcher(this, "Freetalk WoTNewMessageListFetcher", mMessageListXML, db);
		mNewMessageListFetcher.start();
		
		if(logDEBUG) Logger.debug(this, "Creating message fetcher...");
		mMessageFetcher = new WoTMessageFetcher(mPluginRespirator.getNode(), mPluginRespirator.getHLSimpleClient(), "Freetalk WoTMessageFetcher",
				this, mIdentityManager, mMessageManager, mMessageXML);
		mMessageFetcher.start();
		
		if(logDEBUG) Logger.debug(this, "Creating message inserter...");
		mMessageInserter = new WoTMessageInserter(mPluginRespirator.getNode(), mPluginRespirator.getHLSimpleClient(), "Freetalk WoTMessageInserter",
				mIdentityManager, mMessageManager, mMessageXML);
		mMessageInserter.start();

		if(logDEBUG) Logger.debug(this, "Creating message list inserter...");
		mMessageListInserter = new WoTMessageListInserter(mPluginRespirator.getNode(), mPluginRespirator.getHLSimpleClient(), "Freetalk WoTMessageListInserter",
				mIdentityManager, mMessageManager, mMessageListXML);
		mMessageListInserter.start();
		
		// They need each users so they must be started after they exist all three.
		// Further, we must start them after starting the message list fetches: Otherwise the message manager etc. might take locks for ages, effectively
		// preventing this startup function from finishing. So we just start them after all core classes are running and before starting the UI.
		mIdentityManager.start();
		mMessageManager.start();
		mTaskManager.start();
		
		// This must be started after the identity manager because it will need the identity manager to be connected to WoT.
		mOldMessageListFetcher.start();
		
		// Create & start the UI
		
		if(logDEBUG) Logger.debug(this, "Creating Web interface...");
		mWebInterface = new WebInterface(this);

		if(logDEBUG) Logger.debug(this, "Creating FCP interface...");
		mFCPInterface = new FCPInterface(this);

		if (mConfig.getBoolean(Configuration.NNTP_SERVER_ENABLED)) {
    		if(logDEBUG) Logger.debug(this, "Creating NNTP server...");
    		String bindTo = mConfig.getString(Configuration.NNTP_SERVER_BINDTO);
			if (bindTo == null) {
				bindTo = "127.0.0.1";
			}
			String allowedHosts = mConfig.getString(Configuration.NNTP_SERVER_ALLOWED_HOSTS);
			if (allowedHosts == null) {
				allowedHosts = "127.0.0.1";
			}
			mNNTPServer = new FreetalkNNTPServer(this, mConfig.getInt(Configuration.NNTP_SERVER_PORT), bindTo, allowedHosts);
			mNNTPServer.start();
		} else {
            if(logDEBUG) Logger.debug(this, "NNTP server disabled by user...");
		    mNNTPServer = null;
		}

		Logger.normal(this, "Freetalk starting up completed.");
		}
		catch(RuntimeException e) {
			Logger.error(this, "Startup failed!", e);
			terminate();
			throw e;
		}
	}
	
	/**
	 * Waits until the WoT plugin has finished starting up, so that Freetalk does not open its
	 * database while WoT opens its own.
	 * 
	 * Why: The class loader of plugins asks its parent first, so Freetalk and WoT do not use the
	 * db4o which they bundle in their JAR but share the one of freenet-ext.jar.
	 * {@link Db4o#newConfiguration()} modifies static state of db4o without locking, and the node
	 * starts the plugins in parallel. If Freetalk and WoT call it at the same time one of them can
	 * fail to load with a NullPointerException in Hashtable4.replace(). A lock in Freetalk alone
	 * cannot prevent this since WoT would not take it.
	 * 
	 * WoT is a {@link FredPluginThreadless}, and it opens its database in its runPlugin(). The node
	 * only considers a threadless plugin as loaded after its runPlugin() has returned. So once WoT is
	 * loaded it does not call {@link Db4o#newConfiguration()} anymore, unless it is reloaded.
	 * 
	 * Only waits while the node is starting a plugin whose name contains "WebOfTrust": If WoT is
	 * not installed or failed to load, Freetalk starts as before without waiting.
	 * Waits for at most {@link #WOT_STARTUP_MAX_WAIT}. */
	private void waitForWoTStartup() {
		final PluginManager pluginManager = mPluginRespirator.getNode().getPluginManager();
		final long start = System.currentTimeMillis();
		boolean waited = false;
		
		while(!pluginManager.isPluginLoaded(WOT_PLUGIN_NAME) && isWoTStarting(pluginManager)) {
			if(mPluginRespirator.getNode().isStopping())
				return;
			
			if(System.currentTimeMillis() - start >= WOT_STARTUP_MAX_WAIT) {
				Logger.warning(this, "WoT is still starting after "
					+ (WOT_STARTUP_MAX_WAIT / 1000) + "s, not waiting for it anymore.");
				return;
			}
			
			if(!waited) {
				Logger.normal(this, "Waiting for WoT to finish starting before opening the database...");
				waited = true;
			}
			
			try {
				Thread.sleep(WOT_STARTUP_POLL_DELAY);
			} catch(InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
		
		if(waited) {
			Logger.normal(this, "Waited " + (System.currentTimeMillis() - start)
				+ "ms for WoT to finish starting.");
		}
	}
	
	private static boolean isWoTStarting(PluginManager pluginManager) {
		for(PluginProgress plugin : pluginManager.getStartingPlugins()) {
			if(plugin.getName().contains(WOT_PLUGIN_FILENAME))
				return true;
		}
		return false;
	}

	File getUserDataDirectory() {
        final File freetalkDirectory = new File(mPluginRespirator.getNode().getUserDir(), PLUGIN_TITLE);
        
        if(!freetalkDirectory.exists() && !freetalkDirectory.mkdir())
        	throw new RuntimeException("Unable to create directory " + freetalkDirectory);
        
        return freetalkDirectory;
	}

	@SuppressWarnings("unchecked")
	private plugins.Freetalk.db4o.config.Configuration getNewDatabaseConfiguration() {
		final plugins.Freetalk.db4o.config.Configuration cfg = Db4o.newConfiguration();
		
		// Required config options:
		
		cfg.reflectWith(new JdkReflector(getPluginClassLoader())); // Needed because the node uses it's own classloader for plugins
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
		Logger.normal(this, "Default activation depth: " + cfg.activationDepth());
        cfg.automaticShutDown(false); // The shutdown hook does auto-commit() but we want to rollback(), we MUST NOT commit half-finished transactions
        
        // Performance config options:
        
        cfg.callbacks(false); // We don't use callbacks yet. TODO: Investigate whether we might want to use them
        cfg.classActivationDepthConfigurable(false);
		cfg.io(new CachedIoAdapter(new RandomAccessFileAdapter(),
			DATABASE_CACHE_PAGE_SIZE_BYTES,
			DATABASE_CACHE_PAGE_COUNT));

        // Registration of indices (also performance)
        
        // Class Persistent canot apply its annotations to itself, we need to configure the index for it manually.
        // We need an index on Persistent because we query all Persistent-objects for startup database validation.
        cfg.objectClass(Persistent.class).indexed(true);
        
        final Class<? extends Persistent>[] persistentClasses = new Class[] {
        	Persistent.class,
        	Board.class,
        	Board.DownloadedMessageLink.class,
        	Configuration.class,
        	FetchFailedMarker.class,
        	IdentityStatistics.class,
        	Message.class,
        	Message.Attachment.class,
        	MessageList.class,
        	MessageList.MessageReference.class,
        	MessageList.MessageFetchFailedMarker.class,
        	MessageList.MessageListFetchFailedMarker.class,
        	MessageRating.class,
        	MessageURI.class,
        	OwnMessage.class,
        	OwnMessageList.class,
        	OwnMessageList.OwnMessageReference.class,
        	SubscribedBoard.class,
        	SubscribedBoard.UnwantedMessageLink.class,
        	SubscribedBoard.BoardMessageLink.class,
        	SubscribedBoard.BoardThreadLink.class,
        	SubscribedBoard.BoardReplyLink.class,
        	PersistentTask.class,
        	OwnMessageTask.class,
        	IntroduceIdentityTask.class,
        	NewBoardTask.class,
        	SubscribeToAllBoardsTask.class,
        	WoTIdentity.class,
        	WoTMessage.class,
        	WoTMessageList.class,
        	WoTMessageRating.class,
        	WoTMessageURI.class,
        	WoTNewMessageListFetcher.FetcherCommand.class,
        	WoTNewMessageListFetcher.StartFetchCommand.class,
        	WoTNewMessageListFetcher.AbortFetchCommand.class,
        	WoTNewMessageListFetcher.UpdateEditionHintCommand.class,
        	WoTOwnIdentity.class,
        	WoTOwnMessage.class,
        	WoTOwnMessageList.class
        };
        
        for(Class<? extends Persistent> clazz : persistentClasses) {
        	boolean classHasIndex = clazz.getAnnotation(Persistent.IndexedClass.class) != null;
        	
        	// TODO: We enable class indexes for all classes to make sure nothing breaks because it is the db4o default, check whether enabling them only
        	// for the classes where we need them does not cause any harm.
        	classHasIndex = true;
        	
        	if(logDEBUG) Logger.debug(this, "Persistent class: " + clazz.getCanonicalName() + "; hasIndex==" + classHasIndex);
        	
        	// TODO: Make very sure that it has no negative side effects if we disable class indices for some classes
        	// Maybe benchmark in comparison to a database which has class indices enabled for ALL classes.
        	cfg.objectClass(clazz).indexed(classHasIndex);
   
        	// Check the class' fields for @IndexedField annotations
        	for(Field field : clazz.getDeclaredFields()) {
        		if(field.getAnnotation(Persistent.IndexedField.class) != null) {
        			if(logDEBUG) Logger.debug(this, "Registering indexed field " + clazz.getCanonicalName() + '.' + field.getName());
        			cfg.objectClass(clazz).objectField(field.getName()).indexed(true);
        		}
        	}
        	
    		// Check whether the class itself has an @IndexedField annotation
    		final Persistent.IndexedField annotation =  clazz.getAnnotation(Persistent.IndexedField.class);
    		if(annotation != null) {
        		for(String fieldName : annotation.names()) {
        			if(logDEBUG) Logger.debug(this, "Registering indexed field " + clazz.getCanonicalName() + '.' + fieldName);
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
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private synchronized ExtObjectContainer openDatabase(File file) {
		Logger.normal(this, "Opening database using db4o " + Db4o.version());
		
		if(db != null) 
			throw new RuntimeException("Database is opened already!");
		
		renameDatabaseFields(file);
		
		try {
			defragmentDatabase(file);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}

        
		return Db4o.openFile(getNewDatabaseConfiguration(), file.getAbsolutePath()).ext();
	}
	
	/**
	 * Applies the renames of fields which {@link #getNewDatabaseConfiguration()} configures, see
	 * {@link SubscribedBoard#configureDatabase(plugins.Freetalk.db4o.config.Configuration)}.
	 * 
	 * db4o only renames a field if the stored class has no field with the new name yet. With
	 * detectSchemaChanges, which is enabled by default, db4o adds the fields of the current
	 * classes to the stored classes before it applies the renames, so they would never happen.
	 * Thus we open the database once without it. */
	private void renameDatabaseFields(File file) {
		if(!file.exists())
			return;
		
		final plugins.Freetalk.db4o.config.Configuration cfg = getNewDatabaseConfiguration();
		cfg.detectSchemaChanges(false);
		final ObjectContainer database = Db4o.openFile(cfg, file.getAbsolutePath());
		while(!database.close());
	}
	
	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 * TODO: Replace with {@link BackupManager}, along with the code at
	 * {@link #defragmentDatabase(File)}.
	 */
	private synchronized void restoreDatabaseBackup(File databaseFile, File backupFile) throws IOException {
		Logger.warning(this, "Trying to restore database backup: " + backupFile.getAbsolutePath());
		
		if(db != null)
			throw new RuntimeException("Database is opened already!");
		
		if(backupFile.exists()) {
			try {
				FileUtil.secureDelete(databaseFile);
			} catch(IOException e) {
				Logger.warning(this, "Deleting of the database failed: " + databaseFile.getAbsolutePath());
			}
			
			if(backupFile.renameTo(databaseFile)) {
				Logger.warning(this, "Backup restored!");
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
	private synchronized void defragmentDatabase(File databaseFile) throws IOException {
		Logger.normal(this, "Defragmenting database ...");
		
		if(db != null) 
			throw new RuntimeException("Database is opened already!");
		
		if(mPluginRespirator == null) {
			Logger.normal(this, "No PluginRespirator found, probably running as unit test, not defragmenting.");
			return;
		}
		
		// Open it first, because defrag will throw if it needs to upgrade the file.
		{
			final ObjectContainer database = Db4o.openFile(getNewDatabaseConfiguration(), databaseFile.getAbsolutePath());
			
			// Db4o will throw during defragmentation if new fields were added to classes and we didn't initialize their values on existing
			// objects before defragmenting. So we just don't defragment if the database format version has changed.
			final boolean canDefragment = Configuration.peekDatabaseFormatVersion(this, database.ext()) == Freetalk.DATABASE_FORMAT_VERSION;

			while(!database.close());
			
			if(!canDefragment) {
				Logger.normal(this, "Not defragmenting, database format version changed!");
				return;
			}
			
			if(!databaseFile.exists()) {
				Logger.error(this, "Database file does not exist after openFile: " + databaseFile.getAbsolutePath());
				return;
			}
		}

		final File backupFile = new File(databaseFile.getAbsolutePath() + ".backup");
		
		if(backupFile.exists()) {
			Logger.error(this, "Not defragmenting database: Backup file exists, maybe the node was shot during defrag: " + backupFile.getAbsolutePath());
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
		
		config.db4oConfig(getNewDatabaseConfiguration());
		
		try {
			Defragment.defrag(config);
		} catch (Exception e) {
			Logger.error(this, "Defragment failed", e);
			
			try {
				restoreDatabaseBackup(databaseFile, backupFile);
				return;
			} catch(IOException e2) {
				Logger.error(this, "Unable to restore backup", e2);
				throw new IOException(e);
			}
		}

		final long oldSize = backupFile.length();
		final long newSize = databaseFile.length();

		if(newSize <= 0) {
			Logger.error(this, "Defrag produced an empty file! Trying to restore old database file...");
			
			databaseFile.delete();
			try {
				restoreDatabaseBackup(databaseFile, backupFile);
			} catch(IOException e2) {
				Logger.error(this, "Unable to restore backup", e2);
				throw new IOException(e2);
			}
		} else {
			final double change = 100.0 * (((double)(oldSize - newSize)) / ((double)oldSize));
			FileUtil.secureDelete(tmpFile);
			FileUtil.secureDelete(backupFile);
			Logger.normal(this, "Defragment completed. "+SizeUtil.formatSize(oldSize)+" ("+oldSize+") -> "
					+SizeUtil.formatSize(newSize)+" ("+newSize+") ("+(int)change+"% shrink)");
		}

	}

	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private void upgradeDatabase() {
		int oldVersion = mConfig.getDatabaseFormatVersion();
		
		// ATTENTION: Make sure that no upgrades are done here which are needed by the constructors of
		// IdentityManager/MessageManager/PersistentTaskManager - they are created before this function is called.
		
		// Skeleton for upgrade code
		/*
		if(oldVersion == blah) {
			Logger.normal(this, "Upgrading database version " + oldVersion);
			
			synchronized(mMessageManager) {
				Logger.normal(this, "Doing stuff");
			
				synchronized(Persistent.transactionLock(db)) {
					try {
						Persistent.checkedCommit(db, this);
					} catch(RuntimeException e) {
						Persistent.checkedRollbackAndThrow(db, this, e);
					}
				}
			}
			
			mConfig.setDatabaseFormatVersion(++oldVersion);
			mConfig.storeAndCommit();
			Logger.normal(this, "Upgraded database to version " + oldVersion);
		}
		*/
		
		if(oldVersion == 3) {
			Logger.normal(this, "Upgrading database version " + oldVersion);
			
			synchronized(mMessageManager) {
				synchronized(Persistent.transactionLock(db)) {
					try {
						final int copied = SubscribedBoard.upgradeDatabaseFormat3WithoutCommit(this, db);
						Logger.normal(this, "Copied " + copied + " descriptions of subscribed boards.");
						Persistent.checkedCommit(db, this);
					} catch(RuntimeException e) {
						Persistent.checkedRollbackAndThrow(db, this, e);
					}
				}
			}
			
			mConfig.setDatabaseFormatVersion(++oldVersion);
			mConfig.storeAndCommit();
			Logger.normal(this, "Upgraded database to version " + oldVersion);
		}
		
		if(oldVersion == Freetalk.DATABASE_FORMAT_VERSION)
			return;
		
		// No upgrade code available for the given database version. Prevent startup by throwing.
		
		if(oldVersion < 3) {
			// As part of adapting to fred's purge-db4o API changes with Freetalk branch
			// issue-0006912-compilefix-for-purge-db4o Freetalk shouldn't store FreenetURI objects
			// in its db4o database anymore because the db4o code was removed from FreenetURI by
			// fred. The backwards-compatible approach of upgrading old databases would have been
			// to keep the member variables of type FreenetURI in Freetalk's classes and move their
			// content to String variables in this upgrade function.
			// However given that Freetalk build0013 broke Freetalk completely in 2012 there likely
			// weren't any Freetalk users for the past 6 years and thus the effort to salvage those
			// databases isn't worth it.
			// Thus the type of the member variables was just changed to String without providing
			// code to preserve the old FreenetURI values.
			// If you want to write update code for rescuing an old database please see the commits
			// following the commit which added this comment for which FreenetURI fields were
			// affected. Revert them and do the same thing as WoT did with the FreenetURI problem.
			// However I would be thankful if you refrained from doing so, I'd like to use the
			// opportunity of Freetalk being out of use for 6 years to rewrite lots of it without
			// being restrained by legacy cruft :) In fact I can't promise that I will not refuse
			// to merge such changes, instead of filing a PR you should merely use them for
			// converting your database into something which can be consumed by this branch here.
			//
			// FIXME: Actually implement the above type change of the fields as part of fixing the
			// remaining compiler errors on this branch due to the FreenetURI change.
			
			throw new RuntimeException("Databases of the legacy Freetalk versions up to build0013"
				+ " aren't supported anymore, sorry. Staying compatible with that would impair"
				+ " development too much considering Freetalk wasn't working since 2012 anyway."
				+ " If you really need the data use Freetalk build0012 with fred build01467.");
		}
		
		throw new RuntimeException("Your database is too outdated to be upgraded automatically, please create a new one by deleting " 
				+ DATABASE_FILENAME + ". Contact the developers if you really need your old data.");
	}
	
	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private void databaseIntegrityTest() {
		Logger.normal(this, "Testing database integrity...");
		synchronized(mIdentityManager) {
		synchronized(mMessageManager) {
		synchronized(mTaskManager) {
			final Query q = db.query();
			q.constrain(Persistent.class);
	
			for(final Persistent p : new Persistent.InitializingObjectSet<Persistent>(this, q)) {
				try {
					p.databaseIntegrityTest();
				} catch(Exception e) {
					try {
						Logger.error(this, "Integrity test failed for " + p, e);
					} catch(Exception toStringException) {
						Logger.error(this, "Integrity test failed for object and toString also failed, toString-Exception below", toStringException);
						Logger.error(this, "Original integrity test failure below", e);
					}
				}
			}
		}
		}
		}
		Logger.normal(this, "Database integrity test finished.");
	}

	/**
	 * ATTENTION: This function is duplicated in the Web Of Trust plugin, please backport any changes.
	 */
	private void closeDatabase() {
		if(db == null) {
			Logger.warning(this, "Terminated already.");
			return;
		}
		
		synchronized(Persistent.transactionLock(db)) {
			try {
				System.gc();
				db.rollback();
				System.gc();
				db.close();
				db = null;
			}
			catch(RuntimeException e) {
				Logger.error(this, "Error while closing database", e);
			}
		}
	}
	
	public synchronized void handleWotConnected() {
		Logger.normal(this, "Connected to WoT plugin.");
		wotConnected = true;
		wotDisconnectionLogged = false;
	}
	
	private boolean wotConnected;
	
	/**
	 * True once {@link #handleWotDisconnected()} logged that WoT is not connected, until {@link #handleWotConnected()}: While WoT is
	 * not loaded, every attempt to connect to it calls handleWotDisconnected(), every few seconds, which must not log it again.
	 */
	private boolean wotDisconnectionLogged;

	public synchronized void handleWotDisconnected() {
		if(!wotDisconnectionLogged) {
			Logger.normal(this, "Disconnected from WoT plugin");
			wotDisconnectionLogged = true;
		}
		wotConnected = false;
	}
	
	public synchronized boolean wotConnected() {
		return wotConnected;
	}
	
	public boolean wotOutdated() {
		return false;
	}

	/**
	 * @return True if the WoT plugin is loaded, or if the node is starting it: The log-in page then waits for it. False if it is not
	 *     loaded at all, e.g. because it is not installed: The page then tells the user to load it. Takes no lock of Freetalk.
	 */
	public boolean isWoTLoadedOrStarting() {
		final PluginManager pluginManager = mPluginRespirator.getNode().getPluginManager();
		return pluginManager.isPluginLoaded(WOT_PLUGIN_NAME) || isWoTStarting(pluginManager);
	}

	/**
	 * Terminates the parts of Freetalk and closes the database. Also called by {@link #runPlugin(PluginRespirator)} if the startup
	 * failed, for example because the database format is newer than this Freetalk: Then the parts which were not created yet are null,
	 * and are skipped.
	 */
	@Override public void terminate() {
		if(logDEBUG) Logger.debug(this, "Terminating Freetalk ...");
		
		terminate(mWebInterface, WebInterface::terminate);
		terminate(mNNTPServer, FreetalkNNTPServer::terminate);
		terminate(mFCPInterface, FCPInterface::terminate);
		terminate(mTaskManager, PersistentTaskManager::terminate);
		terminate(mMessageListInserter, WoTMessageListInserter::terminate);
		terminate(mOldMessageListFetcher, WoTOldMessageListFetcher::terminate);
		terminate(mNewMessageListFetcher, WoTNewMessageListFetcher::stop);
		terminate(mMessageInserter, WoTMessageInserter::terminate);
		terminate(mMessageFetcher, WoTMessageFetcher::terminate);
		terminate(mMessageManager, WoTMessageManager::terminate);
		terminate(mIdentityManager, WoTIdentityManager::terminate);

		try {
			closeDatabase();
		} catch(Exception e) {
			Logger.error(this, "Error while closing database.", e);
		}
		
		if(logDEBUG) Logger.debug(this, "Freetalk plugin terminated.");
	}

	/**
	 * Terminates one part of Freetalk for {@link #terminate()}, unless it is null because it was not created. Logs its failure instead
	 * of throwing, so it does not prevent the termination of the other parts.
	 */
	private <T> void terminate(final T part, final Consumer<T> termination) {
		if(part == null)
			return;

		try {
			termination.accept(part);
		} catch(Exception e) {
			Logger.error(this, "Error during termination of " + part.getClass().getSimpleName(), e);
		}
	}
	
	/**
	 * Handles FCP messages, see {@link FCPInterface}. fred uses this for clients which send
	 * FCPPluginMessage on its FCP port, and for plugins which use
	 * PluginRespirator.connectToOtherPlugin().
	 */
	@Override public FCPPluginMessage handlePluginFCPMessage(
			FCPPluginConnection connection, FCPPluginMessage message) {
		
		return mFCPInterface.handlePluginFCPMessage(connection, message);
	}
	
	/**
	 * Handles FCP messages of plugins which use the legacy PluginTalker, see {@link FCPInterface}.
	 * 
	 * @deprecated fred replaced the API {@link FredPluginFCP} with
	 *     {@link ServerSideFCPMessageHandler}. Remove this when fred removes FredPluginFCP.
	 */
	@Deprecated
	@Override public void handle(
			PluginReplySender replysender, SimpleFieldSet params, Bucket data, int accesstype) {
		
		mFCPInterface.handle(replysender, params, data, accesstype);
	}
	
	public PluginRespirator getPluginRespirator() {
		return mPluginRespirator;
	}
	
	public Configuration getConfig() {
		return mConfig;
	}
	
	protected ExtObjectContainer getDatabase() {
		return db;
	}
	
	public WoTIdentityManager getIdentityManager() {
		return mIdentityManager;
	}
	
	public WoTMessageInserter getMessageInserter() {
		return mMessageInserter;
	}
	
	public WoTMessageManager getMessageManager() {
		return mMessageManager;
	}
	
	public PersistentTaskManager getTaskManager() {
		return mTaskManager;
	}
	
	public WoTNewMessageListFetcher getNewMessageListFetcher() {
		return mNewMessageListFetcher;
	}
	
	public WoTOldMessageListFetcher getOldMessageListFetcher() {
		return mOldMessageListFetcher;
	}
	
	public WoTMessageFetcher getMessageFetcher() {
		return mMessageFetcher;
	}	

	@Override public String getVersion() {
		return Version.getMarketingVersion();
	}

	@Override public long getRealVersion() {
		return Version.getRealVersion();
	}

    /**
     * This code is only used by FredPluginL10n...
     * 
     * @param arg0
     * @return
     */
    @Override public String getString(String arg0) {
        return getBaseL10n().getString(arg0);
    }

	
    /**
     * This code is only called during startup or when the user
     * selects another language in the UI.
     * @param newLanguage Language to use.
     */
    @Override public void setLanguage(final BaseL10n.LANGUAGE newLanguage) {
        Freetalk.l10n = new PluginL10n(this, newLanguage);
        if(logDEBUG) Logger.debug(this, "Set LANGUAGE to: " + newLanguage.isoCode);
    }

	@Override public void setTheme(THEME newTheme) {
		mTheme = newTheme;
		if(logDEBUG) Logger.debug(this, "Set THEME to: " + mTheme.code);
	}

    /**
     * This is where our L10n files are stored.
     * @return Path of our L10n files.
     */
    @Override public String getL10nFilesBasePath() {
        return "plugins/Freetalk/l10n/";
    }

    /**
     * This is the mask of our L10n files : lang_en.l10n, lang_de.10n, ...
     * @return Mask of the L10n files.
     */
    @Override public String getL10nFilesMask() {
        return "lang_${lang}.l10n";
    }

    /**
     * Override L10n files are stored on the disk, their names should be explicit
     * we put here the plugin name, and the "override" indication. Plugin L10n
     * override is not implemented in the node yet.
     * @return Mask of the override L10n files.
     */
    @Override public String getL10nOverrideFilesMask() {
        return "Freetalk_lang_${lang}.override.l10n";
    }

    /**
     * Get the ClassLoader of this plugin. This is necessary when getting
     * resources inside the plugin's Jar, for example L10n files.
     * @return
     */
    @Override public ClassLoader getPluginClassLoader() {
        return Freetalk.class.getClassLoader();
    }
    
    /**
     * BaseL10n object can be accessed statically to get L10n data from anywhere.
     *
     * @return L10n object.
     */
    public BaseL10n getBaseL10n() {
        return Freetalk.l10n.getBase();
    }
}
