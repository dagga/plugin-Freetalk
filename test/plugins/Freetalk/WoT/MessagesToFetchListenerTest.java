/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.Message.MessageID;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.MessageList.MessageListID;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.Persistent;
import plugins.Freetalk.util.CurrentTimeUTC;
import freenet.keys.FreenetURI;

/** Tests when the message fetcher is woken up, see {@link MessageManager#setMessagesToFetchListener(Runnable)}. */
public class MessagesToFetchListenerTest extends DatabaseBasedTest {

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity mAuthor;

	private Board mBoard;

	/** How often the listener was called. */
	private int mCalls = 0;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mMessageManager = mFreetalk.getMessageManager();

		final FreenetURI requestURI = new FreenetURI(
			"SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT");
		final FreenetURI insertURI = new FreenetURI(
			"SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT");
		mAuthor = new WoTOwnIdentity(WoTOwnIdentity.getIDFromURI(requestURI), requestURI, insertURI, "author");
		mAuthor.initializeTransient(mFreetalk);
		mAuthor.storeWithoutCommit();
		Persistent.checkedCommit(db, this);

		mBoard = mMessageManager.getOrCreateBoard("eng.test");
		mMessageManager.setMessagesToFetchListener(() -> ++mCalls);
	}

	private FreenetURI getListURI(final long index) throws Exception {
		return WoTMessageList.assembleURI(mAuthor.getRequestURI(), index);
	}

	private WoTMessageURI newMessageURI(final long index) throws Exception {
		final WoTMessageURI uri = new WoTMessageURI(getListURI(index) + "#" + UUID.randomUUID());
		uri.initializeTransient(mFreetalk);
		return uri;
	}

	/** Receives a message list with one message, as the fetchers do. */
	private void receiveList(final long index, final WoTMessageURI message) throws Exception {
		final List<MessageList.MessageReference> references = new ArrayList<MessageList.MessageReference>(1);
		references.add(new MessageList.MessageReference(MessageID.construct(message.getMessageID()), new FreenetURI("CHK@"), mBoard,
			new Date(CurrentTimeUTC.getInMillis())));
		mMessageManager.onMessageListReceived(new WoTMessageList(mFreetalk, mAuthor, getListURI(index), references));
	}

	public void testNewMessage() throws Exception {
		receiveList(0, newMessageURI(0));
		assertEquals(1, mCalls);
		receiveList(1, newMessageURI(1));
		assertEquals(2, mCalls);
	}

	/** The listener starts a thread which reads the database: The list must be there already. */
	public void testListIsStoredBeforeTheCall() throws Exception {
		mMessageManager.subscribeToBoard(mAuthor, mBoard.getName()); // Only messages of subscribed boards are fetched
		mMessageManager.setMessagesToFetchListener(() -> {
			++mCalls;
			assertEquals(1, mMessageManager.notDownloadedMessageIterator().size());
		});
		receiveList(0, newMessageURI(0));
		assertEquals(1, mCalls);
	}

	public void testListWhichIsKnownAlready() throws Exception {
		final WoTMessageURI message = newMessageURI(0);
		receiveList(0, message);
		receiveList(0, message);
		assertEquals(1, mCalls);
	}

	/** The list of a reference to a message which another list contained already. */
	public void testMessageWhichWasDownloadedAlready() throws Exception {
		final WoTMessageURI uri = newMessageURI(0);
		receiveList(0, uri);
		final WoTMessageList list
			= (WoTMessageList)mMessageManager.getMessageList(MessageListID.construct(mAuthor, 0).toString());
		final Set<Board> boards = new HashSet<Board>();
		boards.add(mBoard);
		mMessageManager.onMessageReceived(WoTMessage.construct(mFreetalk, list, new FreenetURI("CHK@"),
			MessageID.construct(uri.getMessageID()), null, null, boards, mBoard, mAuthor, "title",
			new Date(CurrentTimeUTC.getInMillis()), "text", null));

		receiveList(1, uri);
		assertEquals(1, mCalls);
	}

	/** A list which could not be fetched is stored as a ghost, with nothing to fetch. */
	public void testFailedList() throws Exception {
		mMessageManager.onMessageListFetchFailed(mAuthor, getListURI(0), FetchFailedMarker.Reason.DataNotFound);
		assertEquals(0, mCalls);
		receiveList(0, newMessageURI(0));
		assertEquals(1, mCalls);
	}

	public void testWithoutListener() throws Exception {
		mMessageManager.setMessagesToFetchListener(null);
		receiveList(0, newMessageURI(0));
		assertEquals(0, mCalls);
	}
}
