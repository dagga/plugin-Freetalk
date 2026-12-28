/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import plugins.Freetalk.ui.FCP.FCPInterface;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.support.SimpleFieldSet;

/** Tests what Freetalk does if it finds the database of version 0.3 or older. The page which it shows is tested by OldDatabaseNoticeTest. */
public final class OldDatabaseTest {

	private static final byte[] CONTENT = "Not read by Freetalk".getBytes(StandardCharsets.UTF_8);

	@Rule public final TemporaryFolder mFolder = new TemporaryFolder();

	private File mDirectory;
	private File mOldFile;
	private File mFile;

	@Before public void setUp() {
		mDirectory = mFolder.getRoot();
		mOldFile = new File(mDirectory, "Freetalk.db4o");
		mFile = new File(mDirectory, "Freetalk.mv.db");
	}

	private static void write(File file) throws IOException {
		Files.write(file.toPath(), CONTENT);
	}

	@Test public void testNewInstallation() {
		assertFalse(Freetalk.hasOnlyOldDatabase(mDirectory));
		assertEquals(0, mDirectory.list().length);
	}

	/** Version 0.4 did not run, or could not copy the database. */
	@Test public void testOnlyOldDatabase() throws IOException {
		write(mOldFile);
		assertTrue(Freetalk.hasOnlyOldDatabase(mDirectory));
		assertArrayEquals(new String[] { mOldFile.getName() }, mDirectory.list());
		assertArrayEquals(CONTENT, Files.readAllBytes(mOldFile.toPath()));
	}

	/** Version 0.4 keeps the old file when it copied it. */
	@Test public void testBothDatabases() throws IOException {
		write(mOldFile);
		write(mFile);
		assertFalse(Freetalk.hasOnlyOldDatabase(mDirectory));
	}

	/** New installation of version 0.4, or the user deleted the old file. */
	@Test public void testOnlyNewDatabase() throws IOException {
		write(mFile);
		assertFalse(Freetalk.hasOnlyOldDatabase(mDirectory));
	}

	/** The new database was lost: It is replaced by the copy, which is newer than the old database. */
	@Test public void testOldDatabaseAndCopy() throws IOException {
		write(mOldFile);
		final File copies = mFolder.newFolder("copies");
		write(new File(copies, "Freetalk-20261228-100000.mv.db"));
		assertFalse(Freetalk.hasOnlyOldDatabase(mDirectory));
	}

	/** The user unloads Freetalk before the thread runs which starts it without the old data. */
	@Test public void testNoStartAfterTerminate() throws IOException {
		write(mOldFile);
		final Freetalk freetalk = new Freetalk();
		freetalk.terminate();
		freetalk.startWithoutOldData(mDirectory);
		assertFalse(mFile.exists());
		assertTrue(freetalk.getDatabase() == null);
	}

	/** Without a database: Each request gets an error which tells the reason, and none is handled. */
	@Test public void testFCPInterfaceWhichRefuses() {
		final SimpleFieldSet params = new SimpleFieldSet(true);
		params.putOverwrite("Message", "ListBoards");
		final FCPPluginMessage request = FCPPluginMessage.construct(params, null);
		final FCPInterface fcp = FCPInterface.refusing("The reason");

		final FCPPluginMessage reply = fcp.handlePluginFCPMessage(null, request);
		assertEquals(request.identifier, reply.identifier);
		assertFalse(reply.success);
		assertEquals("Error", reply.params.get("Message"));
		assertEquals("ListBoards", reply.params.get("OriginalMessage"));
		assertEquals("The reason", reply.params.get("Description"));

		fcp.terminate();
		assertEquals("Plugin is terminated", fcp.handlePluginFCPMessage(null, request).params.get("Description"));
	}
}
