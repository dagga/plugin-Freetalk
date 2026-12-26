/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.Date;

import plugins.Freetalk.Board;
import plugins.Freetalk.MessageManager.BoardEstimate;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.exceptions.NoSuchMessageException;

/** What {@link SelectBoardsPage} shows about a board. It is read once, then {@link BoardFilter} filters and sorts it. */
final class BoardListEntry {

	final String mName;
	/** The first part of the name, for example "eng". */
	final String mLanguage;
	/** Can be null. */
	final String mDescription;
	final Date mFirstSeen;
	final boolean mIsSubscribed;
	final boolean mHasUnreadMessages;
	/** An estimate if the board is not subscribed, see {@link BoardEstimate#mAvailableCount}. */
	final int mMessageCount;
	/** The messages which cannot be fetched. Not known for a subscribed board. */
	final int mLostCount;
	/** Null if there is no message. Only the day if the board is not subscribed. */
	final Date mLatestMessage;

	BoardListEntry(String name, String language, String description, Date firstSeen, boolean isSubscribed, boolean hasUnreadMessages,
			int messageCount, int lostCount, Date latestMessage) {
		mName = name;
		mLanguage = language;
		mDescription = description;
		mFirstSeen = firstSeen;
		mIsSubscribed = isSubscribed;
		mHasUnreadMessages = hasUnreadMessages;
		mMessageCount = messageCount;
		mLostCount = lostCount;
		mLatestMessage = latestMessage;
	}

	static BoardListEntry ofSubscribed(Board board, SubscribedBoard subscription, OwnIdentity viewer) {
		Date latest = null;
		try {
			latest = subscription.getLatestMessage().getMessageDate();
		} catch(NoSuchMessageException e) {
			// Stays null
		}
		return new BoardListEntry(board.getName(), board.getLanguage().id, board.getDescription(viewer), board.getFirstSeenDate(), true,
			subscription.getUnreadMessageCount() > 0, subscription.messageCount(), 0, latest);
	}

	/** The messages of the board are not downloaded, only the message lists tell about them. */
	static BoardListEntry ofNotSubscribed(Board board, BoardEstimate estimate, OwnIdentity viewer) {
		return new BoardListEntry(board.getName(), board.getLanguage().id, board.getDescription(viewer), board.getFirstSeenDate(), false,
			false, estimate.mAvailableCount, estimate.mKnownCount - estimate.mAvailableCount, estimate.mNewestDate);
	}

}
