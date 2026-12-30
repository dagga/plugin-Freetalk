/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Collections;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import plugins.Freetalk.util.MimeType;

public final class AttachmentDraftsTest {

	private static final String ALICE = "alice", BOB = "bob";

	@Rule public final TemporaryFolder mFolder = new TemporaryFolder();

	private AttachmentFiles mFiles;

	private AttachmentDrafts mDrafts;

	/** {@link System#nanoTime()} can overflow */
	private long mNow = Long.MAX_VALUE - 5;

	@Before public void setUp() {
		mFiles = new AttachmentFiles(mFolder.getRoot());
		mDrafts = new AttachmentDrafts(mFiles, () -> mNow);
	}

	private String add(String owner) throws Exception {
		final String file = mFiles.store(new ByteArrayInputStream(new byte[3]), 3);
		mDrafts.add(owner, file, "file.txt", new MimeType("text/plain"), 3);
		return file;
	}

	@Test public void testGet() throws Exception {
		final OutgoingAttachment attachment = mDrafts.get(ALICE, add(ALICE));
		assertEquals("file.txt", attachment.getFilename());
		assertEquals("text/plain", attachment.getMIMEType().toString());
		assertEquals(3, attachment.getSize());
	}

	/** The names come from a hidden field of the form, which the user can change. */
	@Test public void testOtherFiles() throws Exception {
		final String file = add(ALICE);
		final String ofMessage = mFiles.store(new ByteArrayInputStream(new byte[3]), 3);
		for(String name : new String[] { file, ofMessage, "../../database", "", "00000000-0000-0000-0000-000000000000" }) {
			assertNull(mDrafts.get(BOB, name));
			assertFalse(mDrafts.wasSent(BOB, name));
			assertFalse(mDrafts.take(BOB, Collections.singleton(name)));
			mDrafts.remove(BOB, name);
		}
		assertNotNull(mDrafts.get(ALICE, file));
		assertEquals(3, mFiles.getSize(ofMessage));
	}

	@Test public void testRemove() throws Exception {
		final String file = add(ALICE);
		mDrafts.remove(ALICE, file);
		assertNull(mDrafts.get(ALICE, file));
		assertEquals(-1, mFiles.getSize(file));
	}

	@Test public void testSentOnlyOnce() throws Exception {
		final String first = add(ALICE), second = add(ALICE);
		assertTrue(mDrafts.take(ALICE, Arrays.asList(first)));
		assertFalse("All or none", mDrafts.take(ALICE, Arrays.asList(second, first)));
		assertNotNull(mDrafts.get(ALICE, second));

		assertNull(mDrafts.get(ALICE, first));
		assertTrue(mDrafts.wasSent(ALICE, first));
		assertFalse("Nobody else learns that it exists", mDrafts.wasSent(BOB, first));
		mDrafts.remove(ALICE, first);
		assertEquals("It belongs to the message", 3, mFiles.getSize(first));

		mDrafts.giveBack(Arrays.asList(first));
		assertTrue(mDrafts.take(ALICE, Arrays.asList(second, first)));
	}

	@Test public void testExpiration() throws Exception {
		final String old = add(ALICE), sent = add(ALICE), used = add(ALICE);
		mDrafts.take(ALICE, Arrays.asList(sent));
		mNow += AttachmentDrafts.TIMEOUT - 1;
		mDrafts.deleteExpired();
		assertNotNull(mDrafts.get(ALICE, used));
		assertEquals(3, mFiles.getSize(old));

		mNow += 1;
		mDrafts.deleteExpired();
		assertNull(mDrafts.get(ALICE, old));
		assertEquals(-1, mFiles.getSize(old));
		assertNotNull(mDrafts.get(ALICE, used));
		assertFalse(mDrafts.wasSent(ALICE, sent));
		assertEquals("It belongs to the message", 3, mFiles.getSize(sent));
	}

	@Test public void testFormSentTwice() {
		assertTrue(mDrafts.addSentForm("1"));
		assertFalse(mDrafts.addSentForm("1"));
		assertTrue(mDrafts.addSentForm("2"));
		mDrafts.removeSentForm("1");
		assertTrue(mDrafts.addSentForm("1"));
		mNow += AttachmentDrafts.TIMEOUT;
		mDrafts.deleteExpired();
		assertTrue(mDrafts.addSentForm("1"));
	}

	/** Something else deleted it. */
	@Test public void testMissingFile() throws Exception {
		final String file = add(ALICE);
		mFiles.delete(file);
		assertNull(mDrafts.get(ALICE, file));
	}
}
