/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import freenet.l10n.BaseL10n;
import freenet.node.PrioRunnable;
import freenet.support.Executor;
import freenet.support.Logger;
import freenet.support.TrivialTicker;
import freenet.support.io.NativeThread;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.SubscribedBoard;

/**
 * Marks the menu of Freetalk with a dot if there are unread messages in the subscribed boards.
 *
 * The menu is on all pages of the node, and the node asks for its text each time. So {@link #getString(BaseL10n, String)} never uses the
 * database or a lock: It uses what {@link #update()} found, which runs in the background once per {@link #UPDATE_PERIOD}, and after each
 * page of Freetalk because it may have marked messages as read.
 */
final class MenuUnreadMark implements PrioRunnable {

	static final String MENU_NAME = "WebInterface.DiscussionMenuName";

	static final String MENU_TOOLTIP = "WebInterface.DiscussionMenuName.Tooltip";

	private static final String MENU_TOOLTIP_UNREAD = "WebInterface.DiscussionMenuName.Tooltip.Unread";

	/** After the name of the menu, like the mark of the plugin HyphaGames. A character: The node shows the name as plain text. */
	private static final String MARK = "\u25CF";

	/** Instead of the mark if there is none: a space about as wide, so the menus do not move when the mark appears. */
	private static final String BLANK = "\u2007";

	private static final long UPDATE_PERIOD = 60 * 1000;

	private final MessageManager mMessageManager;

	private final Configuration mConfig;

	/** Null in unit tests. */
	private final TrivialTicker mTicker;

	/** The ID of the own identity which used the web interface last, null if none did yet. {@link #update()} stores it. */
	private volatile String mViewerID;

	private volatile boolean mHasUnread = false;

	/** Synchronized on this. */
	private boolean mTerminated = false;

	MenuUnreadMark(MessageManager messageManager, Configuration config, Executor executor) {
		mMessageManager = messageManager;
		mConfig = config;
		mViewerID = config.getString(Configuration.WEB_INTERFACE_LAST_VIEWER);
		mTicker = executor != null ? new TrivialTicker(executor) : null;
	}

	/** @return The translation of the given key, with the mark if it is the name of the menu and there are unread messages. */
	String getString(BaseL10n l10n, String key) {
		final boolean hasUnread = mHasUnread;
		if(key.equals(MENU_NAME))
			return l10n.getString(key) + (hasUnread ? MARK : BLANK);
		if(key.equals(MENU_TOOLTIP) && hasUnread)
			return l10n.getString(MENU_TOOLTIP_UNREAD);
		return l10n.getString(key);
	}

	/**
	 * Only the boards of this own identity count from now on. The menu cannot know the session of the page on which it is, and the boards
	 * of an own identity which the user does not use anymore would keep the mark forever. Remembered when Freetalk is restarted.
	 */
	void setViewer(String ownIdentityID) {
		mViewerID = ownIdentityID;
	}

	/** Updates the mark soon, in the background. */
	void scheduleUpdate() {
		schedule(0);
	}

	private void schedule(long delay) {
		if(mTicker != null)
			mTicker.rescheduleTimedJob(this, "Freetalk " + getClass().getSimpleName(), delay);
	}

	@Override public void run() {
		try {
			update();
		} catch(RuntimeException e) {
			Logger.error(this, "Looking for unread messages failed", e);
		} finally {
			schedule(UPDATE_PERIOD);
		}
	}

	@Override public int getPriority() {
		return NativeThread.LOW_PRIORITY;
	}

	synchronized void update() {
		if(mTerminated)
			return;

		final String viewerID = mViewerID;
		mHasUnread = hasUnreadMessages(viewerID);
		storeViewer(viewerID);
	}

	private void storeViewer(String viewerID) {
		synchronized(mConfig) {
			if(viewerID == null || viewerID.equals(mConfig.getString(Configuration.WEB_INTERFACE_LAST_VIEWER)))
				return;

			mConfig.set(Configuration.WEB_INTERFACE_LAST_VIEWER, viewerID);
			mConfig.storeAndCommit();
		}
	}

	/** @param viewerID Null for the boards of all own identities. */
	private boolean hasUnreadMessages(String viewerID) {
		synchronized(mMessageManager) {
			for(final SubscribedBoard board : mMessageManager.subscribedBoardIterator()) {
				if((viewerID == null || board.getSubscriber().getID().equals(viewerID)) && board.getUnreadMessageCount() > 0)
					return true;
			}
		}
		return false;
	}

	/** Waits for a running {@link #update()}: The database is closed after this. */
	void terminate() {
		synchronized(this) {
			mTerminated = true;
		}
		if(mTicker != null)
			mTicker.shutdown();
	}

}
