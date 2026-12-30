/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

import freenet.client.InsertException;
import freenet.client.InsertException.InsertExceptionMode;
import freenet.keys.FreenetURI;
import freenet.l10n.NodeL10n;
import freenet.support.HTMLNode;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.util.MimeType;

public final class OutboxPageTest {

	@Test public void testState() {
		assertEquals("Being sent", OutboxPage.getState(NewReplyPageTest.english(), true, 5));
		assertEquals("Starts in 5 min at most", OutboxPage.getState(NewReplyPageTest.english(), false, 5));
	}

	/** The text can be read, but does not make the table long. */
	@Test public void testText() {
		final HTMLNode parent = new HTMLNode("td");
		OutboxPage.addText(parent, NewReplyPageTest.english(), "**bold** <script>\n  second line", null, null, "text0");
		final String html = parent.generate();
		assertTrue(html, html.contains("<summary>Show the text</summary>"));
		assertTrue(html, html.contains("bold") && html.contains("&lt;script&gt;") && html.contains("<br />  second line"));
		assertFalse(html, html.contains("<script") || html.contains("**") || html.contains("open="));
	}

	private static final String STORED_FILE = "00000000-0000-0000-0000-000000000000";

	private static final String CHK = "CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8/";

	private static OutgoingAttachment newFile(String name) throws Exception {
		return new OutgoingAttachment(STORED_FILE, name, new MimeType("text/plain"), 5);
	}

	private static String getErrors(OutgoingAttachment... attachments) {
		final HTMLNode parent = new HTMLNode("td");
		OutboxPage.addFileErrors(parent, NewReplyPageTest.english(), Arrays.asList(attachments));
		return parent.generate();
	}

	@Test public void testFiles() throws Exception {
		final OutgoingAttachment first = newFile("1"), second = newFile("2");
		final OutgoingAttachment inFreenet = new OutgoingAttachment(new FreenetURI(CHK + "3"), new MimeType("text/plain"), 5);
		assertEquals("Files inserted: 0 of 2", OutboxPage.getFilesState(NewReplyPageTest.english(), Arrays.asList(first, inFreenet, second)));
		first.markAsInserted(new FreenetURI(CHK + "1"));
		assertEquals("Files inserted: 1 of 2", OutboxPage.getFilesState(NewReplyPageTest.english(), Arrays.asList(first, inFreenet, second)));
		assertEquals(getErrors(), getErrors(first, inFreenet, second));
	}

	@Test public void testErrors() throws Exception {
		new NodeL10n(); // For the text of the error, which is from the node
		final OutgoingAttachment first = newFile("<b>1"), second = newFile("2"), third = newFile("3");
		first.setInsertError(InsertExceptionMode.ROUTE_NOT_FOUND);
		second.setInsertError(InsertExceptionMode.BUCKET_ERROR);
		final String errors = getErrors(first, second, third);
		assertTrue(errors, errors.contains("The file &ldquo;&lt;b&gt;1&rdquo; could not be inserted ("
			+ InsertException.getShortMessage(InsertExceptionMode.ROUTE_NOT_FOUND) + "). Freetalk will try again."));
		assertTrue(errors, errors.contains("The file &ldquo;2&rdquo; could not be inserted ("));
		assertTrue(errors, errors.contains("Freetalk will only try again after it is started the next time."));
		assertFalse(errors, errors.contains("&ldquo;3&rdquo;"));
		assertFalse(errors, errors.contains("OutboxPage."));

		third.setFileMissing(true);
		assertTrue(getErrors(third).contains("The file &ldquo;3&rdquo; was deleted or changed on the disk"));
		assertEquals("Cannot be sent", OutboxPage.getFilesState(NewReplyPageTest.english(), Arrays.asList(first, second, third)));
	}
}
