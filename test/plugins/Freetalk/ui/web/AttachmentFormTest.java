/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import freenet.clients.http.HTTPRequestImpl;
import freenet.clients.http.ToadletContext;
import freenet.keys.FreenetURI;
import freenet.support.HTMLNode;
import freenet.support.MultiValueTable;
import freenet.support.SimpleReadOnlyArrayBucket;
import freenet.support.io.ArrayBucketFactory;
import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import plugins.Freetalk.ui.web.MultipartReaderTest.Form;

/** Tests {@link AttachmentForm} with the class of fred for the requests. */
public final class AttachmentFormTest extends DatabaseBasedTest {

	private WoTMessageManager mMessageManager;
	private WoTOwnIdentity mAlice;
	private WoTOwnIdentity mBob;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();
		mAlice = createOwnIdentity(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT",
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT", "alice");
		mBob = createOwnIdentity(
			"SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE/WoT",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/WoT", "bob");
		mMessageManager.getOrCreateBoard("eng.test");
	}

	private WoTOwnIdentity createOwnIdentity(String requestURI, String insertURI, String nickname) throws Exception {
		final FreenetURI uri = new FreenetURI(requestURI);
		final WoTOwnIdentity identity = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(uri), uri, new FreenetURI(insertURI), nickname);
		identity.initializeTransient(mFreetalk);
		identity.storeAndCommit();
		return identity;
	}

	private AttachmentForm receive(WoTOwnIdentity author, Form form) throws Exception {
		return receive(author, form.end());
	}

	private AttachmentForm receive(WoTOwnIdentity author, byte[] form) throws Exception {
		final MultiValueTable<String, String> headers = new MultiValueTable<String, String>();
		headers.put("content-type", Form.getContentType());
		final ToadletContext context = (ToadletContext)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ToadletContext.class },
			(proxy, method, arguments) -> method.getName().equals("getHeaders") ? headers : new ArrayBucketFactory());
		return new AttachmentForm(mFreetalk, author,
			new HTTPRequestImpl(new URI("/NewThread"), new SimpleReadOnlyArrayBucket(form), context, "POST"), NewReplyPageTest.english());
	}

	private static Form newFiles(Form form, String... names) {
		for(String name : names)
			form.file(AttachmentForm.NEW_FILES, name, new byte[] { 1, 2, 3 });
		return form;
	}

	private static String getHTML(AttachmentForm form) {
		final HTMLNode box = new HTMLNode("div");
		form.addTo(box, "/NewThread", true);
		return box.generate();
	}

	/** Closed as long as there is nothing to see in it. The part for keys also is. */
	public void testBlockIsOpenIfThereAreFilesOrErrors() throws Exception {
		final Pattern block = Pattern.compile("<details [^>]*id=\"Attachments\"[^>]*>"), open = Pattern.compile("open=\"open\"");
		final String[] html = { getHTML(receive(mAlice, new Form())), getHTML(receive(mAlice, newFiles(new Form(), "1.txt"))),
			getHTML(receive(mAlice, new Form().file(AttachmentForm.NEW_FILES, "empty", new byte[0]))),
			getHTML(receive(mAlice, new Form().field(AttachmentForm.NEW_KEYS, "KSK@a"))) };
		final int[] openBlocks = { 0, 1, 1, 2 };
		for(int i = 0; i < html.length; ++i) {
			final Matcher matcher = block.matcher(html[i]);
			assertTrue(html[i], matcher.find());
			assertEquals(html[i], i > 0, open.matcher(matcher.group()).find());
			assertEquals(html[i], openBlocks[i], open.split(html[i], -1).length - 1);
		}
		assertTrue(html[0], html[0].contains("Attachments</h3>"));
		assertTrue(html[1], html[1].contains("Attachments (1)</h3>"));
	}

	/** It is easier to find directly below the text and the rating. */
	public void testBlockIsAboveTheHelp() throws Exception {
		final HTMLNode page = new HTMLNode("form");
		final MessageForm form = new MessageForm(page, NewReplyPageTest.english(), mAlice.getID(), "alice", "ReplySubject", "", "ReplyText", "");
		form.addAttachments(receive(mAlice, new Form()), "/NewReply", true);
		form.addButtons("CreateReply", "Submit");
		final String html = page.generate();
		final int attachments = html.indexOf("id=\"Attachments\"");
		assertTrue(html, attachments > html.indexOf("</textarea>") && attachments < html.indexOf("markdown-help"));
	}

	/** @return The next form which the browser sends if the user changes nothing. */
	private static Form getNextForm(AttachmentForm form) {
		final Form result = new Form();
		final Matcher fields = Pattern.compile("name=\"AttachedFile\" value=\"([^\"]+)\"").matcher(getHTML(form).replace("type=\"hidden\" ", ""));
		while(fields.find())
			result.field(AttachmentForm.ATTACHED_FILE, fields.group(1));
		return result;
	}

	private static List<String> getNames(AttachmentForm form) {
		final List<String> result = new ArrayList<String>();
		for(OutgoingAttachment attachment : form.getAttachments())
			result.add(attachment.getFilename());
		return result;
	}

	private static void assertError(String expected, AttachmentForm form) {
		assertTrue(form.hasErrors());
		final String html = getHTML(form);
		assertTrue(html, html.contains(expected));
	}

	private void send(WoTOwnIdentity author, AttachmentForm form) throws Exception {
		form.send(files -> mMessageManager.postMessageWithFiles(null, null, new HashSet<Board>(Collections.singleton(
			mMessageManager.getBoardByName("eng.test"))), null, author, "title", null, "text", files));
	}

	private int getStoredFileCount() {
		final String[] files = getAttachmentsDirectory().list();
		return files != null ? files.length : 0;
	}

	public void testChooseRemoveAndSend() throws Exception {
		AttachmentForm form = receive(mAlice, newFiles(new Form(), "C:\\alice\\1.txt", "2.txt").field(AttachmentForm.ATTACH_BUTTON, ""));
		assertFalse(form.hasErrors());
		assertTrue(form.isSet(AttachmentForm.ATTACH_BUTTON));
		assertEquals(Arrays.asList("1.txt", "2.txt"), getNames(form));

		form = receive(mAlice, newFiles(getNextForm(form), "3 <b>.unknown").field("CreatePreview", ""));
		assertEquals("Also without the button Attach", Arrays.asList("1.txt", "2.txt", "3 <b>.unknown"), getNames(form));
		assertTrue(getHTML(form), getHTML(form).contains("3 &lt;b&gt;.unknown"));

		final List<OutgoingAttachment> files = new ArrayList<OutgoingAttachment>(form.getAttachments());
		assertEquals("text/plain", files.get(0).getMIMEType().toString());
		assertEquals("text/plain", files.get(1).getMIMEType().toString());
		assertEquals("application/octet-stream", files.get(2).getMIMEType().toString());

		form = receive(mAlice, newFiles(getNextForm(form), "4.txt").field(AttachmentForm.REMOVE_BUTTON, files.get(1).getStoredFile()));
		assertFalse(form.hasErrors());
		assertEquals("New files are not lost if another button is pressed", Arrays.asList("1.txt", "3 <b>.unknown", "4.txt"), getNames(form));
		assertEquals(3, getStoredFileCount());

		form = receive(mAlice, getNextForm(form).field("CreateThread", ""));
		send(mAlice, form);
		final WoTOwnMessage message = mMessageManager.getNotInsertedOwnMessages(mAlice).next();
		assertEquals(3, message.getOutgoingAttachments().size());
		assertEquals("4.txt", message.getOutgoingAttachments().get(2).getFilename());
	}

	/** fred does not find the fields after a long name, and only the last one of several files. */
	public void testLongName() throws Exception {
		final StringBuilder name = new StringBuilder();
		for(int i = 0; i < 80; ++i)
			name.append('\u5199');
		final AttachmentForm form = receive(mAlice, newFiles(new Form(), name + ".pdf", "2.png.gz").field("CreateThread", ""));
		assertTrue(form.isSet("CreateThread"));
		assertEquals(2, form.getAttachments().size());
		assertTrue(getNames(form).get(0).endsWith("\u5199.pdf"));
	}

	public void testNoFileChosen() throws Exception {
		final AttachmentForm form = receive(mAlice, new Form().file(AttachmentForm.NEW_FILES, "", new byte[0]).field("CreateThread", ""));
		assertFalse(form.hasErrors());
		assertEquals(0, form.getAttachments().size());
		send(mAlice, form);
		assertEquals(1, mMessageManager.countOwnMessages());
		assertFalse(getAttachmentsDirectory().exists());
	}

	/** The files which are accepted are kept. */
	public void testErrors() throws Exception {
		AttachmentForm form = receive(mAlice, newFiles(new Form(), "1").file(AttachmentForm.NEW_FILES, "empty", new byte[0])
			.file(AttachmentForm.NEW_FILES, "large", new byte[(int)OutgoingAttachment.MAX_FILE_SIZE + 1]).field("CreateThread", ""));
		assertError("The file &ldquo;empty&rdquo; is empty.", form);
		assertError("The file &ldquo;large&rdquo; is too large. The limit is 32 MiB.", form);
		assertEquals(Arrays.asList("1"), getNames(form));
		assertEquals(1, getStoredFileCount());

		form = receive(mAlice, newFiles(getNextForm(form), "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"));
		assertError("The file &ldquo;11&rdquo; was not attached: A message can have 10 files.", form);
		assertEquals(10, form.getAttachments().size());
		assertEquals(10, getStoredFileCount());
		assertFalse("No more can be chosen", getHTML(form).contains("type=\"file\""));
		assertFalse(receive(mAlice, getNextForm(form)).hasErrors());
	}

	public void testTooLargeTogether() throws Exception {
		final byte[] content = new byte[(int)OutgoingAttachment.MAX_FILE_SIZE];
		AttachmentForm form = receive(mAlice, new Form().file(AttachmentForm.NEW_FILES, "1", content));
		form = receive(mAlice, getNextForm(form).file(AttachmentForm.NEW_FILES, "2", new byte[content.length - 2]));
		assertFalse(form.hasErrors());
		form = receive(mAlice, newFiles(getNextForm(form), "3"));
		assertError("The file &ldquo;3&rdquo; was not attached: All files of a message together would be larger than 64 MiB.", form);
		assertEquals(2, getStoredFileCount());
	}

	public void testFileCannotBeStored() throws Exception {
		assertTrue(getAttachmentsDirectory().getParentFile().createNewFile()); // Not a directory
		final AttachmentForm form = receive(mAlice, newFiles(new Form(), "1").field("CreateThread", ""));
		assertError("The file &ldquo;1&rdquo; could not be stored on the disk of the node", form);
		assertTrue("The rest of the form is read", form.isSet("CreateThread"));
	}

	public void testIncompleteForm() throws Exception {
		final byte[] form = newFiles(new Form(), "1", "2").field("CreateThread", "").end();
		assertError("The browser did not send the form completely.", receive(mAlice, Arrays.copyOf(form, form.length / 2)));
	}

	public void testSentTwice() throws Exception {
		final Form form = getNextForm(receive(mAlice, newFiles(new Form(), "1")));
		final byte[] request = form.field("CreateThread", "").end();
		final AttachmentForm first = receive(mAlice, request), second = receive(mAlice, request);
		send(mAlice, first);
		try {
			send(mAlice, second); // At the same time
			fail();
		} catch(Exception e) {
			assertTrue(e.getMessage(), e.getMessage().startsWith("A message with this file was already sent"));
		}
		assertError("A message with this file was already sent", receive(mAlice, request)); // Later
		assertEquals(1, mMessageManager.countOwnMessages());
	}

	/** A double click on the button, or the next page is loaded again: Each time the browser sends the chosen files. */
	public void testSentTwiceWithNewFiles() throws Exception {
		final byte[] request = newFiles(new Form().field(AttachmentForm.FORM_ID, "1"), "1").field("CreateThread", "").end();
		send(mAlice, receive(mAlice, request));
		final AttachmentForm second = receive(mAlice, request);
		try {
			send(mAlice, second);
			fail();
		} catch(Exception e) {
			assertTrue(e.getMessage(), e.getMessage().startsWith("This form was already sent"));
		}
		assertEquals(1, mMessageManager.countOwnMessages());

		// The page which tells it is another form: The user can decide to send it nevertheless
		assertTrue(getHTML(second), getHTML(second).contains("name=\"FormID\"") && !getHTML(second).contains("value=\"1\""));
		send(mAlice, receive(mAlice, getNextForm(second).field(AttachmentForm.FORM_ID, "2")));
		assertEquals(2, mMessageManager.countOwnMessages());
	}

	/** For example if the title is not valid. */
	public void testMessageIsNotPosted() throws Exception {
		final AttachmentForm form = receive(mAlice, newFiles(new Form().field(AttachmentForm.FORM_ID, "1"), "1"));
		try {
			form.send(files -> {
				throw new Exception("Test");
			});
			fail();
		} catch(Exception e) {
			assertEquals("Test", e.getMessage());
		}
		final AttachmentForm next = receive(mAlice, getNextForm(form).field(AttachmentForm.FORM_ID, "1"));
		assertFalse(next.hasErrors());
		send(mAlice, next);
	}

	/** Then the files must not be deleted later, as those of a form which was closed. */
	public void testFailureAfterMessageWasPosted() throws Exception {
		final AttachmentForm form = receive(mAlice, newFiles(new Form(), "1"));
		try {
			form.send(files -> {
				mMessageManager.postMessageWithFiles(null, null, new HashSet<Board>(Collections.singleton(
					mMessageManager.getBoardByName("eng.test"))), null, mAlice, "title", null, "text", files);
				throw new Exception("Test");
			});
			fail();
		} catch(Exception e) { }
		assertError("A message with this file was already sent", receive(mAlice, getNextForm(form)));
	}

	/** Another own identity, for example in another tab, or a changed form. */
	public void testFilesOfAnotherIdentity() throws Exception {
		final AttachmentForm form = receive(mAlice, newFiles(new Form(), "1"));
		final String file = form.getAttachments().iterator().next().getStoredFile();
		final AttachmentForm other = receive(mBob, getNextForm(form).field(AttachmentForm.REMOVE_BUTTON, file));
		assertError("A file is not available anymore", other);
		assertFalse(getHTML(other), getHTML(other).contains(file));
		assertEquals(0, other.getAttachments().size());
		assertEquals(1, receive(mAlice, getNextForm(form)).getAttachments().size());

		assertError("A file is not available anymore", receive(mAlice, new Form().field(AttachmentForm.ATTACHED_FILE, "../../" + getDatabaseFilename())));
	}

	/** A minimal PNG with a comment */
	private static final byte[] PICTURE = ("\u0089PNG\r\n\u001a\n\0\0\0\u0007tEXtA\0Paris1234\0\0\0\0IEND\u00ae\u0042\u0060\u0082")
		.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

	public void testMetadataOfPictures() throws Exception {
		AttachmentForm form = receive(mAlice, new Form().file(AttachmentForm.NEW_FILES, "1.png", PICTURE));
		assertFalse(form.hasErrors());
		assertEquals(20, form.getAttachments().iterator().next().getSize());
		assertTrue(getHTML(form), getHTML(form).contains("type=\"checkbox\""));
		assertFalse(getHTML(form), getHTML(form).contains("checked"));

		form = receive(mAlice, new Form().field(AttachmentForm.KEEP_METADATA, "on").file(AttachmentForm.NEW_FILES, "1.png", PICTURE));
		assertEquals(PICTURE.length, form.getAttachments().iterator().next().getSize());
		assertFalse("Must be decided for each file", getHTML(form).contains("checked"));
		// The files are stored while the form is read
		assertTrue(getHTML(form).indexOf("name=\"KeepMetadata\"") < getHTML(form).indexOf("type=\"file\""));
	}

	/** The user must decide whether it is published with them. */
	public void testMetadataCannotBeRemoved() throws Exception {
		final byte[] damaged = Arrays.copyOf(PICTURE, 30);
		AttachmentForm form = receive(mAlice, newFiles(new Form().file(AttachmentForm.NEW_FILES, "1.png", damaged), "2.txt"));
		assertError("The file &ldquo;1.png&rdquo; was not attached: Freetalk could not remove metadata", form);
		assertEquals(Arrays.asList("2.txt"), getNames(form));
		assertEquals(1, getStoredFileCount());

		form = receive(mAlice, new Form().field(AttachmentForm.KEEP_METADATA, "on").file(AttachmentForm.NEW_FILES, "1.png", damaged));
		assertFalse(form.hasErrors());
		assertEquals(damaged.length, form.getAttachments().iterator().next().getSize());
	}

	private static final String CHK = "CHK@DTCDUmnkKFlrJi9UlDDVqXlktsIXvAJ~ZTseyx5cAZs,PmA2rLgWZKVyMXxSn-ZihSskPYDTY19uhrMwqDV-~Sk,AAICAAI";
	private static final String SSK = "SSK@WcOyByjhHpYE-GeA4f0QTm8WxIMLeuTeHH0OvoIySLI,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQACAAE";

	/** Files which are in Freenet already */
	public void testKeys() throws Exception {
		AttachmentForm form = receive(mAlice, newFiles(new Form(), "1.txt").field(AttachmentForm.NEW_KEYS,
			"\r\n" + CHK + "/photo%20%c3%a9.jpg\r\n\r\n  http://127.0.0.1:8888/" + SSK + "/song/a.ogg?type=text/html\r\n" + CHK + "\r\n" + CHK));
		assertFalse(form.hasErrors());
		String html = getHTML(form);
		assertTrue(html, html.contains("<bdi>photo \u00e9.jpg</bdi>") || html.contains("<bdi>photo &eacute;.jpg</bdi>"));
		assertTrue(html, html.contains("unknown size"));

		form = receive(mAlice, getNextForm(form));
		assertFalse(form.hasErrors());
		final List<OutgoingAttachment> files = new ArrayList<OutgoingAttachment>(form.getAttachments());
		assertEquals(4, files.size());
		assertEquals("image/jpeg", files.get(1).getMIMEType().toString());
		assertEquals(CHK + "/photo%20\u00e9.jpg", files.get(1).getURI().toString());
		assertEquals(-1, files.get(1).getSize());
		assertEquals(SSK + "/song/a.ogg", files.get(2).getURI().toString());
		assertEquals("application/octet-stream", files.get(3).getMIMEType().toString());
		assertEquals("/" + CHK, "/" + form.getPreview().get(3).mURI);

		form = receive(mAlice, getNextForm(form).field(AttachmentForm.REMOVE_BUTTON, files.get(1).getURI().toString()));
		assertEquals(3, form.getAttachments().size());
		send(mAlice, form);
		assertEquals(3, mMessageManager.getNotInsertedOwnMessages(mAlice).next().getOutgoingAttachments().size());
	}

	/** Then nothing has to be inserted before the message. */
	public void testOnlyKeys() throws Exception {
		final AttachmentForm form = receive(mAlice, new Form().field(AttachmentForm.NEW_KEYS, CHK + "/1.txt"));
		send(mAlice, form);
		final WoTOwnMessage message = mMessageManager.getNotInsertedOwnMessages(mAlice).next();
		assertEquals(0, message.getOutgoingAttachments().size());
		assertEquals(CHK + "/1.txt", message.getAttachments()[0].getURI().toString());
		final HTMLNode box = new HTMLNode("div");
		form.addWaitingNote(box);
		assertEquals("", box.generateChildren());
	}

	/** The user can correct them. */
	public void testWrongKeys() throws Exception {
		final String[] wrong = { "abc <b>", CHK.substring(0, 80), "CHK@", "KSK@file.txt", "USK" + SSK.substring(3) + "/site/1/", SSK, "https://example.org/",
			"SSK@Ze0-i5NRq60j549pck~Sb2zsyf98KNKczPsAGgT1lUE,m2xhPKGLhq1yqpqdYp0Yvbs~qdnJU4PD0NmWga1cwRE,AQECAAE/insert.txt",
			CHK + "/../../config/" };
		for(String key : wrong) {
			final AttachmentForm form = receive(mAlice, new Form().field(AttachmentForm.NEW_KEYS, CHK + "/1.txt\n" + key));
			assertEquals(key, 1, form.getAttachments().size());
			assertError("It is not the complete CHK or SSK key of a file.", form);
			final String html = getHTML(form);
			assertTrue(html, html.contains(">" + key.replace("<", "&lt;").replace(">", "&gt;") + "</textarea>"));
		}
	}

	public void testTooManyKeys() throws Exception {
		final StringBuilder keys = new StringBuilder();
		for(int i = 1; i <= 11; ++i)
			keys.append(CHK + "/" + i + ".txt\n");
		final AttachmentForm form = receive(mAlice, new Form().field(AttachmentForm.NEW_KEYS, keys.toString()));
		assertEquals(10, form.getAttachments().size());
		assertError("The file &ldquo;11.txt&rdquo; was not attached: A message can have 10 files.", form);
	}

	/** The enter key in a text field presses the first button. */
	public void testDefaultButton() {
		final HTMLNode form = new HTMLNode("form");
		AttachmentForm.addDefaultButton(form, "CreateThread");
		assertTrue(form.generate(), form.generate().contains("hidden=\"hidden\""));
	}

	public void testAccessibility() throws Exception {
		final String html = getHTML(receive(mAlice, newFiles(new Form(), "1.txt")));
		assertTrue(html, html.contains("<label for=\"NewFiles\">Choose files:</label>"));
		assertTrue(html, html.contains("id=\"NewFiles\""));
		assertTrue(html, html.contains("aria-label=\"Remove 1.txt\""));
		assertTrue(html, html.contains("multiple"));
		assertFalse(html, html.contains("AttachmentForm."));
	}
}
