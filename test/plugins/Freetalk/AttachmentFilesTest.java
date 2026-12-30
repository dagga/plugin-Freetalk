/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import plugins.Freetalk.exceptions.InvalidParameterException;

public final class AttachmentFilesTest {

	@Rule public final TemporaryFolder mFolder = new TemporaryFolder();

	private File mDirectory;

	private AttachmentFiles mFiles;

	@Before public void setUp() {
		mFiles = new AttachmentFiles(mFolder.getRoot());
		mDirectory = new File(mFolder.getRoot(), "attachments");
	}

	private String store(int size, long maximalSize) throws Exception {
		return mFiles.store(new ByteArrayInputStream(new byte[size]), maximalSize);
	}

	@Test public void testNothingIsCreatedIfItIsNotUsed() {
		mFiles.deleteAllExcept(Collections.<String>emptySet());
		assertFalse(mDirectory.exists());
	}

	@Test public void testContentAndSize() throws Exception {
		final byte[] content = new byte[200 * 1024 + 1];
		for(int i = 0; i < content.length; ++i)
			content[i] = (byte)(i * 31);
		final String name = mFiles.store(new ByteArrayInputStream(content), content.length);
		assertEquals(content.length, mFiles.getSize(name));
		assertArrayEquals(content, Files.readAllBytes(mFiles.getFile(name).toPath()));

		mFiles.delete(name);
		assertEquals(-1, mFiles.getSize(name));
		mFiles.delete(name); // Does nothing
	}

	@Test public void testTooLargeFileIsNotKept() throws Exception {
		try {
			store(100001, 100000);
			fail();
		} catch(InvalidParameterException e) { }
		assertEquals(0, mDirectory.list().length);
	}

	@Test public void testIncompleteFileIsNotKept() throws Exception {
		try {
			mFiles.store(new InputStream() {
				private int mLength = 0;

				@Override public int read() throws IOException {
					if(++mLength > 100000)
						throw new IOException("For example the disk is full");
					return 1;
				}
			}, 1000000);
			fail();
		} catch(IOException e) { }
		assertEquals(0, mDirectory.list().length);
	}

	/** Other users of the computer must not read what will be sent, and also not that something will be sent. */
	@Test public void testPermissions() throws Exception {
		final File file = mFiles.getFile(store(1, 1));
		if(file.toPath().getFileSystem().supportedFileAttributeViews().contains("posix")) {
			assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())));
			assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(mDirectory.toPath())));
		}
	}

	@Test public void testNamesCannotReferToOtherFiles() throws Exception {
		final File other = mFolder.newFile("other");
		for(String name : new String[] { "../other", "other", "", ".", other.getAbsolutePath(),
				"00000000-0000-0000-0000-000000000000/../../other", "00000000-0000-0000-0000-000000000000\n" }) {
			try {
				mFiles.delete(name);
				fail(name);
			} catch(IllegalArgumentException e) { }
		}
		assertTrue(other.exists());
	}

	@Test public void testDeleteAllExcept() throws Exception {
		final String needed = store(1, 1);
		final String notNeeded = store(1, 1);
		final File ofTheUser = new File(mDirectory, "notes.txt");
		assertTrue(ofTheUser.createNewFile());
		mFiles.deleteAllExcept(Collections.singleton(needed));
		assertEquals(1, mFiles.getSize(needed));
		assertEquals(-1, mFiles.getSize(notNeeded));
		assertTrue("Was not created by Freetalk", ofTheUser.exists());
	}
}
