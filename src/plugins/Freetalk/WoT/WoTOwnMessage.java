/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.Date;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageURI;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.OwnMessage;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageListException;
import freenet.keys.FreenetURI;

/**
 * @author xor (xor@freenetproject.org)
 */
//@IndexedField // I can't think of any query which would need to get all WoTOwnMessage objects.
public final class WoTOwnMessage extends OwnMessage {

	public static WoTOwnMessage construct(Freetalk myFreetalk, WoTMessageURI myParentThreadURI, Message newParentMessage, Set<Board> newBoards, Board newReplyToBoard, 
			OwnIdentity newAuthor, String newTitle, Date newDate, String newText, List<Attachment> newAttachments) throws InvalidParameterException {
		
		return new WoTOwnMessage(myFreetalk, myParentThreadURI, newParentMessage, newBoards, newReplyToBoard, newAuthor, newTitle, newDate, newText, newAttachments);
	}

	/**
	 * Creates a message again which was not published yet when the database was lost, see {@link WoTUserData}. It keeps its ID: If it was sent
	 * nevertheless, the readers do not get it twice.
	 *
	 * @param threadURI Null if the message is a thread.
	 * @param parentURI Null if the message is a thread.
	 */
	static WoTOwnMessage restore(Freetalk freetalk, MessageID id, WoTMessageURI threadURI, WoTMessageURI parentURI, Set<Board> boards, Board replyToBoard,
			OwnIdentity author, String title, Date date, String text, List<Attachment> attachments) throws InvalidParameterException {

		return new WoTOwnMessage(freetalk, id, threadURI, parentURI, boards, replyToBoard, author, title, date, text, attachments);
	}

	/** Only for the database, which sets the fields. */
	private WoTOwnMessage() { }

	protected WoTOwnMessage(Freetalk myFreetalk, WoTMessageURI myParentThreadURI, Message newParentMessage, Set<Board> newBoards, Board newReplyToBoard, OwnIdentity newAuthor,
			String newTitle, Date newDate, String newText, List<Attachment> newAttachments) throws InvalidParameterException {
		
		// TODO: Add some (configurable?) randomization to the date of the message to make correlation attacks more difficult.
		this(myFreetalk, MessageID.constructRandomID(newAuthor), myParentThreadURI, (newParentMessage == null ? null : newParentMessage.getURI()),
			  newBoards, newReplyToBoard, newAuthor, newTitle, newDate, newText, newAttachments);
	}

	private WoTOwnMessage(Freetalk myFreetalk, MessageID newID, MessageURI newThreadURI, MessageURI newParentURI, Set<Board> newBoards, Board newReplyToBoard,
			OwnIdentity newAuthor, String newTitle, Date newDate, String newText, List<Attachment> newAttachments) throws InvalidParameterException {

		super(myFreetalk, null, null, newID, null, newThreadURI, newParentURI, newBoards, newReplyToBoard, newAuthor, newTitle, newDate, newText,
			newAttachments);
	}
	
	@Override
	public void databaseIntegrityTest() throws Exception {
		super.databaseIntegrityTest();
		
		if(super.getURI() != null && !(super.getURI() instanceof WoTMessageURI))
			throw new IllegalStateException("super.getURI() == " + super.getURI());
		
		if(!(super.getAuthor() instanceof WoTOwnIdentity))
			throw new IllegalStateException("super.getAuthor() == " + super.getAuthor());
		
		try {
			if(!(super.getThreadURI() instanceof WoTMessageURI))
				throw new IllegalStateException("super.getThreadURI() == " + super.getThreadURI());
			
			if(!(super.getThread() instanceof WoTMessage))
				throw new IllegalStateException("super.getThread() == " + super.getThread());
		} catch(NoSuchMessageException e) {}
	
		try {
			if(!(super.getParentURI() instanceof WoTMessageURI))
				throw new IllegalStateException("super.getParentURI() == " + super.getParentURI());
			
			if(!(super.getParent() instanceof WoTMessage))
				throw new IllegalStateException("super.getParent() == " + super.getParent());
		} catch(NoSuchMessageException e) {}
		
		try {
			if(!(super.getMessageList() instanceof WoTOwnMessageList))
				throw new IllegalStateException("super.getMessageList() == " + super.getMessageList());
		} catch(NoSuchMessageListException e) {}
	}

	@Override public WoTMessageURI calculateURI() throws NoSuchMessageListException {
		return calculateURI(getMessageList(), MessageID.construct(this));
	}
	
	public static WoTMessageURI calculateURI(MessageList myMessageList, MessageID myID) {
		return new WoTMessageURI(myMessageList.getURI(), myID);
	}
	
	/**
	 * Generate the insert URI for a message.
	 */
	@Override public synchronized FreenetURI getInsertURI() {
		return FreenetURI.EMPTY_CHK_URI;
	}

}
