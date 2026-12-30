/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageSearch;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTIdentityManager.IntroductionPuzzle;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchTaskException;
import freenet.client.HighLevelSimpleClient;
import freenet.client.filter.ContentFilter;
import freenet.client.filter.ContentFilter.FilterStatus;
import freenet.clients.http.PageMaker;
import freenet.clients.http.RedirectException;
import freenet.clients.http.SessionManager;
import freenet.clients.http.SessionManager.Session;
import freenet.clients.http.Toadlet;
import freenet.clients.http.ToadletContext;
import freenet.clients.http.ToadletContextClosedException;
import freenet.l10n.BaseL10n;
import freenet.node.NodeClientCore;
import freenet.support.Logger;
import freenet.support.api.Bucket;
import freenet.support.api.HTTPRequest;
import freenet.support.io.BucketTools;
import freenet.support.io.Closer;


/**
 * @author xor (xor@freenetproject.org)
 * @author saces
 * @author bback
 */
public final class WebInterface {
	
	private final Freetalk mFreetalk;
	
	private final PageMaker mPageMaker;
	private final RegisteredPages mPages;
	
	private final SessionManager mSessionManager;
	
	private final MenuUnreadMark mMenuUnreadMark;

	/** Of all users. */
	private final SearchQueue<MessageSearch.Result> mSearchQueue = new SearchQueue<MessageSearch.Result>(SearchPage.MAX_WAITING_TIME);

	/**
	 * The IDs of the own identities of WoT which the user asked to use with Freetalk on the log-in page, until Freetalk imported them,
	 * see {@link #isEnablingFreetalk(String)}.
	 */
	private final Set<String> mEnablingFreetalk = ConcurrentHashMap.newKeySet();
	
	// Visible
	private final WebInterfaceToadlet homeToadlet;
	private final WebInterfaceToadlet subscribedBoardsToadlet;
	private final WebInterfaceToadlet selectBoardsToadlet;
	private final WebInterfaceToadlet searchToadlet;
	private final WebInterfaceToadlet outboxToadlet;
	private final WebInterfaceToadlet identitiesToadlet;
	private final WebInterfaceToadlet settingsToadlet;
	private final WebInterfaceToadlet statisticsToadlet;
	private final WebInterfaceToadlet logOutToadlet;
	
	// Invisible
	private final WebInterfaceToadlet logInToadlet;
	private final WebInterfaceToadlet createIdentityToadlet;
	private final WebInterfaceToadlet newThreadToadlet;
	private final WebInterfaceToadlet showBoardToadlet;
	private final WebInterfaceToadlet showThreadToadlet;
	private final WebInterfaceToadlet showNotFetchedMessagesToadlet;
	private final WebInterfaceToadlet newReplyToadlet;
	private final WebInterfaceToadlet newBoardToadlet;
	private final WebInterfaceToadlet deleteEmptyBoardsToadlet;
	private final WebInterfaceToadlet changeTrustToadlet;
	private final WebInterfaceToadlet getPuzzleToadlet;
	private final WebInterfaceToadlet introduceIdentityToadlet;
	private final WebInterfaceToadlet cssToadlet;

	/**
	 * Forward current l10n data.
	 * 
	 * @return current l10n data
	 */
	public BaseL10n l10n() {
	    return mFreetalk.getBaseL10n();
	}
	
	class HomeWebInterfaceToadlet extends WebInterfaceToadlet {

		protected HomeWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			
			if(!mSessionManager.sessionExists(context))
				throw new RedirectException(logIn);
			
			return new BoardsPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}

		@Override
		public boolean isEnabled(ToadletContext ctx) {
			// Do not call super.isEnabled(): The HomeWebInterfaceToadlet should be visible even when WoT is not loaded.
			return mSessionManager.sessionExists(ctx);
		}

	}
	
	/** The list of the boards was a page of its own. Bookmarks of it lead to the start page, which shows the same list. */
	class SubscribedBoardsWebInterfaceToadlet extends WebInterfaceToadlet {

		protected SubscribedBoardsWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			throw new RedirectException(URI.create(Freetalk.PLUGIN_URI + "/"));
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
		
	}
	
	class SelectBoardsWebInterfaceToadlet extends WebInterfaceToadlet {

		protected SelectBoardsWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			return new SelectBoardsPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
		
	}
	
	class SearchWebInterfaceToadlet extends WebInterfaceToadlet {

		protected SearchWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			return new SearchPage(webInterface, getLoggedInOwnIdentity(context), req);
		}

		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}

	}

	class OutboxWebInterfaceToadlet extends WebInterfaceToadlet {

		protected OutboxWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			
			return new OutboxPage(webInterface, getLoggedInOwnIdentity(context), req);
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
		
	}
	
	class IdentitiesWebInterfaceToadlet extends WebInterfaceToadlet {

		protected IdentitiesWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			return new IdentityEditor(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class SettingsWebInterfaceToadlet extends WebInterfaceToadlet {
	    
	    protected SettingsWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
	        super(client, wi, core, pageTitle);
	    }
	    
	    @Override
	    WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
	        if(!mFreetalk.wotConnected())
	            return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
	        return new SettingsPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
	    }
	    
	    @Override
	    public boolean isEnabled(ToadletContext ctx) {
	        return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
	    }
	}
	
	// TODO: Show in advanced mode only
	final class StatisticsToadlet extends WebInterfaceToadlet {
	    
	    protected StatisticsToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
	        super(client, wi, core, pageTitle);
	    }
	    
	    @Override
	    WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
	        return new StatisticsPage(webInterface, getLoggedInOwnIdentity(context), req);
	    }
	    
	    @Override
	    public boolean isEnabled(ToadletContext ctx) {
	        return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
	    }
	    
	}
	
	
	protected final URI logIn;
	
	class LogOutWebInterfaceToadlet extends WebInterfaceToadlet {

		protected LogOutWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			// TODO: Secure log out against malicious links (by using POST with form password instead of GET)
			// At the moment it is just a link and unsecured i.e. no form password check etc.
			mSessionManager.deleteSession(context);
			throw new RedirectException(logIn);
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			// Do not call super.isEnabled(): The LogOutWebInterfaceToadlet should be enabled when the WoT-plugin is not present.
			return mSessionManager.sessionExists(ctx);
		}
	}
	
	public class LogInWebInterfaceToadlet extends WebInterfaceToadlet {

		protected LogInWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		/** Log an user in from a POST and redirect to the BoardsPage */
		@Override void handlePOST(URI uri, HTTPRequest request, ToadletContext ctx)
				throws ToadletContextClosedException, IOException, RedirectException {
			if(request.isPartSet("EnableFreetalkOwnIdentityID")) {
				enableFreetalk(request.getPartAsStringFailsafe("EnableFreetalkOwnIdentityID", 64));
				throw new RedirectException(logIn); // Shows that it is being imported
			}

			try {
				OwnIdentity ownIdentity = mFreetalk.getIdentityManager().getOwnIdentity(request.getPartAsString("OwnIdentityID", 64));
				mSessionManager.createSession(ownIdentity.getID(), ctx);
			} catch(NoSuchIdentityException e) {
				throw new RedirectException(logIn);
			}

			writeTemporaryRedirect(ctx, "Login successful, redirecting to home page", Freetalk.PLUGIN_URI + "/");
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			// Also if WoT is not connected: The page tells whether Freetalk waits for it or whether it is not loaded, see
			// LogInPage.addWoTStatusBoxIfNotAnswered()
			return new LogInPage(webInterface , req, l10n());
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			// Do not call super.isEnabled(): The LogInWebInterfaceToadlet should be enabled when the WoT-plugin is not present.
			return !mSessionManager.sessionExists(ctx);
		}
	}

	public class ChangeTrustWebInterfaceToadlet extends WebInterfaceToadlet {

		protected ChangeTrustWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		/** Does not wait for WoT, see {@link WoTMessageManager#rateMessage(WoTOwnIdentity, WoTMessage, byte)}. */
		@Override void handlePOST(URI uri, HTTPRequest request, ToadletContext context)
				throws ToadletContextClosedException, IOException, RedirectException {
	
			WebPage errorPage = null;
			
			final String boardName = request.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH); 
			final String threadID = request.getPartAsStringFailsafe("ThreadID", 128);
			final String messageID = request.getPartAsStringFailsafe("MessageID", 128);
			
			try {
				WoTMessageManager messageManager = mFreetalk.getMessageManager();
	
				// No lock: The message manager takes its locks. It does not wait for WoT: It sends the trust change in the background,
				// and if it does not know the current trust, it fetches it in the background and throws. It throws if the identity or
				// message was deleted meanwhile.
				final WoTOwnIdentity own = (WoTOwnIdentity)webInterface.getLoggedInOwnIdentity(context);
				boolean removeRating = request.getPartAsStringFailsafe("RemoveRating", 16).equals("true");
				
				try {
					WoTMessage message = (WoTMessage)messageManager.get(messageID);
					if(removeRating)
						messageManager.deleteMessageRatingAndRevertEffect(messageManager.getMessageRating(own, message));
					else
						messageManager.rateMessage(own, message, Byte.parseByte(request.getPartAsStringFailsafe("TrustChange", 5)));
				} catch (NoSuchMessageException e) {
					errorPage = new ErrorPage(webInterface, own, request, "Rating the message failed", e, l10n());
				}
			} catch(Exception e) {
				errorPage = new ErrorPage(webInterface, webInterface.getLoggedInOwnIdentity(context), request,
						"Rating the message failed",  e, l10n()); // TODO: l10n
			}
			
			// TODO: The current WebPageImpl does not support adding one page to another page outside of make() !
			if(errorPage != null) {
				writeHTMLReply(context, 200, "OK", errorPage.toHTML(context));
			} else {
				writeTemporaryRedirect(context, "The rating was stored, it will be sent to the Web of Trust. Redirecting to the original message.", // TODO: l10n
					ThreadPage.getURI(boardName, threadID, messageID).toString());
			}
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return homeToadlet;
		}

		@Override WebPage makeWebPage(HTTPRequest httpRequest, ToadletContext context) throws RedirectException {
			// Only POST is used. A GET, e.g. by typing the URI, is redirected to the home page.
			throw new RedirectException(URI.create(Freetalk.PLUGIN_URI + "/"));
		}
	}
	
	class CreateIdentityWebInterfaceToadlet extends WebInterfaceToadlet {

		protected CreateIdentityWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) {
			// Also if WoT is not connected: The wizard tells that it waits for WoT, see LogInPage.addWoTStatusBoxIfNotAnswered()
			return new CreateIdentityWizard(webInterface, req, l10n());
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return identitiesToadlet;
		}
	}
	
	class NewThreadWebInterfaceToadlet extends WebInterfaceToadlet {

		protected NewThreadWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());

			redirectHomeWithoutBoard(req);
			try {
				return new NewThreadPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
			} catch (NoSuchBoardException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown board "+req.getParam("name"), e, l10n());
			}
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return subscribedBoardsToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class ShowBoardWebInterfaceToadlet extends WebInterfaceToadlet {

		protected ShowBoardWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());

			try {
				return new BoardPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
			} catch (NoSuchBoardException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown board "+req.getParam("name"), e, l10n());
				
			}
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return subscribedBoardsToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class ShowThreadWebInterfaceToadlet extends WebInterfaceToadlet {

		protected ShowThreadWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());

			try {
				return new ThreadPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
			} catch (NoSuchBoardException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown board "+req.getParam("name"), e, l10n());
			} catch (NoSuchMessageException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown message "+req.getParam("id"), e, l10n());
			}
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return subscribedBoardsToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class ShowNotFetchedMessagesWebInterfaceToadlet extends WebInterfaceToadlet {

		protected ShowNotFetchedMessagesWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());

			try {
				return new NotFetchedMessagesPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
			} catch (NoSuchBoardException e) {
				// TODO: l10n
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown board "+req.getParam("name"), e, l10n());
			}
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class NewReplyWebInterfaceToadlet extends WebInterfaceToadlet {

		protected NewReplyWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());

			redirectHomeWithoutBoard(req);
			try {
				return new NewReplyPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
			} catch (NoSuchBoardException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown board "+req.getParam("name"), e, l10n());
			} catch (NoSuchMessageException e) {
				return new ErrorPage(webInterface, getLoggedInOwnIdentity(context), req, "Unknown message "+req.getParam("id"), e, l10n());
			}
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return subscribedBoardsToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	class NewBoardWebInterfaceToadlet extends WebInterfaceToadlet {

		protected NewBoardWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			return new NewBoardPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return subscribedBoardsToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	
	private final class DeleteEmptyBoardsToadlet extends WebInterfaceToadlet {
		
		protected DeleteEmptyBoardsToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			return new DeleteEmptyBoardsPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && !mSessionManager.sessionExists(ctx);
		}

	}
	
	public class GetPuzzleWebInterfaceToadlet extends WebInterfaceToadlet {

		protected GetPuzzleWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		/**
		 * Sends a puzzle which the introduction page got, see {@link WoTIdentityManager#getIntroductionPuzzle(String)}. Does not wait
		 * for WoT.
		 */
		@Override public void handleMethodGET(URI uri, HTTPRequest req, ToadletContext ctx)
				throws ToadletContextClosedException, IOException {
			
			// ATTENTION: The same code is used in WoT's WebInterface.java. Please synchronize any changes which happen there.
			
		    if(!ctx.checkFullAccess(this))
		        return;
			
			WoTIdentityManager identityManager = (WoTIdentityManager)mFreetalk.getIdentityManager();
			
			ByteArrayInputStream puzzleInputStream = null;
			ByteArrayOutputStream puzzleOutputStream = null;
			Bucket puzzleDataBucket = null;
			FilterStatus filterStatus = null;
			try {
				IntroductionPuzzle puzzle = identityManager.getIntroductionPuzzle(req.getParam("PuzzleID"));
				if(puzzle == null)
					throw new Exception("The puzzle is not known anymore, please reload the page.");
				
				// TODO: Store the list of allowed mime types in a constant. Also consider that we might have introduction puzzles with "Type=Audio" in the future.
				if(!puzzle.MimeType.equalsIgnoreCase("image/jpeg") &&
				  	!puzzle.MimeType.equalsIgnoreCase("image/gif") && 
				  	!puzzle.MimeType.equalsIgnoreCase("image/png")) {
					
					throw new Exception("Mime type '" + puzzle.MimeType + "' not allowed for introduction puzzles.");
				}

				puzzleInputStream = new ByteArrayInputStream(puzzle.Data);
				puzzleOutputStream = new ByteArrayOutputStream();
				filterStatus = ContentFilter.filter(puzzleInputStream, puzzleOutputStream, puzzle.MimeType, uri, null, null, null);
				puzzleDataBucket = BucketTools.makeImmutableBucket(core.tempBucketFactory, puzzleOutputStream.toByteArray());
				writeReply(ctx, 200, filterStatus.mimeType, "OK", puzzleDataBucket);
			}
			catch(Exception e) {
				sendErrorPage(ctx, 404, "Introduction puzzle not available", e.getMessage());
				Logger.error(this, "GetPuzzle failed", e);
			}
			finally {
				Closer.close(puzzleInputStream);
				Closer.close(puzzleOutputStream);
				// Closer.close(puzzleDataBucket); // We do not have to do that, writeReply() does it for us
			}
		}
		
		@Override WebPage makeWebPage(HTTPRequest req, ToadletContext context)
				throws RedirectException {
			
			// not expected to make it here
			return new BoardsPage(webInterface, getLoggedInOwnIdentity(context), req, l10n());
		}
	}
	
	class IntroduceIdentityWebInterfaceToadlet extends WebInterfaceToadlet {

		protected IntroduceIdentityWebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
			super(client, wi, core, pageTitle);
		}

		@Override
		WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
			if(!mFreetalk.wotConnected())
				return new WoTIsMissingPage(webInterface, req, mFreetalk.wotOutdated(), l10n());
			
			try {
				return new IntroduceIdentityPage(webInterface, (WoTOwnIdentity)webInterface.getLoggedInOwnIdentity(context), req, l10n());
			} catch(IllegalArgumentException e) {
				// The TaskID is missing or the task does not exist anymore, e.g. the URI was typed.
				if(!(e.getCause() instanceof NoSuchTaskException))
					throw e;
				throw new RedirectException(URI.create(Freetalk.PLUGIN_URI + "/"));
			}
		}
		
		@Override
		public Toadlet showAsToadlet() {
			return introduceIdentityToadlet;
		}
		
		@Override
		public boolean isEnabled(ToadletContext ctx) {
			return super.isEnabled(ctx) && mSessionManager.sessionExists(ctx);
		}
	}
	/**
	 * Web interface toadlet that delivers CSS files from the “css” path
	 * relative to this source file.
	 *
	 * @author <a href="mailto:bombe@pterodactylus.net">David ‘Bombe’ Roden</a>
	 */
	public static class CSSWebInterfaceToadlet extends WebInterfaceToadlet {

		/**
		 * Creates a new CSS web interface toadlet.
		 *
		 * @param highLevelSimpleClient
		 *            The high-level simple client
		 * @param webInterface
		 *            The web interface, null for {@link OldDatabaseNotice}
		 * @param nodeClientCore
		 *            The node client core
		 * @param pageTitle
		 *            The title of the page
		 */
		protected CSSWebInterfaceToadlet(HighLevelSimpleClient highLevelSimpleClient, WebInterface webInterface, NodeClientCore nodeClientCore, String pageTitle) {
			super(highLevelSimpleClient, webInterface, nodeClientCore, pageTitle);
		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		public void handleMethodGET(URI uri, HTTPRequest httpRequest, ToadletContext context) throws ToadletContextClosedException, IOException, RedirectException {
		    if(!context.checkFullAccess(this))
		        return;
			
			InputStream cssInputStream = null;
			ByteArrayOutputStream cssBufferOutputStream = null;
			byte[] cssBuffer = new byte[0];
			try {
				String cssFilename = uri.getPath();
				cssFilename = cssFilename.substring((Freetalk.PLUGIN_URI + "/css/").length());
				URL cssURL = getClass().getResource("/plugins/Freetalk/ui/web/css/" + cssFilename);
				if(cssURL == null) {
					sendErrorPage(context, 404, "Not found", "There is no stylesheet called " + cssFilename + ".");
					return;
				}
				URLConnection cssUrlConnection = cssURL.openConnection();
				cssUrlConnection.setUseCaches(false);
				cssInputStream = cssUrlConnection.getInputStream();
				if (cssInputStream != null) {
					// Not filtered by the ContentFilter of fred: It is for content from the network, this is a file of our JAR. And
					// the filter of fred 1507 removes "@media", ">" and "gap", so nothing was adapted to small screens.
					cssBufferOutputStream = new ByteArrayOutputStream();
					final byte[] buffer = new byte[4096];
					for(int read; (read = cssInputStream.read(buffer)) != -1; )
						cssBufferOutputStream.write(buffer, 0, read);
					cssBuffer = cssBufferOutputStream.toByteArray();
				}
				writeReply(context, 200, "text/css", "OK", cssBuffer, 0, cssBuffer.length);
			} finally {
				Closer.close(cssInputStream);
				Closer.close(cssBufferOutputStream);
			}
		}

		/**
		 * {@inheritDoc}
		 */
		@Override
		WebPage makeWebPage(HTTPRequest httpRequest, ToadletContext context) {
			/* will not be reached. */
			return null;
		}

	}

	/**
	 * Adds the Freetalk context to the own identity of WoT, for the user who chose to use it with Freetalk on the log-in page, see
	 * {@link WoTIdentityManager#enableFreetalk(String)}. Does not wait for WoT: {@link #isEnablingFreetalk(String)} tells the log-in page
	 * that it is being imported meanwhile.
	 */
	private void enableFreetalk(final String ownIdentityID) {
		if(!mEnablingFreetalk.add(ownIdentityID))
			return; // Clicked twice
		try {
			mFreetalk.getIdentityManager().enableFreetalk(ownIdentityID).whenComplete((v, failure) -> {
				if(failure != null)
					mEnablingFreetalk.remove(ownIdentityID); // Logged by the identity manager: offer it again
			});
		} catch(Exception e) {
			Logger.warning(this, "Cannot use the own identity " + ownIdentityID + " with Freetalk now", e);
			mEnablingFreetalk.remove(ownIdentityID);
		}
	}

	/**
	 * @return True if the user asked to use the own identity of WoT with Freetalk, see {@link #enableFreetalk(String)}, and Freetalk did
	 *     not import it yet.
	 */
	boolean isEnablingFreetalk(final String ownIdentityID) {
		if(!mEnablingFreetalk.contains(ownIdentityID))
			return false;
		try {
			mFreetalk.getIdentityManager().getOwnIdentity(ownIdentityID);
			mEnablingFreetalk.remove(ownIdentityID); // Imported
			return false;
		} catch(NoSuchIdentityException e) {
			return true;
		}
	}

	/**
	 * Gets the own identity of the session. Does not take the lock of the identity manager, which every page needs: a background task
	 * which holds it for long, for example the garbage collection of the identities, would block all pages.
	 */
	private OwnIdentity getLoggedInOwnIdentity(ToadletContext context) throws RedirectException {
		try {
			Session session = mSessionManager.useSession(context);
			
			if(session == null)
				throw new RedirectException(logIn);
			
			final OwnIdentity ownIdentity = mFreetalk.getIdentityManager().getOwnIdentityWithoutLock(session.getUserID());
			mMenuUnreadMark.setViewer(ownIdentity.getID());
			return ownIdentity;
		} catch(NoSuchIdentityException e) {
			Logger.warning(this, "Session is invalid, the own identity was deleted already.", e);
			mSessionManager.deleteSession(context);
			throw new RedirectException(logIn);
		}
	}
	

	public WebInterface(Freetalk myFreetalk) {
		try {
			logIn = new URI(Freetalk.PLUGIN_URI+"/LogIn");
		} catch (URISyntaxException e) {
			throw new Error(e);
		}
		
		mFreetalk = myFreetalk;
		mPageMaker = mFreetalk.getPluginRespirator().getPageMaker();

		mPages = new RegisteredPages(mFreetalk.getPluginRespirator().getToadletContainer());
		
		mSessionManager = mFreetalk.getPluginRespirator().getSessionManager(Freetalk.WEB_OF_TRUST_NAME);
		
		mMenuUnreadMark = new MenuUnreadMark(mFreetalk.getMessageManager(), mFreetalk.getConfig(),
			mFreetalk.getPluginRespirator().getNode().executor);
		mMenuUnreadMark.scheduleUpdate();
		
		mPageMaker.addNavigationCategory(Freetalk.PLUGIN_URI+"/", "WebInterface.DiscussionMenuName", "WebInterface.DiscussionMenuName.Tooltip", mFreetalk, 1);
		
		NodeClientCore clientCore = mFreetalk.getPluginRespirator().getNode().clientCore;
		
		// Visible pages
		homeToadlet = new HomeWebInterfaceToadlet(null, this, clientCore, "");
		logInToadlet = new LogInWebInterfaceToadlet(null, this, clientCore, "LogIn");
		subscribedBoardsToadlet = new SubscribedBoardsWebInterfaceToadlet(null, this, clientCore, "SubscribedBoards");
		selectBoardsToadlet = new SelectBoardsWebInterfaceToadlet(null, this, clientCore, "SelectBoards");
		searchToadlet = new SearchWebInterfaceToadlet(null, this, clientCore, "Search");
		outboxToadlet = new OutboxWebInterfaceToadlet(null, this, clientCore, "Outbox");
		identitiesToadlet = new IdentitiesWebInterfaceToadlet(null, this, clientCore, "identities");
		settingsToadlet = new SettingsWebInterfaceToadlet(null, this, clientCore, "Settings");
		statisticsToadlet = new StatisticsToadlet(null, this, clientCore, "Statistics");
		logOutToadlet = new LogOutWebInterfaceToadlet(null, this, clientCore, "LogOut");

		mPages.register(homeToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/", "WebInterface.DiscussionMenuItem.SubscribedBoards", "WebInterface.DiscussionMenuItem.SubscribedBoards.Tooltip");
		mPages.register(logInToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/LogIn", "WebInterface.DiscussionMenuItem.LogIn", "WebInterface.DiscussionMenuItem.LogIn.Tooltip");
		mPages.register(selectBoardsToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/SelectBoards", "WebInterface.DiscussionMenuItem.SelectBoards", "WebInterface.DiscussionMenuItem.SelectBoards.Tooltip");
		mPages.register(searchToadlet, "WebInterface.DiscussionMenuName", SearchPage.getURI(), "WebInterface.DiscussionMenuItem.Search", "WebInterface.DiscussionMenuItem.Search.Tooltip");
		mPages.register(outboxToadlet, "WebInterface.DiscussionMenuName", OutboxPage.getURI(), "WebInterface.DiscussionMenuItem.Outbox", "WebInterface.DiscussionMenuItem.Outbox.Tooltip");
		mPages.register(identitiesToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/identities", "WebInterface.DiscussionMenuItem.Identities", "WebInterface.DiscussionMenuItem.Identities.Tooltip");
		mPages.register(settingsToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/Settings", "WebInterface.DiscussionMenuItem.Settings", "WebInterface.DiscussionMenuItem.Settings.Tooltip");
		mPages.register(statisticsToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/Statistics", "WebInterface.DiscussionMenuItem.Statistics", "WebInterface.DiscussionMenuItem.Statistics.Tooltip");
		mPages.register(logOutToadlet, "WebInterface.DiscussionMenuName", Freetalk.PLUGIN_URI+"/LogOut", "WebInterface.DiscussionMenuItem.LogOut", "WebInterface.DiscussionMenuItem.LogOut.Tooltip");
		
		// Invisible pages
		createIdentityToadlet = new CreateIdentityWebInterfaceToadlet(null, this, clientCore, "CreateIdentity");
		newThreadToadlet = new NewThreadWebInterfaceToadlet(null, this, clientCore, "NewThread");
		showBoardToadlet = new ShowBoardWebInterfaceToadlet(null, this, clientCore, "showBoard");
		showThreadToadlet = new ShowThreadWebInterfaceToadlet(null, this, clientCore, "showThread");
		showNotFetchedMessagesToadlet = new ShowNotFetchedMessagesWebInterfaceToadlet(null, this, clientCore, "showNotFetchedMessages");
		newReplyToadlet = new NewReplyWebInterfaceToadlet(null, this, clientCore, "NewReply");
		newBoardToadlet = new NewBoardWebInterfaceToadlet(null, this, clientCore, "NewBoard");
		deleteEmptyBoardsToadlet = new DeleteEmptyBoardsToadlet(null, this, clientCore, "DeleteEmptyBoards");
		changeTrustToadlet = new ChangeTrustWebInterfaceToadlet(null, this, clientCore, "ChangeTrust");
		getPuzzleToadlet = new GetPuzzleWebInterfaceToadlet(null, this, clientCore, "GetPuzzle");
		introduceIdentityToadlet = new IntroduceIdentityWebInterfaceToadlet(null, this, clientCore, "IntroduceIdentity");
		cssToadlet = new CSSWebInterfaceToadlet(null, this, clientCore, "CSS");
		
		// FIXME: Why is LogInToadlet registered both as visible and invisible?
		mPages.register(logInToadlet, Freetalk.PLUGIN_URI + "/LogIn");
		mPages.register(subscribedBoardsToadlet, Freetalk.PLUGIN_URI + "/SubscribedBoards");
		mPages.register(createIdentityToadlet, Freetalk.PLUGIN_URI + "/CreateIdentity");
		mPages.register(newThreadToadlet, Freetalk.PLUGIN_URI + "/NewThread");
		mPages.register(showBoardToadlet, Freetalk.PLUGIN_URI + "/showBoard");
		mPages.register(showThreadToadlet, Freetalk.PLUGIN_URI + "/showThread");
		mPages.register(showNotFetchedMessagesToadlet, Freetalk.PLUGIN_URI + "/showNotFetchedMessages");
		mPages.register(newReplyToadlet, Freetalk.PLUGIN_URI + "/NewReply");
		mPages.register(newBoardToadlet, Freetalk.PLUGIN_URI + "/NewBoard");
		mPages.register(deleteEmptyBoardsToadlet, Freetalk.PLUGIN_URI + "/DeleteEmptyBoards");
		mPages.register(changeTrustToadlet, Freetalk.PLUGIN_URI + "/ChangeTrust");
		mPages.register(getPuzzleToadlet, Freetalk.PLUGIN_URI + "/GetPuzzle");
		mPages.register(introduceIdentityToadlet, Freetalk.PLUGIN_URI + "/IntroduceIdentity");
		mPages.register(cssToadlet, Freetalk.PLUGIN_URI + "/css/");
	}
	
	
	public final Freetalk getFreetalk() {
		return mFreetalk;
	}

	/** @return The translation of a text which the node shows, for example in its menu. See {@link MenuUnreadMark}. */
	public String getMenuString(String key) {
		return mMenuUnreadMark.getString(l10n(), key);
	}
	
	/** Must be called after each page of Freetalk, which may have marked messages as read. */
	void onPageShown() {
		mMenuUnreadMark.scheduleUpdate();
	}

	SearchQueue<MessageSearch.Result> getSearchQueue() {
		return mSearchQueue;
	}

	public final PageMaker getPageMaker() {
		return mPageMaker;
	}
	
	public void terminate() {
		mPages.unregisterAll();
		mPageMaker.removeNavigationCategory("WebInterface.DiscussionMenuName");
		mMenuUnreadMark.terminate();
	}
}
