package plugins.Freetalk.ui.web;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.WoT.WoTIdentityManager;
import freenet.client.HighLevelSimpleClient;
import freenet.clients.http.LinkEnabledCallback;
import freenet.clients.http.RedirectException;
import freenet.clients.http.Toadlet;
import freenet.clients.http.ToadletContext;
import freenet.clients.http.ToadletContextClosedException;
import freenet.node.NodeClientCore;
import freenet.support.HTMLEncoder;
import freenet.support.MultiValueTable;
import freenet.support.api.HTTPRequest;

public abstract class WebInterfaceToadlet extends Toadlet implements LinkEnabledCallback {
	
	final String pageTitle;
	/** Null for the toadlets of {@link OldDatabaseNotice}. */
	final WebInterface webInterface;
	final NodeClientCore core;

	protected WebInterfaceToadlet(HighLevelSimpleClient client, WebInterface wi, NodeClientCore core, String pageTitle) {
		super(client);
		this.pageTitle = pageTitle;
		this.webInterface = wi;
		this.core = core;
	}

	/** The password in all forms of the node, which protects it from forms on other web sites. Tests replace it. */
	String getFormPassword() {
		return core.formPassword;
	}

	abstract WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException;
	
	@Override
	public String path() {
		return Freetalk.PLUGIN_URI + "/" + pageTitle;
	}

	@Override public void handleMethodGET(URI uri, HTTPRequest req, ToadletContext ctx)
			throws ToadletContextClosedException, IOException, RedirectException {
	    if(!ctx.checkFullAccess(this))
	        return;
		
		String ret;
		WoTIdentityManager.useWebInterfaceTimeoutInThisThread();
		try {
			WebPage page = makeWebPage(req, ctx);
			ret = page.toHTML(ctx);
		} finally {
			WoTIdentityManager.useNormalTimeoutInThisThread();
		}
		onPageShown();
		writeHTMLReply(ctx, 200, "OK", ret);
	}
	
	/**
	 * Checks the form password, then handles the POST with {@link #handlePOST(URI, HTTPRequest, ToadletContext)}.
	 *
	 * Never throws {@link RedirectException}: fred handles it by calling the toadlet of the new URI again, with the same method and
	 * the same POST data, without limit. A POST which redirects to the log-in page, e.g. because the session expired, then the POST
	 * to the log-in page, which does not name a known own identity and redirects to it again, made a thread of fred loop forever at
	 * full CPU, parsing and freeing the POST data at each turn. This replies with an HTTP redirect instead: the browser GETs the new
	 * URI.
	 */
	public final void handleMethodPOST(URI uri, HTTPRequest request, ToadletContext ctx)
			throws ToadletContextClosedException, IOException {
		if(!ctx.checkFullAccess(this))
			return;
		
		String pass = request.getPartAsStringFailsafe("formPassword", 32);
		if ((pass.length() == 0) || !pass.equals(getFormPassword())) {
			writeHTMLReply(ctx, 403, "Forbidden", "Invalid form password.");
			return;
		}
		
		try {
			handlePOST(uri, request, ctx);
		} catch(RedirectException e) {
			writeSeeOther(ctx, e.getTarget());
		}
	}
	
	/**
	 * Handles a POST whose form password was checked, see {@link #handleMethodPOST(URI, HTTPRequest, ToadletContext)}. Shows the
	 * page of {@link #makeWebPage(HTTPRequest, ToadletContext)} by default.
	 */
	void handlePOST(URI uri, HTTPRequest request, ToadletContext ctx)
			throws ToadletContextClosedException, IOException, RedirectException {
		String ret;
		WoTIdentityManager.useWebInterfaceTimeoutInThisThread();
		try {
			WebPage page = makeWebPage(request, ctx);
			ret = page.toHTML(ctx);
		} finally {
			WoTIdentityManager.useNormalTimeoutInThisThread();
		}
		onPageShown();
		writeHTMLReply(ctx, 200, "OK", ret);
	}
	
	/**
	 * For the pages which are only reached by the button of another page, which POSTs the name of the board. If the browser GETs them,
	 * e.g. because the user confirmed the address in the address bar, there is no board: This is not an error, so show the start page,
	 * which lists the boards.
	 */
	static void redirectHomeWithoutBoard(HTTPRequest request) throws RedirectException {
		if(request.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH).isEmpty())
			throw new RedirectException(URI.create(Freetalk.PLUGIN_URI + "/"));
	}
	
	/** Called after a page was shown, which may have marked messages as read. */
	void onPageShown() {
		webInterface.onPageShown();
	}
	
	/** Replies to a POST with "303 See Other": the browser GETs the given URI and does not send the form again. */
	static void writeSeeOther(ToadletContext ctx, URI location) throws ToadletContextClosedException, IOException {
		final String target = location.toASCIIString();
		final byte[] page = ("<html><head><title>See Other</title></head><body><a href=\"" + HTMLEncoder.encode(target) + "\">"
			+ HTMLEncoder.encode(target) + "</a></body></html>").getBytes(StandardCharsets.UTF_8);
		ctx.sendReplyHeaders(303, "See Other", MultiValueTable.from("Location", target), "text/html; charset=UTF-8", page.length);
		ctx.writeData(page, 0, page.length);
	}

	public String getURI() {
		return Freetalk.PLUGIN_URI + "/" + pageTitle;
	}

	@Override public boolean isEnabled(ToadletContext ctx) {
		return webInterface.getFreetalk().wotConnected();
	}
	
}
