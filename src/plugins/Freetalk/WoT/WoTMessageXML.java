/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.MalformedURLException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.DOMImplementation;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.Version;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.util.MimeType;
import plugins.Freetalk.util.MimeTypeParseException;
import freenet.keys.FreenetURI;
import freenet.support.Logger;

/**
 * Generator & parsers of {@link WoTMessage} XML.
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class WoTMessageXML {
	
	public static final int MAX_XML_SIZE = 128 * 1024;
	
	private static final int XML_FORMAT_VERSION = 1;
	
	
	private final SimpleDateFormat mDateFormat;	
	
	private final DocumentBuilder mDocumentBuilder;
	
	private final DOMImplementation mDOM;
	
	private final Transformer mSerializer;
	
	public WoTMessageXML() {
		try {
			DocumentBuilderFactory xmlFactory = DocumentBuilderFactory.newInstance();
			xmlFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			// DOM parser uses .setAttribute() to pass to underlying Xerces
			xmlFactory.setAttribute("http://apache.org/xml/features/disallow-doctype-decl", true);
			mDocumentBuilder = xmlFactory.newDocumentBuilder(); 
			mDOM = mDocumentBuilder.getDOMImplementation();

			mSerializer = TransformerFactory.newInstance().newTransformer();
			mSerializer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			mSerializer.setOutputProperty(OutputKeys.INDENT, "no");
			mSerializer.setOutputProperty(OutputKeys.STANDALONE, "no");
			
			mDateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
			mDateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
		}
		catch(Exception e) {
			throw new RuntimeException(e);
		}
	}
	
	
	/**
	 * Freetalk 0.5 and older do not show the attachments. So their addresses are also added to the end of the text, where these versions show
	 * them as links. {@link #decode} removes them again. They are left out if the text or the XML would be too long with them: Nobody could
	 * read the message then.
	 */
	public void encode(final Message m, final OutputStream os) throws TransformerException, ParserConfigurationException, IOException {
		synchronized(m) {
			final String text = m.getText();
			final Attachment[] attachments = m.getAttachments();
			final String textWithAttachments = text + getAttachmentLines(attachments != null ? Arrays.asList(attachments) : null);

			ByteArrayOutputStream xml = new ByteArrayOutputStream();
			encode(m, Message.isTextValid(textWithAttachments) ? textWithAttachments : text, xml);
			if(xml.size() > MAX_XML_SIZE) {
				xml = new ByteArrayOutputStream();
				encode(m, text, xml);
			}
			xml.writeTo(os);
		}
	}

	/**
	 * The receiver only finds the lines if it makes exactly the same ones from the attachments. So they must not depend on the language or on
	 * the version of Java, and changing them shows them twice in messages of other versions.
	 *
	 * @param attachments May be null.
	 * @return Empty if there are no attachments.
	 */
	private static String getAttachmentLines(final List<Attachment> attachments) {
		if(attachments == null || attachments.isEmpty())
			return "";

		final StringBuilder lines = new StringBuilder("\n\nAttachments:\n");
		for(final Attachment a : attachments) {
			lines.append("- ").append(a.getURI().toString(false, true));
			if(a.getSize() >= 0)
				lines.append(" (").append(a.getSize()).append(" bytes)");
			lines.append('\n');
		}
		return lines.toString();
	}

	private void encode(final Message m, final String text, final OutputStream os) throws TransformerException, ParserConfigurationException {
		synchronized(m) {
			final Document xmlDoc;
			synchronized(mDocumentBuilder) {
				xmlDoc = mDOM.createDocument(null, Freetalk.PLUGIN_TITLE, null);
			}	
			
			// 1.0 does not support all Unicode characters which the String class supports. To prevent us from having to filter all Strings, we use 1.1
			xmlDoc.setXmlVersion("1.1");
			
			final Element rootElement = xmlDoc.getDocumentElement();
			final Element messageElement = xmlDoc.createElement("Message");
			
			// Versions

			// We include the Freetalk version to have an easy way of handling bogus XML which might be created by bugged versions.
			rootElement.setAttribute("Version", Long.toString(Version.getRealVersion()));			
			messageElement.setAttribute("Version", Integer.toString(XML_FORMAT_VERSION));
			
			// ID
			
			messageElement.setAttribute("ID", m.getID());
			
			// Date
			
			synchronized(mDateFormat) {
				messageElement.setAttribute("Date", mDateFormat.format(m.getDate()));
			}
			
			// Boards
			
			final Element boardsTag = xmlDoc.createElement("Boards");
			for(final Board b : m.getBoards()) {
				final Element boardTag = xmlDoc.createElement("Board");
				boardTag.setAttribute("Name", b.getName());
				boardsTag.appendChild(boardTag);
			}
			
			// Reply-to board
			
			try {
				final Board replyToBoard = m.getReplyToBoard();
				final Element replyBoardTag = xmlDoc.createElement("ReplyToBoard");
				replyBoardTag.setAttribute("Name", replyToBoard.getName());
				boardsTag.appendChild(replyBoardTag);
			} catch(NoSuchBoardException e) {}
			
			messageElement.appendChild(boardsTag);

			// Parent thread / message
			
			if(!m.isThread()) {
				final Element inReplyToTag = xmlDoc.createElement("InReplyTo");
				
				try {
					final Element inReplyToThread = xmlDoc.createElement("Thread");
					inReplyToThread.setAttribute("URI", m.getThreadURI().toString());
					inReplyToTag.appendChild(inReplyToThread);
				}
				catch(NoSuchMessageException e) { }
				
				try {
					final Element inReplyToMessage = xmlDoc.createElement("Message");
					inReplyToMessage.setAttribute("URI", m.getParentURI().toString());
					inReplyToTag.appendChild(inReplyToMessage);
				}
				catch(NoSuchMessageException e) { }
				
				messageElement.appendChild(inReplyToTag);
			}
			
			// Subject/Body - they are the "core" components of a message, therefore they violate the convention and are Elements, not attributes.
			
			final Element subjectTag = xmlDoc.createElement("Subject");
			subjectTag.appendChild(xmlDoc.createTextNode(m.getTitle()));
			messageElement.appendChild(subjectTag);

			final Element bodyTag = xmlDoc.createElement("Body");
			bodyTag.appendChild(xmlDoc.createTextNode(text));
			messageElement.appendChild(bodyTag);
			
			// Attachments
			
			final Attachment[] attachments = m.getAttachments();
			if(attachments != null) {
				final Element attachmentsTag = xmlDoc.createElement("Attachments");
				for(final Attachment a : attachments) {
					final Element fileTag = xmlDoc.createElement("File"); 
					fileTag.setAttribute("URI", a.getURI().toString());
					fileTag.setAttribute("MIMEType", a.getMIMEType().toString());
					fileTag.setAttribute("Size", Long.toString(a.getSize()));
					attachmentsTag.appendChild(fileTag);
				}
				messageElement.appendChild(attachmentsTag);
			}

			rootElement.appendChild(messageElement);

			final DOMSource domSource = new DOMSource(xmlDoc);
			final StreamResult resultStream = new StreamResult(os);
			synchronized(mSerializer) {
				mSerializer.transform(domSource, resultStream);
			}
		}
	}
	
	/**
	 * @param inputStream An InputStream which must not return more than {@link MAX_XML_SIZE} bytes.
	 */
	public Message decode(Freetalk myFreetalk, InputStream inputStream, WoTMessageList messageList, FreenetURI uri) throws Exception {
		// May not be accurate by definition of available(). So the JavaDoc requires the callers to obey the size limit, this is a double-check.
		if(inputStream.available() > MAX_XML_SIZE)
			throw new IllegalArgumentException("XML contains too many bytes: " + inputStream.available());
		
		final Document xml;
		synchronized(mDocumentBuilder) {
			xml = mDocumentBuilder.parse(inputStream);
		}

		final Element messageElement = (Element)xml.getDocumentElement().getElementsByTagName("Message").item(0);
		
		// Format version
		
		if(Integer.parseInt(messageElement.getAttribute("Version")) > XML_FORMAT_VERSION)
			throw new Exception("Version " + messageElement.getAttribute("Version") + " > " + XML_FORMAT_VERSION);
		
		// ID
		
		final MessageID messageID = MessageID.construct(messageElement.getAttribute("ID"));
		messageID.throwIfAuthorDoesNotMatch(messageList.getAuthor()); // Double check, the message constructor should also do this.
		
		// Date
		
		final Date messageDate;
		synchronized(mDateFormat) {
			messageDate = mDateFormat.parse(messageElement.getAttribute("Date"));
		}
		
		// Board list
		
		final Element boardsElement = (Element)messageElement.getElementsByTagName("Boards").item(0);
		final NodeList boardList = boardsElement.getElementsByTagName("Board");
		
		if(boardList.getLength() > Message.MAX_BOARDS_PER_MESSAGE)
			throw new IllegalArgumentException("Too many boards: " + boardList.getLength());
		
		final Set<Board> messageBoards = new HashSet<Board>(boardList.getLength() * 2);
		
		for(int i = 0; i < boardList.getLength(); ++i) {
			final Element boardElement = (Element)boardList.item(i);
			messageBoards.add(myFreetalk.getMessageManager().getOrCreateBoard(boardElement.getAttribute("Name")));
		}
		
		// ReplyTo board
		
		final Element replyToBoardElement = (Element)boardsElement.getElementsByTagName("ReplyToBoard").item(0);
		final Board messageReplyToBoard =  replyToBoardElement != null ? myFreetalk.getMessageManager().getOrCreateBoard(replyToBoardElement.getAttribute("Name")) : null; 
		
		// Parent / thread URI
		
		WoTMessageURI parentMessageURI = null;
		WoTMessageURI parentThreadURI = null;
		
		final Element inReplyToElement = (Element)messageElement.getElementsByTagName("InReplyTo").item(0);
		if(inReplyToElement != null) {
			final Element parentElement = (Element)inReplyToElement.getElementsByTagName("Message").item(0);
			if(parentElement != null)
				parentMessageURI = new WoTMessageURI(parentElement.getAttribute("URI"));
		
			Element threadElement = (Element)inReplyToElement.getElementsByTagName("Thread").item(0);
			if(threadElement != null)
				parentThreadURI = new WoTMessageURI(threadElement.getAttribute("URI"));
		}
		
		// Title / body
		
		final String messageTitle = messageElement.getElementsByTagName("Subject").item(0).getTextContent();
		String messageBody = messageElement.getElementsByTagName("Body").item(0).getTextContent();
		
		// Attachments
		
		final Element attachmentsElement = (Element)messageElement.getElementsByTagName("Attachments").item(0);
		ArrayList<Message.Attachment> messageAttachments = null;
		if(attachmentsElement != null) {
			final NodeList fileElements = attachmentsElement.getElementsByTagName("File");
			
			if(fileElements.getLength() > Message.MAX_ATTACHMENTS_PER_MESSAGE)
				throw new IllegalArgumentException("Too many attachments listed in message: " + fileElements.getLength());
						
			messageAttachments = new ArrayList<Message.Attachment>(fileElements.getLength() + 1);
			
			for(int i = 0; i < fileElements.getLength(); ++i) {
				final Element fileElement = (Element)fileElements.item(i);
				final Attachment attachment = decodeAttachment(fileElement);
				if(attachment != null) {
					attachment.initializeTransient(myFreetalk);
					messageAttachments.add(attachment);
				}
			}
		}

		// See encode()
		final String attachmentLines = getAttachmentLines(messageAttachments);
		if(messageBody.endsWith(attachmentLines))
			messageBody = messageBody.substring(0, messageBody.length() - attachmentLines.length());
		
		return WoTMessage.construct(myFreetalk, messageList, uri, messageID, parentThreadURI, parentMessageURI, messageBoards, messageReplyToBoard,
									messageList.getAuthor(), messageTitle, messageDate, messageBody, messageAttachments);
	}

	/**
	 * A wrong attachment must not cost the text of the message: If this threw, the message would count as not fetched, and would be
	 * fetched again and again, each time in vain.
	 *
	 * @return Null if the URI is not a Freenet key: Nobody could open the file. An unknown type is replaced by that of any file, a size which
	 *     is not one is unknown.
	 */
	private static Attachment decodeAttachment(final Element file) {
		final FreenetURI uri;
		try {
			uri = new FreenetURI(file.getAttribute("URI"));
			// The database stores the text of the URI: It must be possible to read it again.
			new FreenetURI(uri.toString());
			if(uri.isCHK() && uri.getRoutingKey() == null)
				throw new MalformedURLException("No routing key");
		} catch(MalformedURLException e) {
			Logger.warning(WoTMessageXML.class, "Ignoring an attachment with an invalid URI: " + e);
			return null;
		}

		return new Attachment(uri, decodeMIMEType(file.getAttribute("MIMEType")), decodeSize(file.getAttribute("Size")));
	}

	private static MimeType decodeMIMEType(final String type) {
		try {
			return new MimeType(type);
		} catch(MimeTypeParseException e) {
			// Maybe only written differently: "Text/Plain; charset=UTF-8"
			try {
				return new MimeType(type.replaceFirst(";.*", "").trim().toLowerCase(Locale.ROOT));
			} catch(MimeTypeParseException e2) {
				return MimeType.DEFAULT_MIME_TYPE;
			}
		}
	}

	/** @return -1 if the size is missing or wrong. */
	private static long decodeSize(final String size) {
		try {
			return Math.max(-1, Long.parseLong(size));
		} catch(NumberFormatException e) {
			return -1;
		}
	}
}
