/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.File;
import java.net.URI;
import java.util.concurrent.atomic.AtomicReference;

import plugins.Freetalk.Freetalk;
import freenet.clients.http.PageMaker;
import freenet.clients.http.RedirectException;
import freenet.clients.http.ToadletContext;
import freenet.node.NodeClientCore;
import freenet.support.api.HTTPRequest;

/**
 * The web interface while Freetalk did not start because it found only the database of an old version, which it cannot read: One page
 * which tells how to keep the data, and which can start Freetalk without it.
 *
 * It replaces the {@link WebInterface}, which needs the database, and uses its menu and its URI. So only one of them may be registered.
 */
public final class OldDatabaseNotice {

	/** The last version which can read the old database. */
	public static final String CONVERTER_VERSION = "0.4.1";

	public static final String CONVERTER_RELEASE_URI = "https://github.com/dagga/plugin-Freetalk/releases/tag/v0.4.1";

	public static final String CONVERTER_FREENET_KEY
		= "CHK@iv3uz14PRBE-3gZ-RAAdF3lg7odWgVZWkO9vy4BZjvo,SdZZL3oyPb5HXyO~zV6DcT4LpyrjZl4BJlwV3gPPIOw,AAMC--8/Freetalk-0.4.1.jar";

	private static final String MENU_ITEM = "WebInterface.DiscussionMenuItem.OldDatabase";

	enum State {
		/** The user has to choose. */
		NOTICE,
		/** The user chose to start without the old data. */
		STARTING,
		/** Starting without the old data failed. */
		FAILED
	}

	private final Freetalk mFreetalk;

	private final PageMaker mPageMaker;

	private final RegisteredPages mPages;

	private final NoticeToadlet mNoticeToadlet;

	private final WebInterfaceToadlet mCSSToadlet;

	/** Synchronized on this. */
	private boolean mIsRegistered = false;

	/** @param startWithoutOldData Called once, by the thread of the request in which the user chose it: It must not start Freetalk itself. */
	public OldDatabaseNotice(Freetalk freetalk, File oldDatabase, Runnable startWithoutOldData) {
		mFreetalk = freetalk;
		mPageMaker = freetalk.getPluginRespirator().getPageMaker();
		mPages = new RegisteredPages(freetalk.getPluginRespirator().getToadletContainer());

		final NodeClientCore clientCore = freetalk.getPluginRespirator().getNode().clientCore;
		mNoticeToadlet = new NoticeToadlet(freetalk, clientCore, oldDatabase, startWithoutOldData);
		mCSSToadlet = new WebInterface.CSSWebInterfaceToadlet(null, null, clientCore, "CSS");
	}

	/** Shows the page. */
	public synchronized void register() {
		if(mIsRegistered)
			return;
		mIsRegistered = true;

		mPageMaker.addNavigationCategory(Freetalk.PLUGIN_URI + "/", MenuUnreadMark.MENU_NAME, MenuUnreadMark.MENU_TOOLTIP, mFreetalk, 1);
		// Also shown for the URIs of all other pages of Freetalk, which begin with this one
		mPages.register(mNoticeToadlet, MenuUnreadMark.MENU_NAME, Freetalk.PLUGIN_URI + "/", MENU_ITEM, MENU_ITEM + ".Tooltip");
		mPages.register(mCSSToadlet, Freetalk.PLUGIN_URI + "/css/");
	}

	/** Removes the page, if it is shown. */
	public synchronized void unregister() {
		if(!mIsRegistered)
			return;
		mIsRegistered = false;

		mPages.unregisterAll();
		mPageMaker.removeNavigationCategory(MenuUnreadMark.MENU_NAME);
	}

	/** Shows that starting without the old data failed. The page may have been removed already. */
	public void showFailure() {
		mNoticeToadlet.mState.set(State.FAILED);
		register();
	}

	static class NoticeToadlet extends WebInterfaceToadlet {

		private final Freetalk mFreetalk;

		private final File mOldDatabase;

		private final Runnable mStartWithoutOldData;

		final AtomicReference<State> mState = new AtomicReference<State>(State.NOTICE);

		NoticeToadlet(Freetalk freetalk, NodeClientCore core, File oldDatabase, Runnable startWithoutOldData) {
			super(null, null, core, "");
			mFreetalk = freetalk;
			mOldDatabase = oldDatabase;
			mStartWithoutOldData = startWithoutOldData;
		}

		@Override WebPage makeWebPage(HTTPRequest request, ToadletContext context) {
			return new OldDatabasePage(mFreetalk, request, mOldDatabase, mState.get());
		}

		/** The form password was checked. The browser then GETs the page, which shows that Freetalk starts. */
		@Override void handlePOST(URI uri, HTTPRequest request, ToadletContext context) throws RedirectException {
			// Any other POST is a form of a page which the browser showed before Freetalk was updated
			if(request.isPartSet(OldDatabasePage.START_BUTTON) && mState.compareAndSet(State.NOTICE, State.STARTING))
				mStartWithoutOldData.run();
			throw new RedirectException(URI.create(Freetalk.PLUGIN_URI + "/"));
		}

		/** There are no unread messages yet. */
		@Override void onPageShown() { }

		@Override public boolean isEnabled(ToadletContext context) {
			return true;
		}
	}

}
