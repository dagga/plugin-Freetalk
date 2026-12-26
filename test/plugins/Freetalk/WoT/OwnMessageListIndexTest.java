/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import plugins.Freetalk.Board;
import plugins.Freetalk.DatabaseBasedTest;
import plugins.Freetalk.FetchFailedMarker;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageList.MessageListID;
import plugins.Freetalk.Persistent;
import freenet.keys.FreenetURI;
import freenet.support.SimpleFieldSet;

/**
 * Tests the index of the own message lists after a loss of the database: WoT still has the index of the latest list which the own
 * identity published, see {@link WoTIdentityManager#getMessageListIndexInWoT(String)}. A new list must not be inserted at a lower
 * index, nobody would see it there, and a lower index must not be published.
 */
public final class OwnMessageListIndexTest extends DatabaseBasedTest {

	private static final String REQUEST_SSK
		= "SSK@lY~N0Nk5NQpt6brGgtckFHPY11GzgkDn4VDszL6fwPg,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQACAAE/WoT";

	private static final String INSERT_SSK
		= "SSK@egaZBiTrPGsiLVBJGT91MOX5jtC6pFIDFDyjt3FcsRI,GDQlSg9ncBBF8XIS-cXYb-LM9JxE3OiSydyOaZgCS4k,AQECAAE/WoT";

	private static final String MESSAGE_URI
		= "CHK@7qMS7LklYIhbZ88i0~u97lxrLKS2uxNwZWQOjPdXnJw,IlA~FSjWW2mPWlzWx7FgpZbBErYdLkqie1uSrcN~LbM,AAIA--8";

	private WoTIdentityManager mIdentityManager;

	private WoTMessageManager mMessageManager;

	private WoTOwnIdentity mAuthor;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mIdentityManager = mFreetalk.getIdentityManager();
		mMessageManager = mFreetalk.getMessageManager();
		final FreenetURI requestURI = new FreenetURI(REQUEST_SSK);
		mAuthor = new WoTOwnIdentity(WoTIdentity.getIDFromURI(requestURI), requestURI, new FreenetURI(INSERT_SSK), "author");
		mAuthor.initializeTransient(mFreetalk);
		mAuthor.storeAndCommit();
	}

	/** Receives the reply of WoT to GetOwnIdentities. The index is not in it if it is null. */
	private void receiveOwnIdentities(final String nickname, final String messageListIndex) {
		final SimpleFieldSet reply = new SimpleFieldSet(true);
		reply.putOverwrite("Message", "OwnIdentities");
		reply.putOverwrite("Identity0", mAuthor.getID());
		reply.putOverwrite("RequestURI0", REQUEST_SSK);
		reply.putOverwrite("InsertURI0", INSERT_SSK);
		reply.putOverwrite("Nickname0", nickname);
		reply.putOverwrite("Contexts0.Context0", Freetalk.WOT_CONTEXT);
		reply.putOverwrite("Properties0.Property0.Name", "IntroductionPuzzleCount");
		reply.putOverwrite("Properties0.Property0.Value", "10");
		if(messageListIndex != null) {
			reply.putOverwrite("Properties0.Property1.Name", WoTIdentityManager.MESSAGE_LIST_INDEX_PROPERTY);
			reply.putOverwrite("Properties0.Property1.Value", messageListIndex);
		}
		reply.put("Amount", 1);
		mIdentityManager.parseOwnIdentities(reply);
	}

	private void receiveIndex(final String messageListIndex) {
		receiveOwnIdentities("author", messageListIndex);
	}

	/** Stores a list which waits for its insert. */
	private WoTOwnMessageList storeList(final long index) {
		final WoTOwnMessageList list = new WoTOwnMessageList(mAuthor, index);
		list.initializeTransient(mFreetalk);
		list.storeWithoutCommit();
		Persistent.checkedCommit(db, this);
		return list;
	}

	private void insertSucceeds(final WoTOwnMessageList list) throws Exception {
		mMessageManager.onMessageListInsertStarted(list);
		mMessageManager.onMessageListInsertSucceeded(list.getURI());
	}

	/** Posts a message whose insert succeeds: It is added to a message list, a new one if none waits for its insert. */
	private void postMessage() throws Exception {
		final Board board = mMessageManager.getOrCreateBoard("eng.test");
		final WoTOwnMessage message = mMessageManager.postMessage(null, null, Collections.singleton(board), null, mAuthor, "title",
			null, "text", null);
		mMessageManager.onOwnMessageInserted(message.getID(), new FreenetURI(MESSAGE_URI));
	}

	/** Does what the {@link WoTMessageListInserter} does before it inserts the lists. @return The indices which it inserts. */
	private List<Long> getInsertedIndices() {
		final List<Long> result = new ArrayList<Long>();
		for(WoTOwnMessageList list : mMessageManager.getNotInsertedOwnMessageLists()) {
			if(mMessageManager.updateIndexBeforeInsert(list))
				result.add(list.getIndex());
		}
		Collections.sort(result);
		return result;
	}

	private long getFreeIndex() {
		return mMessageManager.getFreeOwnMessageListIndex(mAuthor);
	}

	public void testEmptyDatabaseContinuesAfterThePublishedIndex() throws Exception {
		receiveIndex("57");
		assertEquals(58, getFreeIndex());

		postMessage();
		assertEquals(Arrays.asList(58L), getInsertedIndices());
		insertSucceeds(mMessageManager.getNotInsertedOwnMessageLists().next());
		assertEquals(59, getFreeIndex());
		assertEquals(58, mIdentityManager.getMessageListIndexToPublish(mAuthor));
	}

	/** Some old lists were fetched back, or are marked as not found: They are lower than the published index. */
	public void testLowerListsInTheDatabase() throws Exception {
		mMessageManager.onMessageListFetchFailed(mAuthor, WoTMessageList.assembleURI(mAuthor.getRequestURI(), 3),
			FetchFailedMarker.Reason.ParsingFailed);
		assertEquals(4, getFreeIndex());
		receiveIndex("57");
		assertEquals(58, getFreeIndex());
		mMessageManager.onMessageListFetchFailed(mAuthor, WoTMessageList.assembleURI(mAuthor.getRequestURI(), 60),
			FetchFailedMarker.Reason.DataNotFound);
		assertEquals(58, getFreeIndex());
	}

	/** The database was not lost: It decides, as before. */
	public void testHigherIndexInTheDatabase() throws Exception {
		insertSucceeds(storeList(60));
		receiveIndex("57");
		assertEquals(61, getFreeIndex());
		assertEquals(60, mIdentityManager.getMessageListIndexToPublish(mAuthor));

		postMessage();
		assertEquals(Arrays.asList(61L), getInsertedIndices());
	}

	public void testLowerIndexIsNotPublished() throws Exception {
		insertSucceeds(storeList(0));
		assertEquals(-1, mIdentityManager.getMessageListIndexToPublish(mAuthor)); // WoT did not tell its index yet
		receiveIndex("57");
		assertEquals(-1, mIdentityManager.getMessageListIndexToPublish(mAuthor));
		insertSucceeds(storeList(57));
		assertEquals(-1, mIdentityManager.getMessageListIndexToPublish(mAuthor)); // Published already
		insertSucceeds(storeList(58));
		assertEquals(58, mIdentityManager.getMessageListIndexToPublish(mAuthor));
	}

	/** A reply of WoT which is older than the index known already does not lower it. */
	public void testKnownIndexIsNotLowered() {
		receiveIndex("57");
		for(String older : new String[] { "56", null, "invalid" }) {
			receiveIndex(older);
			assertEquals(58, getFreeIndex());
		}
		receiveIndex("70");
		assertEquals(71, getFreeIndex());
	}

	/** The lists which were created before WoT told the index are not inserted until then, and get a new index. */
	public void testListsCreatedBeforeTheIndexIsKnownAreMoved() throws Exception {
		postMessage();
		storeList(1);
		assertNull(mIdentityManager.getMessageListIndexInWoT(mAuthor.getID()));
		assertEquals(Collections.<Long>emptyList(), getInsertedIndices());

		receiveIndex("57");
		assertEquals(Arrays.asList(58L, 59L), getInsertedIndices());
		assertEquals(Arrays.asList(58L, 59L), getInsertedIndices()); // Not moved again

		// The moved lists are in the database, with their messages
		final HashSet<String> expected = new HashSet<String>(Arrays.asList(
			MessageListID.construct(mAuthor, 58).toString(), MessageListID.construct(mAuthor, 59).toString()));
		final HashSet<String> ids = new HashSet<String>();
		int messageCount = 0;
		reopenDatabase();
		for(WoTOwnMessageList list : mFreetalk.getMessageManager().getNotInsertedOwnMessageLists()) {
			ids.add(list.getID());
			messageCount += list.getMessageCount();
		}
		assertEquals(expected, ids);
		assertEquals(1, messageCount);
	}

	/** The lists whose insert was started or finished keep their index, also if the insert failed and a later list was published. */
	public void testStartedAndInsertedListsAreNotMoved() throws Exception {
		receiveIndex(null);
		final WoTOwnMessageList failed = storeList(0);
		final WoTOwnMessageList running = storeList(1);
		final WoTOwnMessageList inserted = storeList(2);
		mMessageManager.onMessageListInsertStarted(failed);
		mMessageManager.onMessageListInsertStarted(running);
		insertSucceeds(inserted);
		mMessageManager.onMessageListInsertFailed(failed.getURI(), false);
		receiveIndex("2"); // Published by us

		assertEquals(Arrays.asList(0L), getInsertedIndices());
		assertEquals(0, failed.getIndex());
		assertEquals(1, running.getIndex());
		assertEquals(2, inserted.getIndex());
	}

	/** A list whose insert collides is moved after the published index too. */
	public void testCollision() throws Exception {
		final WoTOwnMessageList list = storeList(0);
		mMessageManager.onMessageListInsertStarted(list);
		receiveIndex("57");
		mMessageManager.onMessageListInsertFailed(list.getURI(), true);
		assertEquals(58, list.getIndex());
	}

	/** An own identity which never published an index, or an invalid one, starts at 0 and is not blocked. */
	public void testMissingOrInvalidIndex() throws Exception {
		postMessage();
		for(String index : new String[] { null, "", "invalid", "-1", "2147483648" }) {
			receiveIndex(index);
			assertEquals(Long.valueOf(-1), mIdentityManager.getMessageListIndexInWoT(mAuthor.getID()));
			assertEquals(1, getFreeIndex());
			assertEquals(Arrays.asList(0L), getInsertedIndices());
			assertEquals(-1, mIdentityManager.getMessageListIndexToPublish(mAuthor)); // Nothing was inserted yet
		}
		insertSucceeds(mMessageManager.getNotInsertedOwnMessageLists().next());
		assertEquals(0, mIdentityManager.getMessageListIndexToPublish(mAuthor));
	}

	/** While WoT restores an own identity from the network, it lists it without nickname, and does not know its properties yet. */
	public void testIndexIsNotKnownWhileWoTRestoresTheIdentity() {
		storeList(0);
		receiveOwnIdentities("", null);
		assertNull(mIdentityManager.getMessageListIndexInWoT(mAuthor.getID()));
		assertEquals(Collections.<Long>emptyList(), getInsertedIndices());
		receiveIndex("57");
		assertEquals(Arrays.asList(58L), getInsertedIndices());
	}

	/** The subscription to the own message lists looks for the published one, which is not in the database anymore. */
	public void testEditionHint() throws Exception {
		assertEquals(0, mMessageManager.getNewMessageListIndexEditionHint(mAuthor));
		receiveIndex("57");
		assertEquals(57, mMessageManager.getNewMessageListIndexEditionHint(mAuthor));
		insertSucceeds(storeList(58));
		assertEquals(58, mMessageManager.getNewMessageListIndexEditionHint(mAuthor));
	}
}
