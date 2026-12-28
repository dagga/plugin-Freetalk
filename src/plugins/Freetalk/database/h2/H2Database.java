/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.database.h2;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.h2.Driver;
import org.h2.api.ErrorCode;
import org.h2.engine.SessionLocal;
import org.h2.index.Cursor;
import org.h2.index.Index;
import org.h2.jdbc.JdbcConnection;
import org.h2.result.Row;
import org.h2.result.SearchRow;
import org.h2.table.TableType;
import org.h2.engine.Constants;

import plugins.Freetalk.Persistent;
import plugins.Freetalk.database.Database;
import plugins.Freetalk.database.DatabaseListener;
import plugins.Freetalk.database.Query;
import freenet.support.Logger;

/**
 * Stores the objects in a file of the SQL database H2, see https://h2database.com/ : Each {@link Table} contains the objects of one class and
 * of its subclasses.
 *
 * What was committed must survive if the node is killed, if the power fails or if the disk is full. The defaults of H2 do not guarantee that,
 * so do not change {@link #SETTINGS}, {@link SafeFilePath}, {@link #create(File)} or the version of H2 without testing it again.
 *
 * There is one connection for all threads, and thus one transaction. All access to it is synchronized on this object. No other lock is taken
 * while holding it, so it cannot cause a deadlock.
 *
 * {@link #mObjects} contains the objects which are in use, so there is only one object in memory for each row. An object to which a field
 * refers is created without reading its fields. {@link #activate(Object, int)} reads them.
 */
public final class H2Database implements Database {

	/** The extension which H2 adds to the name of the file. */
	public static final String FILE_EXTENSION = Constants.SUFFIX_MV_FILE;

	/**
	 * <ul>
	 * <li>WRITE_DELAY=0: H2 writes each commit immediately. Otherwise a commit could be lost, or a part of it.</li>
	 * <li>DB_CLOSE_ON_EXIT=FALSE: Freetalk closes the database when the node shuts down.</li>
	 * <li>TRACE_LEVEL_FILE=0: No log file. Errors are thrown as exceptions, which Freetalk logs.</li>
	 * <li>CACHE_SIZE: In KiB.</li>
	 * <li>MAX_MEMORY_ROWS: No limit. H2 would write larger results to the directory for temporary files, without {@link SafeFilePath}.</li>
	 * </ul>
	 */
	private static final String SETTINGS = ";WRITE_DELAY=0;DB_CLOSE_ON_EXIT=FALSE;TRACE_LEVEL_FILE=0;CACHE_SIZE=16384;MAX_MEMORY_ROWS="
		+ Integer.MAX_VALUE;

	/** The IDs of new objects are taken from this sequence. An ID is never used again, so a reference to a deleted object stays invalid. */
	private static final String ID_SEQUENCE = "OBJECT_ID_SEQUENCE";

	/** The increment of {@link #ID_SEQUENCE}. */
	private static final int IDS_PER_SEQUENCE_VALUE = 100;

	private final File mFile;

	/** Is replaced by {@link #rollback()} if H2 closed it because of an error. */
	private Connection mConnection;

	private final List<Table> mTables;

	private final Map<Class<?>, ClassMapping> mClasses = new IdentityHashMap<Class<?>, ClassMapping>();

	/** The table which contains the objects to which a field of the given type can refer. Filled by {@link #getTable(Class)}. */
	private final Map<Class<?>, Table> mTablesOfTypes = new IdentityHashMap<Class<?>, Table>();

	/** Key = SQL. The number of different statements is limited because the values are parameters. */
	private final Map<String, PreparedStatement> mStatements = new HashMap<String, PreparedStatement>();

	/** Key = ID. The objects which are in memory. */
	private final Map<Long, StoredObject> mObjects = new HashMap<Long, StoredObject>();

	/** Contains the values of {@link #mObjects} whose object was garbage collected. */
	private final ReferenceQueue<Persistent> mCollectedObjects = new ReferenceQueue<Persistent>();

	/** Key = ID of an object which was stored or deleted since the last commit. Value = whether it was stored at the last commit. */
	private final Map<Long, Boolean> mStoredBeforeTransaction = new HashMap<Long, Boolean>();

	/**
	 * Key = ID. The objects which were deleted since the last commit: The objects which refer to them must get them until then, because the
	 * deletion can be undone by {@link #rollback()}.
	 */
	private final Map<Long, Persistent> mDeletedObjects = new HashMap<Long, Persistent>();

	private final List<DatabaseListener> mListeners = new CopyOnWriteArrayList<DatabaseListener>();

	private long mNextID = 0;

	/**
	 * Contains the number of rows of each table. If a small part of the file is damaged, H2 may open it without an error, but with an empty table.
	 * This is how {@link #check()} notices it.
	 */
	private static final String ROW_COUNTS = "ROW_COUNTS";

	private static final String UPDATE_ROW_COUNT = "UPDATE \"" + ROW_COUNTS + "\" SET \"ROW_COUNT\" = \"ROW_COUNT\" + ? WHERE \"TABLE_NAME\" = ?";

	/** The row of {@link #ROW_COUNTS} which contains {@link #getCommitCount()} instead of the number of rows of a table. */
	private static final String COMMITS = "COMMITS";

	/** By how much {@link #ROW_COUNTS} must be changed at the next commit. Key = name of the table. */
	private final Map<String, Long> mRowCountChanges = new TreeMap<String, Long>();

	/** The first ID which must not be used before getting the next value of {@link #ID_SEQUENCE}. */
	private long mEndOfIDs = 0;

	/** More than {@link #check(File)} needs: the cache of H2, and {@link #ROWS_PER_READ} rows. */
	private static final long MEMORY_FOR_CHECK = 64 * 1024 * 1024;

	/** How many rows {@link #readAll(Connection)} has in memory at once. */
	private static final int ROWS_PER_READ = 1000;

	/** Those which {@link #mConnection} uses. */
	private final List<FileChannel> mFiles = new ArrayList<FileChannel>();

	private boolean mClosed = false;

	/**
	 * Opens the database, creates it if the file does not exist.
	 *
	 * @param file Its name must end with {@link #FILE_EXTENSION}.
	 * @param classes All persistent classes, see {@link plugins.Freetalk.PersistentClasses}.
	 */
	public static H2Database open(File file, Collection<Class<? extends Persistent>> classes) {
		Logger.normal(H2Database.class, "Opening database using H2 " + Constants.FULL_VERSION);
		try {
			if(!file.exists())
				create(file);
			return new H2Database(file, Table.create(classes));
		} catch(IOException e) {
			throw new DatabaseException(e);
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
	}

	/** Creates an empty database with a temporary name: If the node is killed meanwhile, H2 may not be able to open the file. */
	private static void create(File file) throws IOException, SQLException {
		final File temporaryFile = new File(getPathWithoutExtension(file) + ".new" + FILE_EXTENSION);
		Files.deleteIfExists(temporaryFile.toPath());
		final List<FileChannel> files = new ArrayList<FileChannel>();
		try {
			final Connection connection = connect(temporaryFile, "", files);
			try {
				connection.createStatement().execute("CHECKPOINT SYNC");
			} finally {
				connection.close(); // Also closes the database because there is no other connection
			}
		} finally {
			closeFiles(files);
		}
		Files.move(temporaryFile.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE);
	}

	private static String getPathWithoutExtension(File file) {
		final String path = file.getAbsolutePath();
		if(!path.endsWith(FILE_EXTENSION))
			throw new IllegalArgumentException("Name does not end with " + FILE_EXTENSION + ": " + file);
		return path.substring(0, path.length() - FILE_EXTENSION.length());
	}

	/** @param files The files which H2 opens are added to it: The caller must close them with {@link #closeFiles(List)} afterwards. */
	private static Connection connect(File file, String additionalSettings, List<FileChannel> files) throws SQLException {
		SafeFilePath.register();
		final Properties login = new Properties();
		login.setProperty("user", "sa");
		login.setProperty("password", "");
		final Driver driver = new Driver();
		// java.sql.DriverManager does not work with the class loader of plugins, and would refer to it forever.
		Driver.unload();
		SafeFilePath.recordOpenedFiles(files);
		try {
			return driver.connect("jdbc:h2:" + SafeFilePath.PREFIX + getPathWithoutExtension(file) + SETTINGS + additionalSettings, login);
		} finally {
			SafeFilePath.recordOpenedFiles(null);
		}
	}

	/** Closes what H2 left open because of an error, see {@link SafeFilePath#recordOpenedFiles(java.util.Collection)}. */
	private static void closeFiles(List<FileChannel> files) {
		for(FileChannel file : files) {
			try {
				file.close(); // Does nothing if it is closed already
			} catch(IOException e) {
				Logger.error(H2Database.class, "Closing the file failed", e);
			}
		}
		files.clear();
	}

	private H2Database(File file, List<Table> tables) throws SQLException {
		mFile = file;
		mTables = tables;
		for(Table table : tables) {
			for(ClassMapping mapping : table.mClasses)
				mClasses.put(mapping.mClass, mapping);
		}
		connect();
	}

	/** Also adds what is missing because the database was created by an older version of Freetalk. */
	private void connect() throws SQLException {
		mStatements.clear();
		mNextID = mEndOfIDs = 0;
		closeFiles(mFiles);
		try {
			mConnection = connect(mFile, ";IFEXISTS=TRUE", mFiles);
			final Statement statement = mConnection.createStatement();
			try {
				// H2 locks the file, but another connection of the same process would use the same database.
				final ResultSet sessions = statement.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS");
				sessions.next();
				if(sessions.getInt(1) != 1)
					throw new SQLException("The database is open already: " + mFile, null, ErrorCode.DATABASE_ALREADY_OPEN_1); // As if another process used it

				// NO CACHE: H2 would skip IDs if it was not closed.
				statement.execute("CREATE SEQUENCE IF NOT EXISTS \"" + ID_SEQUENCE + "\" START WITH 1 INCREMENT BY " + IDS_PER_SEQUENCE_VALUE + " NO CACHE");
				final boolean hasRowCounts = addRowCountsOfNewTables();
				for(Table table : mTables)
					createTable(statement, table);
				if(!hasRowCounts)
					createRowCounts(statement);
			} finally {
				statement.close();
			}

			mConnection.setAutoCommit(false);
		} catch(SQLException | RuntimeException e) {
			try {
				if(mConnection != null)
					mConnection.close();
			} finally {
				closeFiles(mFiles);
			}
			throw e;
		}
	}

	/**
	 * Must be called before the tables are created: If the node is killed in between, a table without a number would look damaged.
	 *
	 * @return False if {@link #ROW_COUNTS} does not exist, because the database is new or was created by Freetalk 0.4.
	 */
	private boolean addRowCountsOfNewTables() throws SQLException {
		final List<String> existingTables = getTableNames(mConnection);
		if(!existingTables.contains(ROW_COUNTS))
			return false;
		final Map<String, Long> counts = getRowCounts(mConnection);
		for(Table table : mTables) {
			if(!existingTables.contains(table.mName) && !counts.containsKey(table.mName))
				executeUpdate("INSERT INTO \"" + ROW_COUNTS + "\" VALUES(?, 0)", table.mName);
		}
		if(!counts.containsKey(COMMITS))
			executeUpdate("INSERT INTO \"" + ROW_COUNTS + "\" VALUES(?, 0)", COMMITS);
		return true;
	}

	/** Uses a temporary name until it is complete, because the node may be killed meanwhile. */
	private void createRowCounts(Statement statement) throws SQLException {
		final String temporaryName = ROW_COUNTS + "_NEW";
		statement.execute("DROP TABLE IF EXISTS \"" + temporaryName + '"');
		statement.execute("CREATE TABLE \"" + temporaryName + "\"(\"TABLE_NAME\" VARCHAR PRIMARY KEY, \"ROW_COUNT\" BIGINT NOT NULL)");
		for(Table table : mTables)
			statement.execute("INSERT INTO \"" + temporaryName + "\" SELECT '" + table.mName + "', COUNT(*) FROM \"" + table.mName + '"');
		statement.execute("INSERT INTO \"" + temporaryName + "\" VALUES('" + COMMITS + "', 0)");
		statement.execute("ALTER TABLE \"" + temporaryName + "\" RENAME TO \"" + ROW_COUNTS + '"');
	}

	/** @return The content of {@link #ROW_COUNTS}, which must exist. */
	private static Map<String, Long> getRowCounts(Connection connection) throws SQLException {
		final Map<String, Long> result = new TreeMap<String, Long>();
		final Statement statement = connection.createStatement();
		try {
			final ResultSet row = statement.executeQuery("SELECT \"TABLE_NAME\", \"ROW_COUNT\" FROM \"" + ROW_COUNTS + '"');
			while(row.next())
				result.put(row.getString(1), row.getLong(2));
		} finally {
			statement.close();
		}
		return result;
	}

	/** Also adds the columns and indices which are missing because the table was created by an older version of Freetalk. */
	private static void createTable(Statement statement, Table table) throws SQLException {
		final boolean isNew = !finishAddingColumn(statement, table);
		final StringBuilder sql = new StringBuilder("CREATE TABLE IF NOT EXISTS \"" + table.mName + "\"(\"" + Table.ID_COLUMN
			+ "\" BIGINT PRIMARY KEY, \"" + Table.CLASS_COLUMN + "\" VARCHAR NOT NULL");
		for(Column column : table.mColumns.values())
			sql.append(", \"").append(column.mName).append("\" ").append(column.mSQLType);
		statement.execute(sql.append(')').toString());

		final Set<String> existingColumns = new HashSet<String>();
		final ResultSet result = statement.executeQuery("SELECT * FROM \"" + table.mName + "\" WHERE FALSE");
		for(int i = 1; i <= result.getMetaData().getColumnCount(); ++i)
			existingColumns.add(result.getMetaData().getColumnName(i));
		result.close();
		for(Column column : table.mColumns.values()) {
			if(!existingColumns.contains(column.mName))
				statement.execute("ALTER TABLE \"" + table.mName + "\" ADD COLUMN \"" + column.mName + "\" " + column.mSQLType);
		}

		if(isNew) {
			// Until H2 has statistics it would prefer the index of the class to better ones, and queries which were prepared then keep it.
			setSelectivity(statement, table, Table.CLASS_COLUMN, 1);
			for(Column column : table.mIndexedColumns) {
				if(column.hasReferences())
					setSelectivity(statement, table, column.mName, 10); // The default is 50
			}
		}

		createIndex(statement, table, Table.CLASS_COLUMN);
		for(Column column : table.mIndexedColumns)
			createIndex(statement, table, column.mName);
	}

	/**
	 * To add a column H2 copies the table to a new one with a temporary name, deletes the old one, and renames the new one. These are separate
	 * transactions. So if the node was killed the table may have the temporary name.
	 *
	 * @return False if the table does not exist.
	 */
	private static boolean finishAddingColumn(Statement statement, Table table) throws SQLException {
		boolean exists = false;
		final List<String> copies = new ArrayList<String>();
		final ResultSet tables = statement.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'");
		while(tables.next()) {
			final String name = tables.getString(1);
			if(name.equals(table.mName))
				exists = true;
			else if(name.matches(table.mName + "_COPY_[0-9]+_[0-9]+"))
				copies.add(name);
		}
		tables.close();

		if(!exists && copies.size() > 1)
			throw new DatabaseException("The table " + table.mName + " is missing, and there is more than one copy of it: " + copies);

		for(String copy : copies) {
			if(exists)
				statement.execute("DROP TABLE \"" + copy + '"'); // It may be incomplete
			else {
				Logger.error(H2Database.class, "Adding a column was interrupted, using the copy of the table: " + copy);
				statement.execute("ALTER TABLE \"" + copy + "\" RENAME TO \"" + table.mName + '"');
				exists = true;
			}
		}
		return exists;
	}

	private static void setSelectivity(Statement statement, Table table, String column, int percent) throws SQLException {
		statement.execute("ALTER TABLE \"" + table.mName + "\" ALTER COLUMN \"" + column + "\" SELECTIVITY " + percent);
	}

	private static void createIndex(Statement statement, Table table, String column) throws SQLException {
		statement.execute("CREATE INDEX IF NOT EXISTS \"INDEX_" + table.mName + "_" + column + "\" ON \"" + table.mName + "\"(\"" + column + "\")");
	}

	@Override public Query query() {
		return new H2Query(this);
	}

	@Override public synchronized void store(Object object) {
		for(DatabaseListener listener : mListeners)
			listener.beforeStore(object);

		storePersistent((Persistent)object);
	}

	private void storePersistent(Persistent object) {
		final ClassMapping mapping = getMapping(object.getClass());
		StoredObject state = getState(object);
		final boolean isNew = state == null || !state.mStored;

		if(isNew) {
			if(state == null)
				state = addToMemory(object, newID(), false, true);
			// Before the values of the fields are obtained, because the objects to which they refer may refer to this object.
			state.mStored = true;
			state.mActive = true;
		} else if(!state.mActive)
			throw new IllegalStateException("Object must be activated before it is stored: " + object);
		mStoredBeforeTransaction.putIfAbsent(state.mID, !isNew);

		executeUpdate(isNew ? mapping.mInsertSQL : mapping.mUpdateSQL, getRow(mapping, object, state.mID));
		if(isNew)
			mRowCountChanges.merge(mapping.mTable.mName, 1L, Long::sum);
	}

	/** @return The parameters for {@link ClassMapping#mInsertSQL} and {@link ClassMapping#mUpdateSQL}. */
	private Object[] getRow(ClassMapping mapping, Persistent object, long id) {
		final Object[] result = new Object[mapping.mColumns.size() + 1];
		int i = 0;
		for(Column column : mapping.mColumns)
			result[i++] = column.toSQL(this, column.get(object));
		result[i] = id;
		return result;
	}

	/** Does nothing: The content of a collection is stored in the row of the object to which it belongs, by {@link #store(Object)}. */
	@Override public void storeCollection(Object collection, int depth) { }

	/** Does nothing, see {@link #storeCollection(Object, int)}. */
	@Override public void deleteCollection(Object collection) { }

	@Override public synchronized void delete(Object object) {
		final StoredObject state = getState((Persistent)object);
		if(state == null || !state.mStored)
			return;

		mStoredBeforeTransaction.putIfAbsent(state.mID, true);
		final ClassMapping mapping = getMapping(object.getClass());
		executeUpdate(mapping.mDeleteSQL, state.mID);
		mRowCountChanges.merge(mapping.mTable.mName, -1L, Long::sum);
		state.mStored = false;
		mDeletedObjects.put(state.mID, (Persistent)object);
	}

	@Override public void activate(Object object, int depth) {
		if(depth < 1 || object == null)
			return;

		if(object instanceof Persistent) {
			final Persistent persistent = (Persistent)object;
			final StoredObject state = getState(persistent);
			if(state == null)
				return;

			if(!state.mActive)
				readFields(persistent, state);

			if(depth > 1) {
				for(Column column : getMapping(persistent.getClass()).mColumns) {
					if(column.hasReferences()) {
						final Object value = column.get(persistent);
						if(value != null)
							column.activateValue(this, value, depth - 1);
					}
				}
			}
		} else if(object instanceof Collection) {
			if(depth > 1) {
				for(Object element : (Collection<?>)object)
					activate(element, depth - 1);
			}
		}
	}

	private synchronized void readFields(Persistent object, StoredObject state) {
		if(state.mActive || !state.mStored)
			return;

		final ClassMapping mapping = getMapping(object.getClass());
		final Object[] values = readRow(mapping, state.mID);

		// The row was read completely before this, because creating the objects to which it refers can use the same statement.
		// All values are converted before the first field is set, so an exception does not leave a half read object.
		for(int i = 0; i < values.length; ++i)
			values[i] = mapping.mColumns.get(i).fromSQL(this, values[i]);
		for(int i = 0; i < values.length; ++i)
			mapping.mColumns.get(i).set(object, values[i]);
		state.mActive = true;
	}

	/** @return The values of the columns, see {@link Column#fromSQL(H2Database, Object)}. */
	private Object[] readRow(ClassMapping mapping, long id) {
		try {
			final ResultSet row = executeQuery(mapping.mSelectSQL, id);
			try {
				if(!row.next())
					throw new DatabaseException("Object not found: " + mapping.mName + " " + id);
				final Object[] result = new Object[mapping.mColumns.size()];
				for(int i = 0; i < result.length; ++i)
					result[i] = Column.read(row, i + 1);
				return result;
			} finally {
				row.close();
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
	}

	@Override public synchronized boolean isStored(Object object) {
		final StoredObject state = object instanceof Persistent ? getState((Persistent)object) : null;
		return state != null && state.mStored;
	}

	@Override public synchronized long getID(Object object) {
		return isStored(object) ? getState((Persistent)object).mID : 0;
	}

	@Override public synchronized void commit() {
		for(Map.Entry<String, Long> change : mRowCountChanges.entrySet()) {
			if(change.getValue() != 0)
				executeUpdate(UPDATE_ROW_COUNT, change.getValue(), change.getKey());
		}
		if(!mStoredBeforeTransaction.isEmpty())
			executeUpdate(UPDATE_ROW_COUNT, 1L, COMMITS);
		try {
			mConnection.commit();
			if(!mStoredBeforeTransaction.isEmpty())
				forceToDisk();
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
		mStoredBeforeTransaction.clear();
		mRowCountChanges.clear();
		mDeletedObjects.clear();

		for(DatabaseListener listener : mListeners)
			listener.afterCommit();
	}

	/** The operating system may keep what H2 wrote in memory, so it would be lost if the power failed. */
	private void forceToDisk() throws SQLException {
		prepare("CHECKPOINT SYNC").execute();
	}

	/**
	 * The fields of the objects which were stored or deleted since the last commit are read again when they are activated the next time.
	 *
	 * If writing to the file failed, for example because the disk is full, H2 has closed the database. Then this opens it again, so Freetalk
	 * continues to work with what was committed before.
	 */
	@Override public synchronized void rollback() {
		if(mClosed)
			throw new IllegalStateException("The database is closed");

		boolean isOpenedAgain = false;
		try {
			try {
				mConnection.rollback();
			} catch(SQLException e) {
				Logger.error(this, "H2 closed the database because of an error, opening it again", e);
				connect();
				isOpenedAgain = true;
			}
			if(isOpenedAgain) { // The commit which failed may have been written completely
				for(Map.Entry<Long, Boolean> change : mStoredBeforeTransaction.entrySet()) {
					final StoredObject state = mObjects.get(change.getKey());
					final Persistent object = state != null ? state.get() : null;
					if(object != null)
						change.setValue(getClassName(getMapping(object.getClass()).mTable, state.mID) != null);
				}
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}

		for(Map.Entry<Long, Boolean> change : mStoredBeforeTransaction.entrySet()) {
			final StoredObject state = mObjects.get(change.getKey());
			if(state == null)
				continue;
			state.mStored = change.getValue();
			if(state.mStored)
				state.mActive = false; // The fields are not cleared because another thread may be reading them
			else
				removeFromMemory(state);
		}
		mStoredBeforeTransaction.clear();
		mRowCountChanges.clear();
		mDeletedObjects.clear();
	}

	@Override public synchronized void purge() {
		System.gc();
		forgetCollectedObjects();
	}

	@Override public synchronized void close() {
		if(mClosed)
			return;

		mClosed = true;
		try {
			if(!mConnection.isClosed()) { // H2 closes it if there was an error
				mConnection.rollback();
				mConnection.close(); // Also closes the database because there is no other connection
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		} finally {
			closeFiles(mFiles);
			mStatements.clear();
			mObjects.clear();
		}
	}

	@Override public synchronized boolean isClosed() {
		return mClosed;
	}

	/**
	 * Writes a copy of the database to another file while the database is in use, and verifies it: The copy is opened, all of it is read, and it
	 * must have as many rows as the database had. The file only gets its name after that, so a file with this name is complete.
	 *
	 * Only the first step, in which H2 writes the content to a compressed file, blocks the other threads. Do not call this in a transaction.
	 *
	 * @param copy Its name must end with {@link #FILE_EXTENSION}. It must not exist.
	 * @throws IOException If writing failed, for example because the disk is full.
	 * @throws DatabaseException If a part of the database, or of the copy, cannot be read. The file is deleted then.
	 */
	public void copyTo(File copy) throws IOException {
		if(copy.exists())
			throw new IOException("File exists already: " + copy);

		final File temporaryFile = new File(copy.getParentFile(), "incomplete-" + copy.getName());
		final File compressedFile = new File(copy.getParentFile(), "incomplete-" + copy.getName() + ".zip");
		try {
			Files.deleteIfExists(temporaryFile.toPath());
			Files.deleteIfExists(compressedFile.toPath());
			// It contains private keys. H2 overwrites the existing file.
			createPrivateFile(temporaryFile);
			createPrivateFile(compressedFile);

			final Map<String, Long> rows;
			synchronized(Persistent.transactionLock(this)) { // No other thread is in a transaction then
				rows = writeCompressedCopy(compressedFile);
			}
			extract(compressedFile, temporaryFile);
			final Map<String, Long> rowsOfCopy = check(temporaryFile);
			if(!rowsOfCopy.equals(rows))
				throw new DatabaseException("The copy has a different number of rows: " + rowsOfCopy + " instead of " + rows);
			Files.move(temporaryFile.toPath(), copy.toPath(), StandardCopyOption.ATOMIC_MOVE);
		} catch(SQLException e) {
			throw new DatabaseException(e);
		} finally {
			compressedFile.delete();
			temporaryFile.delete(); // Does not exist anymore if it was renamed
		}
	}

	/** Creates an empty file which other users of the computer cannot read, if the file system supports that. */
	public static void createPrivateFile(File file) throws IOException {
		try {
			Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		} catch(UnsupportedOperationException e) { // Windows
			Files.createFile(file.toPath());
		}
	}

	/** @return Key = name of the table. Value = number of its rows. */
	private synchronized Map<String, Long> writeCompressedCopy(File file) throws SQLException {
		if(mClosed)
			throw new DatabaseException("The database is closed");
		if(!mStoredBeforeTransaction.isEmpty()) // H2 would commit it
			throw new IllegalStateException("There are uncommitted changes");

		final Map<String, Long> result = new TreeMap<String, Long>();
		final Statement statement = mConnection.createStatement();
		try {
			for(String table : getTableNames(mConnection)) {
				if(table.equals(ROW_COUNTS))
					continue;
				final ResultSet row = statement.executeQuery("SELECT COUNT(*) FROM \"" + table + '"');
				row.next();
				result.put(table, row.getLong(1));
				row.close();
			}
			statement.execute("BACKUP TO '" + file.getAbsolutePath().replace("'", "''") + "'");
		} finally {
			statement.close();
		}
		return result;
	}

	private static void extract(File compressedFile, File target) throws IOException {
		final ZipFile zip = new ZipFile(compressedFile);
		try {
			if(zip.size() != 1)
				throw new IOException("Unexpected number of files: " + zip.size());
			final ZipEntry entry = zip.entries().nextElement();
			final InputStream input = zip.getInputStream(entry);
			final FileOutputStream output = new FileOutputStream(target);
			try {
				input.transferTo(output);
				output.getFD().sync();
			} finally {
				output.close();
				input.close();
			}
		} finally {
			zip.close();
		}
	}

	/**
	 * Reads the whole database: H2 only notices that a part of the file is damaged when it reads it.
	 *
	 * @param file A database which is not open.
	 * @return Key = name of the table. Value = number of its rows.
	 * @throws DatabaseException If a part cannot be read.
	 */
	public static Map<String, Long> check(File file) {
		final List<FileChannel> files = new ArrayList<FileChannel>();
		try {
			final Connection connection = connect(file, ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r", files);
			try {
				return readAll(connection);
			} finally {
				connection.close();
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		} finally {
			closeFiles(files);
		}
	}

	/** Like {@link #check(File)}, for a database which is open. Must not be called in a transaction. */
	public synchronized void check() {
		try {
			final Map<String, Long> rows = readAll(mConnection);
			// Freetalk 0.4 may have used the database meanwhile
			for(Map.Entry<String, Long> count : getRowCounts(mConnection).entrySet()) {
				final Long rowsOfTable = rows.get(count.getKey());
				if(rowsOfTable != null && !rowsOfTable.equals(count.getValue())) {
					Logger.warning(this, "Correcting the number of rows of " + count.getKey() + ": " + count.getValue() + " to " + rowsOfTable);
					executeUpdate(UPDATE_ROW_COUNT, rowsOfTable - count.getValue(), count.getKey());
				}
			}
			mConnection.commit();

			for(Table table : mTables) {
				final ResultSet classes = executeQuery("SELECT DISTINCT \"" + Table.CLASS_COLUMN + "\" FROM \"" + table.mName + '"');
				try {
					while(classes.next())
						table.getClassMapping(classes.getString(1)); // Throws if it is unknown
				} finally {
					classes.close();
				}
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
	}

	/**
	 * @param e Was thrown by {@link #open(File, Collection)}, {@link #check()} or {@link #check(File)}. The file must not be open.
	 * @return True if the content of the file is damaged. False if there is another reason, which may be temporary: for example the file is
	 *     locked by another process, there is not enough memory, the disk cannot be read, or a newer version of H2 wrote the file. Then the file
	 *     must not be replaced.
	 */
	public static boolean isDamaged(RuntimeException e, File file) {
		if(!isCausedByContent(e, file))
			return false;
		if(getErrorCode(e) == ErrorCode.FILE_CORRUPTED_1)
			return true;
		// H2 throws many different exceptions if the content is damaged, depending on what it expected there. A bug of Freetalk can cause the
		// same ones. So this decides whether H2 alone can read everything.
		try {
			check(file);
			return false;
		} catch(RuntimeException e2) {
			return !isOtherReason(e2, file);
		}
	}

	/**
	 * @param e See {@link #isDamaged(RuntimeException, File)}.
	 * @return True if the content of the file is the reason, or a bug of Freetalk. False if it is something which may be temporary.
	 */
	public static boolean isCausedByContent(RuntimeException e, File file) {
		return isReadable(file) && !isOtherReason(e, file);
	}

	private static boolean isOtherReason(RuntimeException e, File file) {
		final int code = getErrorCode(e);
		if(code == ErrorCode.OUT_OF_MEMORY)
			return !hasEnoughMemory(file);
		return code == ErrorCode.DATABASE_ALREADY_OPEN_1 || code == ErrorCode.FILE_VERSION_ERROR_1;
	}

	/**
	 * If a length in the file is damaged H2 may try to allocate up to 2 GB for it. So if there is not enough memory although there is much more
	 * than reading a good file needs, then the file is the reason. Memory which is not in use anymore counts as used: The answer may be false
	 * by mistake, but not true.
	 */
	private static boolean hasEnoughMemory(File file) {
		final Runtime runtime = Runtime.getRuntime();
		final long available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
		return available > MEMORY_FOR_CHECK + 2 * file.length();
	}

	/** @return The {@link ErrorCode} of H2, or 0 if there is none. */
	private static int getErrorCode(RuntimeException e) {
		for(Throwable cause = e; cause != null; cause = cause.getCause()) {
			if(cause instanceof SQLException)
				return ((SQLException)cause).getErrorCode();
			if(cause instanceof OutOfMemoryError)
				return ErrorCode.OUT_OF_MEMORY;
		}
		return 0;
	}

	/**
	 * This number grows with each commit which changes something. If a part of the file is damaged, H2 can open it without an error, with the
	 * content of some time ago. Then it is lower than it was. Freetalk 0.4 does not change it.
	 *
	 * @return 0 if the database was created by Freetalk 0.4, and not used by a newer version yet.
	 */
	public synchronized long getCommitCount() {
		try {
			return getCommitCount(mConnection);
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
	}

	/** Like {@link #getCommitCount()}, for a database which is not open. */
	public static long getCommitCount(File file) {
		final List<FileChannel> files = new ArrayList<FileChannel>();
		try {
			final Connection connection = connect(file, ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r", files);
			try {
				return getCommitCount(connection);
			} finally {
				connection.close();
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		} finally {
			closeFiles(files);
		}
	}

	private static long getCommitCount(Connection connection) throws SQLException {
		return getTableNames(connection).contains(ROW_COUNTS) ? getRowCounts(connection).getOrDefault(COMMITS, 0L) : 0;
	}

	/** @return True if the disk returns the whole file, whatever its content is. */
	private static boolean isReadable(File file) {
		try {
			final InputStream input = new FileInputStream(file);
			try {
				final byte[] buffer = new byte[64 * 1024];
				while(input.read(buffer) != -1) { }
			} finally {
				input.close();
			}
			return file.canWrite();
		} catch(IOException e) {
			return false;
		}
	}

	private static Map<String, Long> readAll(Connection connection) throws SQLException {
		final Map<String, Long> result = new TreeMap<String, Long>();
		final List<String> tables = getTableNames(connection);
		final boolean hasRowCounts = tables.remove(ROW_COUNTS);
		for(String table : tables) {
			// Not all at once, because H2 would load the whole table into the memory
			final PreparedStatement statement = connection.prepareStatement("SELECT * FROM \"" + table + "\" WHERE \"" + Table.ID_COLUMN
				+ "\" > ? ORDER BY \"" + Table.ID_COLUMN + "\" LIMIT " + ROWS_PER_READ);
			try {
				long lastID = Long.MIN_VALUE;
				long rows = 0;
				int newRows;
				do {
					newRows = 0;
					statement.setLong(1, lastID);
					final ResultSet row = statement.executeQuery();
					final ResultSetMetaData columns = row.getMetaData();
					while(row.next()) {
						for(int i = columns.getColumnCount(); i > 0; --i) {
							// If a block of the file was overwritten by zeros H2 reads them as null
							if(row.getObject(i) == null && columns.isNullable(i) == ResultSetMetaData.columnNoNulls)
								throw new DatabaseException("Damaged: A row of " + table + " has no " + columns.getColumnName(i));
						}
						lastID = row.getLong(Table.ID_COLUMN);
						++newRows;
					}
					row.close();
					rows += newRows;
				} while(newRows == ROWS_PER_READ);
				result.put(table, rows);
			} finally {
				statement.close();
			}
		}
		if(hasRowCounts)
			checkRowCounts(result, getRowCounts(connection));
		try {
			checkIndices(connection);
		} catch(AssertionError | StackOverflowError | OutOfMemoryError e) { // JDBC would do this, but the indices are used without it
			throw new DatabaseException(e);
		}
		return result;
	}

	/** See {@link #ROW_COUNTS}. Other differences are not an error, because Freetalk 0.4 does not update the numbers. */
	private static void checkRowCounts(Map<String, Long> rows, Map<String, Long> expectedRows) {
		for(Map.Entry<String, Long> table : rows.entrySet()) {
			final Long expected = expectedRows.get(table.getKey());
			if(expected == null)
				throw new DatabaseException("Damaged: The number of rows of " + table.getKey() + " is missing");
			if(table.getValue() == 0 && expected > 0)
				throw new DatabaseException("Damaged: " + table.getKey() + " is empty instead of having " + expected + " rows");
		}
		for(Map.Entry<String, Long> table : expectedRows.entrySet()) {
			if(table.getValue() > 0 && !rows.containsKey(table.getKey()) && !table.getKey().equals(COMMITS))
				throw new DatabaseException("Damaged: " + table.getKey() + " does not exist instead of having " + table.getValue() + " rows");
		}
	}

	/** An index can be lost in the same way as a table. Then queries would not find the objects. */
	private static void checkIndices(Connection connection) throws SQLException {
		final SessionLocal session = (SessionLocal)connection.unwrap(JdbcConnection.class).getSession();
		for(org.h2.table.Table table : session.getDatabase().getAllTablesAndViews()) {
			if(table.getTableType() != TableType.TABLE || table.getIndexes() == null)
				continue;
			final long rows = table.getRowCount(session);
			for(Index index : table.getIndexes()) {
				if(index.getRowCount(session) != rows)
					throw new DatabaseException("Damaged: The index " + index.getName() + " has " + index.getRowCount(session) + " rows instead of " + rows);
				if(!index.getIndexType().isScan())
					checkIndex(session, table, index);
			}
		}
	}

	/** H2 answers some queries with the values which are in the index, so they must be the ones of the table. */
	private static void checkIndex(SessionLocal session, org.h2.table.Table table, Index index) {
		final Cursor cursor = index.find(session, null, null, false);
		while(cursor.next()) {
			final SearchRow entry = cursor.getSearchRow();
			final Row row = table.getRow(session, entry.getKey());
			for(org.h2.table.Column column : index.getColumns()) {
				if(row == null || !Objects.equals(entry.getValue(column.getColumnId()), row.getValue(column.getColumnId())))
					throw new DatabaseException("Damaged: The index " + index.getName() + " is different from the table for " + entry.getKey());
			}
		}
	}

	private static List<String> getTableNames(Connection connection) throws SQLException {
		final List<String> result = new ArrayList<String>();
		final Statement statement = connection.createStatement();
		try {
			final ResultSet tables = statement.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'");
			while(tables.next())
				result.add(tables.getString(1));
		} finally {
			statement.close();
		}
		return result;
	}

	@Override public void addListener(DatabaseListener listener) {
		mListeners.add(listener);
	}


	/** @return Null if the object was neither stored in nor obtained from this database. */
	private StoredObject getState(Persistent object) {
		final StoredObject state = (StoredObject)object.getDatabaseState();
		return state != null && state.mDatabase == this ? state : null;
	}

	private ClassMapping getMapping(Class<?> clazz) {
		final ClassMapping result = mClasses.get(clazz);
		if(result == null)
			throw new IllegalArgumentException("Not a persistent class: " + clazz);
		return result;
	}

	List<Table> getTables() {
		return mTables;
	}

	/** @return The table which contains the objects to which a field of the given type can refer. */
	synchronized Table getTable(Class<?> type) {
		Table result = mTablesOfTypes.get(type);
		if(result == null) {
			for(Table table : mTables) {
				if(table.contains(type)) {
					if(result != null)
						throw new IllegalArgumentException("The database contains the class in more than one table: " + type);
					result = table;
				}
			}
			if(result == null)
				throw new IllegalArgumentException("Not a persistent class: " + type);
			mTablesOfTypes.put(type, result);
		}
		return result;
	}

	private StoredObject addToMemory(Persistent object, long id, boolean stored, boolean active) {
		forgetCollectedObjects();
		final StoredObject state = new StoredObject(this, id, object, stored, active, mCollectedObjects);
		object.setDatabaseState(state);
		mObjects.put(id, state);
		return state;
	}

	private void removeFromMemory(StoredObject state) {
		mObjects.remove(state.mID);
		final Persistent object = state.get();
		if(object != null)
			object.setDatabaseState(null);
	}

	private void forgetCollectedObjects() {
		Reference<? extends Persistent> state;
		while((state = mCollectedObjects.poll()) != null)
			mObjects.remove(((StoredObject)state).mID, state); // Not if the object was obtained again since then
	}

	/** @return The value for the column of a field which refers to the given object. Stores the object if it is not stored yet. */
	synchronized long getIDForReference(Object object) {
		final Persistent persistent = (Persistent)object;
		if(getState(persistent) == null)
			storePersistent(persistent);
		return getState(persistent).mID;
	}

	/**
	 * @param type The type of the field which refers to the object.
	 * @return The object with the given ID, which is not active if it was not in memory. Null if it was deleted, after the commit.
	 */
	synchronized Persistent getObject(Class<?> type, long id) {
		final StoredObject state = mObjects.get(id);
		final Persistent object = state != null ? state.get() : null;
		if(object != null)
			return state.mStored || mDeletedObjects.containsKey(id) ? object : null;

		final Table table = getTable(type);
		final String className;
		try {
			className = getClassName(table, id);
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
		if(className == null)
			return null;

		final Persistent result = table.getClassMapping(className).newInstance();
		addToMemory(result, id, true, false);
		return result;
	}

	/** @return See {@link ClassMapping#mName}. Null if the table does not contain the object. */
	private String getClassName(Table table, long id) throws SQLException {
		final ResultSet row = executeQuery(table.mSelectClassSQL, id);
		try {
			return row.next() ? row.getString(1) : null;
		} finally {
			row.close();
		}
	}

	/** @return The active object with the given ID, which a query returned. Null if it was deleted since then. */
	synchronized Persistent getActiveObject(ClassMapping mapping, long id) {
		final Persistent object = getObject(mapping.mClass, id);
		if(!isStored(object))
			return null;
		activate(object, 1);
		return object;
	}

	/** Executes the SQL of a {@link H2Query} and adds the objects to the result. */
	synchronized void executeQuery(Table table, String sql, List<Object> parameters, H2ObjectSet<?> result) {
		try {
			final ResultSet rows = executeQuery(sql, parameters.toArray());
			try {
				while(rows.next())
					result.add(table.getClassMapping(rows.getString(2)), rows.getLong(1));
			} finally {
				rows.close();
			}
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
	}

	private long newID() {
		if(mNextID == mEndOfIDs) {
			try {
				final ResultSet row = executeQuery("SELECT NEXT VALUE FOR \"" + ID_SEQUENCE + "\"");
				try {
					row.next();
					mNextID = row.getLong(1);
					mEndOfIDs = mNextID + IDS_PER_SEQUENCE_VALUE;
				} finally {
					row.close();
				}
			} catch(SQLException e) {
				throw new DatabaseException(e);
			}
		}
		return mNextID++;
	}

	private PreparedStatement prepare(String sql, Object... parameters) throws SQLException {
		PreparedStatement statement = mStatements.get(sql);
		if(statement == null) {
			statement = mConnection.prepareStatement(sql);
			mStatements.put(sql, statement);
		}
		for(int i = 0; i < parameters.length; ++i)
			statement.setObject(i + 1, parameters[i]);
		return statement;
	}

	/** The result must be closed before the same SQL is executed again. Must be called while synchronized on this object. */
	private ResultSet executeQuery(String sql, Object... parameters) throws SQLException {
		return prepare(sql, parameters).executeQuery();
	}

	private void executeUpdate(String sql, Object... parameters) {
		final int updatedRows;
		try {
			updatedRows = prepare(sql, parameters).executeUpdate();
		} catch(SQLException e) {
			throw new DatabaseException(e);
		}
		if(updatedRows != 1)
			throw new DatabaseException("Object not found: " + sql);
	}

}
