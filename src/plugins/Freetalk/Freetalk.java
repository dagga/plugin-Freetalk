/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Consumer;

import plugins.Freetalk.WoT.WoTAttachmentInserter;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTMessageFetcher;
import plugins.Freetalk.WoT.WoTMessageInserter;
import plugins.Freetalk.WoT.WoTMessageListInserter;
import plugins.Freetalk.WoT.WoTMessageListXML;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTMessageXML;
import plugins.Freetalk.WoT.WoTNewMessageListFetcher;
import plugins.Freetalk.WoT.WoTOldMessageListFetcher;
import plugins.Freetalk.WoT.WoTUserData;
import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.Query;
import plugins.Freetalk.database.h2.H2Database;
import plugins.Freetalk.tasks.PersistentTaskManager;
import plugins.Freetalk.ui.FCP.FCPInterface;
import plugins.Freetalk.ui.NNTP.FreetalkNNTPServer;
import plugins.Freetalk.ui.web.OldDatabaseNotice;
import plugins.Freetalk.ui.web.WebInterface;
import plugins.Freetalk.util.CurrentTimeUTC;


import freenet.clients.fcp.FCPPluginConnection;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.clients.http.PageMaker.THEME;
import freenet.l10n.BaseL10n;
import freenet.l10n.PluginL10n;
import freenet.node.useralerts.UserAlert;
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
import freenet.support.api.Bucket;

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
	 * name of WoT's JAR, or its URL. Used by {@link #isWoTLoadedOrStarting()}. */
	private static final String WOT_PLUGIN_FILENAME = "WebOfTrust";
	public static final String WOT_PLUGIN_URI = "/WebOfTrust";
	public static final String WOT_CONTEXT = PLUGIN_TITLE;
	public static final String DATABASE_FILENAME = PLUGIN_TITLE + H2Database.FILE_EXTENSION;
	/** The database of version 0.3 and older. This version cannot read it, see {@link #hasOnlyOldDatabase(File)}, and never changes it. */
	public static final String DB4O_DATABASE_FILENAME = PLUGIN_TITLE + ".db4o";
	/**
	 * Version 4 is the first one of {@link #DATABASE_FILENAME}, lower ones only existed in {@link #DB4O_DATABASE_FILENAME}.
	 * Increase it if older versions of Freetalk must not open the database anymore, and add the upgrade to {@link #upgradeDatabase()}. */
	public static final int DATABASE_FORMAT_VERSION = 4;

	/* References from the node */
	
	private PluginRespirator mPluginRespirator;

	private static PluginL10n l10n;
	
	private THEME mTheme;

	
	/* The plugin's own references */
	
	private Database db;
	
	private Configuration mConfig;
	
	private WoTIdentityManager mIdentityManager;
	
	private WoTMessageManager mMessageManager;
	
	private WoTMessageXML mMessageXML;
	
	private WoTMessageListXML mMessageListXML;
	
	private WoTMessageFetcher mMessageFetcher;
	
	private WoTMessageInserter mMessageInserter;
	
	private WoTAttachmentInserter mAttachmentInserter;
	
	private WoTOldMessageListFetcher mOldMessageListFetcher;
	
	private WoTNewMessageListFetcher mNewMessageListFetcher;
	
	private WoTMessageListInserter mMessageListInserter;
	
	private PersistentTaskManager mTaskManager;
	
	private DatabaseCopies mDatabaseCopies;
	
	private AttachmentFiles mAttachmentFiles;
	
	private AttachmentDrafts mAttachmentDrafts;
	
	private WoTUserData mUserData;
	
	/** Null if the database did not have to be replaced. */
	private UserAlert mDatabaseAlert;

	/** Volatile: The threads of the node use it in {@link #getString(String)}, also while Freetalk starts. */
	private volatile WebInterface mWebInterface;
	
	/** Volatile: The threads of the node use it, also while Freetalk starts after {@link #showOldDatabaseNotice(File)}. */
	private volatile FCPInterface mFCPInterface;
	
	private FreetalkNNTPServer mNNTPServer;
	
	/** Null if Freetalk started normally, see {@link #showOldDatabaseNotice(File)}. */
	private OldDatabaseNotice mOldDatabaseNotice;
	
	/**
	 * Held while Freetalk starts and while it terminates: The start which the user chose in the {@link OldDatabaseNotice} is in a thread
	 * of its own, so the user can unload Freetalk meanwhile. The parts must then be complete before they are terminated.
	 */
	private final Object mStartupLock = new Object();
	
	/** True once {@link #terminate()} was called: A start which is waiting then must not begin. Set without the lock, so it is noticed. */
	private volatile boolean mIsTerminated = false;
	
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
	Freetalk(Database database, AttachmentFiles attachmentFiles) {
		db = database;
		mAttachmentFiles = attachmentFiles;
		mAttachmentDrafts = new AttachmentDrafts(attachmentFiles);
		
		mConfig = Configuration.loadOrCreate(this, db);
		if(mConfig.getDatabaseFormatVersion() > Freetalk.DATABASE_FORMAT_VERSION)
			throw new RuntimeException("The Freetalk plugin's database format is newer than the Freetalk plugin which is being used.");
		
		mIdentityManager = new WoTIdentityManager(this);
		mMessageManager = new WoTMessageManager(this);
		mTaskManager = new PersistentTaskManager(this, db);
		
		upgradeDatabase();
	}

	/**
	 * Starts Freetalk, unless there is only a database which this version cannot read: Then it only shows a page which tells that, and the
	 * user decides. Does not wait for the user: The node considers Freetalk as loaded once this returns.
	 */
	@Override public void runPlugin(PluginRespirator myPR) {
		synchronized(mStartupLock) {
			try {
				Logger.normal(this, "Plugin starting up...");
				mPluginRespirator = myPR;

				final File directory = getUserDataDirectory();
				if(hasOnlyOldDatabase(directory))
					showOldDatabaseNotice(directory);
				else
					start(directory);
			} catch(RuntimeException e) {
				Logger.error(this, "Startup failed!", e);
				terminate();
				throw e;
			}
		}
	}

	/**
	 * @return True if the data of the user is in the database of version 0.3 or older only. Also if version 0.4 could not copy it: It then
	 *     continued to use the old one. Starting with an empty database would look as if everything was lost. False if the database of this
	 *     version existed and is missing: {@link DatabaseOpener} replaces it.
	 */
	static boolean hasOnlyOldDatabase(File directory) {
		return new File(directory, DB4O_DATABASE_FILENAME).exists() && !new File(directory, DATABASE_FILENAME).exists()
			&& !DatabaseOpener.canReplaceDatabase(directory);
	}

	/** Shows the page which tells how to keep the old data, instead of starting. See {@link OldDatabaseNotice}. */
	private void showOldDatabaseNotice(File directory) {
		// The user directory of the node may be relative, for example "."
		final File oldDatabase = new File(directory, DB4O_DATABASE_FILENAME).toPath().toAbsolutePath().normalize().toFile();
		Logger.error(this, "Not starting: Found only " + oldDatabase + ", the database of version 0.3 and older, which this version cannot"
			+ " read. The file was not changed. To keep your data, load version " + OldDatabaseNotice.CONVERTER_VERSION + " once, which copies"
			+ " it, then load this version again. Version " + OldDatabaseNotice.CONVERTER_VERSION + " is available at "
			+ OldDatabaseNotice.CONVERTER_RELEASE_URI + " and " + OldDatabaseNotice.CONVERTER_FREENET_KEY + " - To start without the old data,"
			+ " use the page " + PLUGIN_URI + "/ of your node.");

		mFCPInterface = FCPInterface.refusing("Freetalk did not start: It cannot read the database of an old version, see its web interface");
		mOldDatabaseNotice = new OldDatabaseNotice(this, oldDatabase, () ->
			mPluginRespirator.getNode().executor.execute(() -> startWithoutOldData(directory), "Freetalk startup"));
		mOldDatabaseNotice.register();
	}

	/** Starts Freetalk with an empty database, because the user chose it in the {@link OldDatabaseNotice}. */
	void startWithoutOldData(File directory) {
		synchronized(mStartupLock) {
			if(mIsTerminated)
				return;

			// As the node does for runPlugin(): The threads which are started inherit it
			final Thread thread = Thread.currentThread();
			final ClassLoader oldClassLoader = thread.getContextClassLoader();
			thread.setContextClassLoader(getPluginClassLoader());
			try {
				Logger.normal(this, "Starting without the old data, as the user chose...");
				mFCPInterface = FCPInterface.refusing("Freetalk is starting");
				start(directory);
			} catch(RuntimeException | Error e) {
				Logger.error(this, "Startup failed!", e);
				terminateParts();
				// Unlike runPlugin() this cannot tell the node that loading Freetalk failed
				mOldDatabaseNotice.showFailure();
			} finally {
				thread.setContextClassLoader(oldClassLoader);
			}
		}
	}

	/** @param directory The directory of the database. It is created if it does not exist. */
	private void start(File directory) {
		if(new File(directory, DB4O_DATABASE_FILENAME).exists() && new File(directory, DATABASE_FILENAME).exists()) {
			Logger.warning(this, new File(directory, DB4O_DATABASE_FILENAME) + " is not needed anymore, " + DATABASE_FILENAME
				+ " replaced it. You can delete it. It contains the private keys of your identities.");
		}

		if(logDEBUG) Logger.debug(this, "Opening database...");
		final DatabaseOpener opener;
		try {
			opener = new DatabaseOpener(directory, CurrentTimeUTC.get());
		} catch(IOException e) {
			throw new UncheckedIOException(e);
		}
		final H2Database database = opener.getDatabase();
		db = database;
		if(opener.wasReplaced()) {
			mDatabaseAlert = DatabaseReplacedAlert.create(getBaseL10n(), opener);
			mPluginRespirator.getNode().clientCore.alerts.register(mDatabaseAlert);
		}
		if(logDEBUG) Logger.debug(this, "Database opened.");
		
		mConfig = Configuration.loadOrCreate(this, db);
		// FIXME: We need to open the database in read-only mode to decide this, like WoT was
		// somewhat recently changed to do. I don't recall the reason of it right now but it should
		// be possible to obtain from the commit history of WoT. What I can say is that it caused
		// severe database breakage to not do so so please DO investigate this before a release.
		if(mConfig.getDatabaseFormatVersion() > Freetalk.DATABASE_FORMAT_VERSION)
			throw new RuntimeException("The Freetalk plugin's database format is newer than the Freetalk plugin which is being used.");
		
		// Create & start the core classes
		
		mAttachmentFiles = new AttachmentFiles(directory);
		mAttachmentDrafts = new AttachmentDrafts(mAttachmentFiles);
		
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
		
		mUserData = new WoTUserData(this, opener.getUserDataFile(), mPluginRespirator.getNode().executor);
		try {
			mUserData.restoreAtStartup(); // Before the message inserter starts, see there
		} catch(IOException e) {
			Logger.error(this, "Cannot write the user data file", e);
		}
		// After the user data, because it can contain messages with files, and before their files are inserted
		mMessageManager.checkOutgoingAttachments(mUserData.getAttachedFiles());
		
		if(logDEBUG) Logger.debug(this, "Creating message inserter...");
		mMessageInserter = new WoTMessageInserter(mPluginRespirator.getNode(), mPluginRespirator.getHLSimpleClient(), "Freetalk WoTMessageInserter",
				mIdentityManager, mMessageManager, mMessageXML);
		mMessageInserter.start();

		if(logDEBUG) Logger.debug(this, "Creating attachment inserter...");
		mAttachmentInserter = new WoTAttachmentInserter(this, mPluginRespirator.getNode(), mPluginRespirator.getHLSimpleClient(), mMessageInserter);
		mAttachmentInserter.start();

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
		
		mDatabaseCopies = new DatabaseCopies(directory, database, mPluginRespirator.getNode().executor);
		mDatabaseCopies.start();
		mUserData.start();
		
		// Create & start the UI
		
		if(mOldDatabaseNotice != null)
			mOldDatabaseNotice.unregister(); // Not before: It shows meanwhile that Freetalk is starting. Both use the same menu.
		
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
		
		if(oldVersion == Freetalk.DATABASE_FORMAT_VERSION)
			return;
		
		// No upgrade code available for the given database version. Prevent startup by throwing.
		
		throw new RuntimeException("The database " + DATABASE_FILENAME + " has the unknown format version " + oldVersion
			+ ", this version of Freetalk needs version " + Freetalk.DATABASE_FORMAT_VERSION + " and cannot upgrade it.");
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
	 * and are skipped. If the user chose to start without the old data and it is still starting, this waits until it is complete.
	 */
	@Override public void terminate() {
		mIsTerminated = true;
		synchronized(mStartupLock) {
			terminate(mOldDatabaseNotice, OldDatabaseNotice::unregister);
			terminateParts();
		}
	}

	private void terminateParts() {
		if(logDEBUG) Logger.debug(this, "Terminating Freetalk ...");
		
		terminate(mFCPInterface, FCPInterface::terminate);
		if(db == null) {
			if(logDEBUG) Logger.debug(this, "The database is not open: Nothing else was started, or it was terminated already.");
			return;
		}
		
		terminate(mDatabaseAlert, alert -> mPluginRespirator.getNode().clientCore.alerts.unregister(alert));
		terminate(mWebInterface, WebInterface::terminate);
		terminate(mNNTPServer, FreetalkNNTPServer::terminate);
		terminate(mDatabaseCopies, DatabaseCopies::terminate);
		terminate(mUserData, WoTUserData::terminate);
		terminate(mTaskManager, PersistentTaskManager::terminate);
		terminate(mMessageListInserter, WoTMessageListInserter::terminate);
		terminate(mOldMessageListFetcher, WoTOldMessageListFetcher::terminate);
		terminate(mNewMessageListFetcher, WoTNewMessageListFetcher::stop);
		terminate(mAttachmentInserter, WoTAttachmentInserter::terminate);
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
	
	protected Database getDatabase() {
		return db;
	}

	/** @return True after {@link #terminate()}. */
	public boolean isDatabaseClosed() {
		return db == null || db.isClosed();
	}
	
	public WoTIdentityManager getIdentityManager() {
		return mIdentityManager;
	}
	
	public WoTMessageInserter getMessageInserter() {
		return mMessageInserter;
	}
	
	public WoTAttachmentInserter getAttachmentInserter() {
		return mAttachmentInserter;
	}
	
	public WoTMessageManager getMessageManager() {
		return mMessageManager;
	}
	
	/** The files which the user attached to messages, see {@link WoTMessageManager#postMessageWithFiles}. */
	public AttachmentFiles getAttachmentFiles() {
		return mAttachmentFiles;
	}
	
	/** The files which the user chose for messages which are not posted yet. */
	public AttachmentDrafts getAttachmentDrafts() {
		return mAttachmentDrafts;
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
     * Used by the node for the menu, on each of its pages: Must not wait for anything.
     */
    @Override public String getString(String key) {
        final WebInterface webInterface = mWebInterface;
        return webInterface != null ? webInterface.getMenuString(key) : getBaseL10n().getString(key);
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
