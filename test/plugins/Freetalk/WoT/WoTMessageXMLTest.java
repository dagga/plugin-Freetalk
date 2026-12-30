/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Matcher;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MarkdownParser;
import plugins.Freetalk.Message;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.Quoting;
import plugins.Freetalk.Version;
import plugins.Freetalk.util.MimeType;
import freenet.keys.FreenetURI;
import plugins.Freetalk.util.CurrentTimeUTC;


public class WoTMessageXMLTest extends DatabaseBasedTest {

	private MessageManager mMessageManager;
	/** For the versions which do not show attachments. */
	private static final String ATTACHMENT_LINES = "\n\nAttachments:\n- KSK@attachment1 (10001 bytes)\n- KSK@attachment2 (10002 bytes)\n";

	private WoTMessageXML mXML;
	
	private FreenetURI mMessageFreenetURI;
	
	private String mMessageListID;
	private String mMessageID;
	
	private String mHardcodedEncodedMessage;
		
	@Override public void setUp() throws Exception {
		super.setUp();

		mMessageManager = mFreetalk.getMessageManager();
		mXML = new WoTMessageXML();
		
		Board myBoard = mMessageManager.getOrCreateBoard("eng.board1");
		HashSet<Board> myBoards = new HashSet<Board>();
		myBoards.add(myBoard);
		myBoards.add(mMessageManager.getOrCreateBoard("eng.board2"));
		
		FreenetURI authorRequestSSK = new FreenetURI("SSK@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk,FjCiOUGSl6ipOE9glNai9WCp1vPM8k181Gjw62HhYSo,AQACAAE/");
		FreenetURI authorInsertSSK = new FreenetURI("SSK@Ykhv0x0K8jtrgOlqWVS4S2Jvmnm64zv5voNjMfz1nYI,FjCiOUGSl6ipOE9glNai9WCp1vPM8k181Gjw62HhYSo,AQECAAE/");
		WoTIdentity myAuthor = new WoTOwnIdentity(WoTIdentity.getIDFromURI(authorRequestSSK), authorRequestSSK, authorInsertSSK, "Nickname");
		myAuthor.initializeTransient(mFreetalk);
		myAuthor.storeAndCommit();
		
		FreenetURI myThreadFreenetURI = new FreenetURI("CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8");
		MessageID myThreadID = MessageID.construct("afe6519b-7fb2-4533-b172-1f966e79d127" + "@" + myAuthor.getID());
		
		FreenetURI myParentFreenetURI = new FreenetURI("CHK@H4nfdTqgQUQ0CkdPzvrs2F~IIkjOCnfEn~S042jUxuw,wkCrKtmvmYQzuo3f4v2JlB87wJkK0dspmGJ~ivztYP8,AAIA--8");
		MessageID myParentID = MessageID.construct("d5b0dcc4-91cb-4870-8ab9-8588e895fa5d" + "@" + myAuthor.getID());
		
		mMessageFreenetURI = new FreenetURI("CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8");
		MessageID myMessageID = MessageID.construct("2a3a8e7e-9e53-4978-a8fd-17b2d92d949c" + "@" + myAuthor.getID());
		
		List<MessageList.MessageReference> messageReferences = new ArrayList<MessageList.MessageReference>(2);
		for(Board board : myBoards) {
			messageReferences.add(new MessageList.MessageReference(myThreadID, myThreadFreenetURI, board, CurrentTimeUTC.get()));
			messageReferences.add(new MessageList.MessageReference(myParentID, myParentFreenetURI, board, CurrentTimeUTC.get()));
			messageReferences.add(new MessageList.MessageReference(myMessageID, mMessageFreenetURI, board, CurrentTimeUTC.get()));
		}
		WoTMessageList messageList = new WoTMessageList(mFreetalk, myAuthor, WoTMessageList.assembleURI(authorRequestSSK, 123), messageReferences);
		messageList.initializeTransient(mFreetalk);
		messageList.storeWithoutCommit();
		Persistent.checkedCommit(db, this);
		mMessageListID = messageList.getID();
		
		List<Attachment> attachments = new ArrayList<Attachment>();
		attachments.add(new Attachment(new FreenetURI("KSK@attachment1"), new MimeType("text/plain"), 10001));
		attachments.add(new Attachment(new FreenetURI("KSK@attachment2"), new MimeType("audio/ogg"), 10002));
		
		final GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
		calendar.set(2009, 05-1, 03, 16, 15, 14); final Date date = calendar.getTime();
		
		WoTMessage message = WoTMessage.construct(mFreetalk, messageList, mMessageFreenetURI, myMessageID,
				new WoTMessageURI(messageList.getURI(), myThreadID), // Thread
				new WoTMessageURI(messageList.getURI(), myParentID), // Parent
				myBoards, myBoard, myAuthor,
				"Message title <no-xml-tag>", date, "Message body <no-xml-tag>\nNew line\n> quoted *text*", attachments);
		
		mMessageID = message.getID();
		
		message.initializeTransient(mFreetalk);
		message.storeAndCommit();
	       
		mHardcodedEncodedMessage = new String(
			"<?xml version=\"1.1\" encoding=\"UTF-8\" standalone=\"no\"?>" +
			"<" + Freetalk.PLUGIN_TITLE + " Version=\"" + Version.getRealVersion() + "\">" + 
			"<Message Date=\"2009-05-03 16:15:14\" ID=\"2a3a8e7e-9e53-4978-a8fd-17b2d92d949c@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk\" Version=\"1\">" + 
			"<Boards>" +
			"<Board Name=\"eng.board1\"/>" +
			"<Board Name=\"eng.board2\"/>" +
			"<ReplyToBoard Name=\"eng.board1\"/>" +
			"</Boards>" +
			"<InReplyTo>" +
			"<Thread URI=\"SSK@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk,FjCiOUGSl6ipOE9glNai9WCp1vPM8k181Gjw62HhYSo,AQACAAE/" + Freetalk.PLUGIN_TITLE + "%7cMessageList-123#afe6519b-7fb2-4533-b172-1f966e79d127\"/>" +
			"<Message URI=\"SSK@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk,FjCiOUGSl6ipOE9glNai9WCp1vPM8k181Gjw62HhYSo,AQACAAE/" + Freetalk.PLUGIN_TITLE + "%7cMessageList-123#d5b0dcc4-91cb-4870-8ab9-8588e895fa5d\"/>" +
			"</InReplyTo>" +
			"<Subject>Message title &lt;no-xml-tag&gt;</Subject>" +
			"<Body>Message body &lt;no-xml-tag&gt;\n" +
			"New line\n&gt; quoted *text*" + ATTACHMENT_LINES + "</Body>" +
			"<Attachments>" +
			"<File MIMEType=\"text/plain\" Size=\"10001\" URI=\"KSK@attachment1\"/>" +
			"<File MIMEType=\"audio/ogg\" Size=\"10002\" URI=\"KSK@attachment2\"/>" +
			"</Attachments>" +
			"</Message>" +
			"</" + Freetalk.PLUGIN_TITLE + ">"
			);
	}

	public void testEncode() throws Exception {
		System.gc(); db.purge(); System.gc();
		
		ByteArrayOutputStream encodedMessage = new ByteArrayOutputStream(4096);
		mXML.encode(mMessageManager.get(mMessageID), encodedMessage);
		
		assertEquals(mHardcodedEncodedMessage, encodedMessage.toString().replace("\r\n", "\n"));
	}

	public void testDecode() throws Exception {
		System.gc(); db.purge(); System.gc();
		
		ByteArrayInputStream is = new ByteArrayInputStream(mHardcodedEncodedMessage.getBytes("UTF-8"));
		ByteArrayOutputStream decodedAndEncodedMessage = new ByteArrayOutputStream(4096);
		Message decodedMessage = mXML.decode(mFreetalk, is, (WoTMessageList)mMessageManager.getMessageList(mMessageListID), mMessageFreenetURI);
		decodedMessage.initializeTransient(mFreetalk);
		mXML.encode(decodedMessage, decodedAndEncodedMessage);		
		
		assertEquals(mHardcodedEncodedMessage, decodedAndEncodedMessage.toString().replace("\r\n", "\n"));
	}

	/** A CHK without a file name. */
	private static final String CHK = "CHK@H4nfdTqgQUQ0CkdPzvrs2F~IIkjOCnfEn~S042jUxuw,wkCrKtmvmYQzuo3f4v2JlB87wJkK0dspmGJ~ivztYP8,AAIA--8";

	/**
	 * Receives a message with the given elements "File", stores it, and checks it as at the start of Freetalk.
	 *
	 * @return The attachments, as read from the database.
	 */
	private Attachment[] receive(String files) throws Exception {
		// The setUp() stored the other message already
		final String id = mMessageID.replace("2a3a8e7e-9e53-4978-a8fd-17b2d92d949c", "d5b0dcc4-91cb-4870-8ab9-8588e895fa5d");
		final String xml = mHardcodedEncodedMessage.replace(mMessageID, id).replaceAll("<InReplyTo>.*</InReplyTo>", "")
			.replaceAll("(?s)<Attachments>.*</Attachments>", "<Attachments>" + Matcher.quoteReplacement(files) + "</Attachments>");
		final Message received = mXML.decode(mFreetalk, new ByteArrayInputStream(xml.getBytes("UTF-8")),
			(WoTMessageList)mMessageManager.getMessageList(mMessageListID), new FreenetURI(CHK));
		received.initializeTransient(mFreetalk);
		received.storeAndCommit();

		System.gc(); db.purge(); System.gc();
		final Message message = mMessageManager.get(id);
		message.databaseIntegrityTest();
		final Attachment[] result = message.getAttachments();
		for(Attachment attachment : result)
			attachment.databaseIntegrityTest();
		return result;
	}

	private Attachment receiveOne(String file) throws Exception {
		final Attachment[] result = receive(file);
		assertEquals(1, result.length);
		return result[0];
	}

	private static String file(String attributes) {
		return "<File URI=\"" + CHK + "/a.txt\" " + attributes + "/>";
	}

	public void testAttachmentWithoutSizeAndType() throws Exception {
		final Attachment attachment = receiveOne("<File URI=\"" + CHK + "/a.txt\"/>");
		assertEquals(-1, attachment.getSize());
		assertEquals(MimeType.DEFAULT_MIME_TYPE, attachment.getMIMEType());
		assertEquals("a.txt", attachment.getFilename());
	}

	/** A size which is not one is unknown: The message can be read nevertheless. */
	public void testAttachmentsWithWrongSizes() throws Exception {
		final Attachment[] attachments = receive(file("Size=\"\"") + file("Size=\"many\"") + file("Size=\"-5\"") + file("Size=\"1.5\"")
			+ file("Size=\"9223372036854775808\"") + file("Size=\"9223372036854775807\"") + file("Size=\"0\""));
		final long[] sizes = { -1, -1, -1, -1, -1, Long.MAX_VALUE, 0 };
		assertEquals(sizes.length, attachments.length);
		for(int i = 0; i < sizes.length; ++i)
			assertEquals("Attachment " + i, sizes[i], attachments[i].getSize());
	}

	/** A type which this node does not know, maybe because the author has a newer one, is that of any file. */
	public void testAttachmentsWithWrongTypes() throws Exception {
		final Attachment[] attachments = receive(file("MIMEType=\"\"") + file("MIMEType=\"image/from-the-future\"")
			+ file("MIMEType=\"&lt;script&gt;\"") + file("MIMEType=\"Image/PNG\"") + file("MIMEType=\"text/plain; charset=UTF-8\"")
			+ file("MIMEType=\"application/batch-SMTP\""));
		final String[] types = { "application/octet-stream", "application/octet-stream", "application/octet-stream", "image/png", "text/plain",
			"application/batch-SMTP" };
		assertEquals(types.length, attachments.length);
		for(int i = 0; i < types.length; ++i)
			assertEquals("Attachment " + i, types[i], attachments[i].getMIMEType().toString());
	}

	/** Nobody could open them. The others and the text of the message stay. */
	public void testAttachmentsWithInvalidURI() throws Exception {
		final String[] invalid = { "", "a.txt", "http://example.com/a.txt", "CHK@", "CHK@/a.txt", "CHK@abc/a.txt", "XYZ@a", "USK@a/b",
			CHK + "/%00.txt", "javascript:alert(1)" };
		final StringBuilder files = new StringBuilder("<File Size=\"5\"/>");
		for(String uri : invalid)
			files.append("<File URI=\"" + uri + "\"/>");
		assertEquals("a.txt", receiveOne(files + file("Size=\"5\"")).getFilename());
	}

	/** They are strange, but valid: The pages and the integrity test must be able to read them again. */
	public void testAttachmentsWithStrangeURI() throws Exception {
		final StringBuilder longName = new StringBuilder();
		for(int i = 0; i < 90 * 1024; ++i)
			longName.append('n');
		final String keys = CHK.substring("CHK@".length(), CHK.indexOf(",AA"));
		final String[] uris = { CHK, CHK + "/", CHK + "/a%2fb.txt", CHK + "/a/b.txt", CHK + "/../../Freetalk/", CHK + "/%0a%1b.txt",
			CHK + "/%e2%80%aegnp.exe", CHK + "/&lt;b&gt;&quot;.txt", CHK + "/a b.txt", CHK + "/a%3fb%23.txt", CHK + "/&#x202e;&#x1f600;.png",
			"freenet:" + CHK + "/a", "KSK@", "KSK@a/b", "KSK@/b", CHK + "/%zz", "SSK@" + keys + ",AQACAAE/site/a", "USK@" + keys + ",AQACAAE/site/-5/a",
			CHK + "/" + longName };
		final StringBuilder files = new StringBuilder();
		for(String uri : uris)
			files.append("<File URI=\"" + uri + "\"/>");

		final Attachment[] attachments = receive(files.toString());
		assertEquals(uris.length, attachments.length);
		for(Attachment attachment : attachments) {
			assertNotNull(attachment.getURI());
			assertFalse(attachment.getFilename().isEmpty());
		}
	}

	public void testMaximalNumberOfAttachments() throws Exception {
		final StringBuilder files = new StringBuilder();
		for(int i = 0; i < Message.MAX_ATTACHMENTS_PER_MESSAGE; ++i)
			files.append(file("Size=\"5\""));
		assertEquals(Message.MAX_ATTACHMENTS_PER_MESSAGE, receive(files.toString()).length);
	}

	public void testIntegrityTestStillFindsWrongSize() throws Exception {
		final Attachment attachment = receiveOne(file("Size=\"5\""));
		final Field size = Attachment.class.getDeclaredField("mSize");
		size.setAccessible(true);
		size.setLong(attachment, -2);
		try {
			attachment.databaseIntegrityTest();
			fail("A size of -2 is wrong");
		} catch(IllegalStateException e) { }
	}

	private static final String TEXT = "Message body <no-xml-tag>\nNew line\n> quoted *text*";

	private Message decode(String xml) throws Exception {
		final Message message = mXML.decode(mFreetalk, new ByteArrayInputStream(xml.getBytes("UTF-8")),
			(WoTMessageList)mMessageManager.getMessageList(mMessageListID), mMessageFreenetURI);
		message.initializeTransient(mFreetalk);
		return message;
	}

	private String encode(Message message) throws Exception {
		final ByteArrayOutputStream xml = new ByteArrayOutputStream();
		mXML.encode(message, xml);
		return xml.toString("UTF-8");
	}

	/** @param text Must not need to be escaped in XML. */
	private String getXML(String text, String files) {
		return mHardcodedEncodedMessage.replaceAll("(?s)<Body>.*</Attachments>",
			Matcher.quoteReplacement("<Body>" + text + "</Body><Attachments>" + files + "</Attachments>"));
	}

	/** On Windows, Java writes the line breaks as "\r\n". Whoever reads the XML gets "\n". */
	private static String getBody(String xml) {
		return xml.substring(xml.indexOf("<Body>") + "<Body>".length(), xml.indexOf("</Body>")).replace("\r\n", "\n");
	}

	private static String repeat(char c, int count) {
		final char[] result = new char[count];
		Arrays.fill(result, c);
		return new String(result);
	}

	public void testLinesOfAttachmentsAreNotPartOfTheText() throws Exception {
		assertEquals(TEXT, decode(mHardcodedEncodedMessage).getText());
	}

	/** Version 0.5 and older and other programs do not write the lines. */
	public void testMessageWithoutLinesOfAttachments() throws Exception {
		final Message message = decode(mHardcodedEncodedMessage.replace(ATTACHMENT_LINES, ""));
		assertEquals(TEXT, message.getText());
		assertEquals(2, message.getAttachments().length);
	}

	/** Only what belongs to the attachments may be hidden. */
	public void testOtherLinesStayInTheText() throws Exception {
		final String[] texts = { "a" + ATTACHMENT_LINES + "b", "a" + ATTACHMENT_LINES.replace("10001", "10003"),
			"a" + ATTACHMENT_LINES.replace("attachment2", "other"), "a" + ATTACHMENT_LINES.trim() };
		for(String text : texts)
			assertEquals(text, decode(mHardcodedEncodedMessage.replaceAll("(?s)<Body>.*</Body>", "<Body>" + text + "</Body>")).getText());
	}

	/** A text which already ends with the same lines comes back as it was. */
	public void testTextWhichEndsWithTheLines() throws Exception {
		final String text = "a" + ATTACHMENT_LINES;
		final Message message = decode(mHardcodedEncodedMessage.replaceAll("(?s)<Body>.*</Body>",
			"<Body>" + text + ATTACHMENT_LINES + "</Body>"));
		assertEquals(text, message.getText());
		assertEquals(text, decode(encode(message)).getText());
	}

	public void testNoLinesWithoutAttachments() throws Exception {
		final Message message = decode(mHardcodedEncodedMessage.replaceAll("(?s)<Body>.*</Attachments>", "<Body>a</Body>"));
		assertEquals("a", message.getText());
		assertEquals("a", getBody(encode(message)));
	}

	/** The names are written as in a link, so that the versions which only see the text find the whole key. The size can be unknown. */
	public void testLinesOfUnusualAttachments() throws Exception {
		final Message message = decode(getXML("a", "<File URI=\"" + CHK + "/&#xe9;t&#xe9; (1)&#x4e2d;.png\"/>" + file("Size=\"0\"")));
		final String xml = encode(message);
		assertEquals("a\n\nAttachments:\n- " + CHK + "/%c3%a9t%c3%a9%20%281%29%e4%b8%ad.png\n- " + CHK + "/a.txt (0 bytes)\n", getBody(xml));
		assertEquals("a", decode(xml).getText());
		assertEquals(2, decode(xml).getAttachments().length);
	}

	/** The older versions refuse a message whose text is too long, so it is sent without the lines then. */
	public void testNoLinesIfTheTextWouldBeTooLong() throws Exception {
		final int longest = Message.MAX_MESSAGE_TEXT_LENGTH - ATTACHMENT_LINES.length();
		final String files = mHardcodedEncodedMessage.replaceAll("(?s).*<Attachments>(.*)</Attachments>.*", "$1");

		final String fits = repeat('a', longest);
		assertEquals(fits + ATTACHMENT_LINES, getBody(encode(decode(getXML(fits, files)))));

		final String tooLong = repeat('a', longest + 1);
		final String xml = encode(decode(getXML(tooLong, files)));
		assertEquals(tooLong, getBody(xml));
		assertEquals(tooLong, decode(xml).getText());
		assertEquals(2, decode(xml).getAttachments().length);
	}

	/** The text fits, but not the whole XML: It contains each address twice then. */
	public void testNoLinesIfTheXMLWouldBeTooLong() throws Exception {
		final StringBuilder files = new StringBuilder();
		for(int i = 0; i < Message.MAX_ATTACHMENTS_PER_MESSAGE; ++i)
			files.append(file("Size=\"5\""));
		final String text = repeat('"', 30 * 1024) + repeat('&', 5 * 1024);

		final String xml = encode(decode(getXML(text.replace("&", "&amp;"), files.toString())));
		assertTrue(xml.length() <= WoTMessageXML.MAX_XML_SIZE);
		assertFalse(getBody(xml).contains("Attachments:"));
		assertEquals(text, decode(xml).getText());
		assertEquals(Message.MAX_ATTACHMENTS_PER_MESSAGE, decode(xml).getAttachments().length);
	}

	private static void addLinks(Quoting.TextElement element, List<String> links) {
		if(element.mType == Quoting.TextElementType.Link)
			links.add(element.mAttributes.get(MarkdownParser.URI));
		for(Quoting.TextElement child : element.mChildren)
			addLinks(child, links);
	}

	/** Version 0.3 to 0.5 have the same parser as this one: Users of these versions can click on the files. */
	public void testLinesAreLinksInTheText() throws Exception {
		final String files = file("Size=\"5\"") + "<File URI=\"" + CHK + "/my_*file*_&#x4e2d; (1).png\" Size=\"6\"/>" + "<File URI=\"" + CHK + "\"/>";
		final Message message = decode(getXML("a", files));
		final List<String> links = new ArrayList<String>();
		addLinks(Quoting.parseText(getBody(encode(message))), links);

		assertEquals(3, links.size());
		for(int i = 0; i < 3; ++i)
			assertEquals(message.getAttachments()[i].getURI(), new FreenetURI(links.get(i)));
	}

}
