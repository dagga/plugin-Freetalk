/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import plugins.Freetalk.Configuration;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.l10n.NodeL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * Global and per identity Freetalk settings.
 * 
 * @author bback
 * @author xor (xor@freenetproject.org)
 */
public class SettingsPage extends WebPageImpl {

	private static final String NEWSREADER_HELP_ID = "Newsreader";

	/** The part of this page which tells what to enter in a newsreader. */
	static final String NEWSREADER_HELP_URI = Freetalk.PLUGIN_URI + "/Settings#" + NEWSREADER_HELP_ID;

    public SettingsPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
        super(myWebInterface, viewer, request, _baseL10n);
    }

    @Override public void make() throws RedirectException {
        if (mOwnIdentity == null) {
            throw new RedirectException(logIn);
        }
        
        makeBreadcrumbs();
        
        if (mRequest.isPartSet("submit") && mRequest.getMethod().equals("POST")) {
            
            boolean enableNntpServer = mRequest.getPartAsStringFailsafe("EnableNntpServer", 4).equals("true");
            String nntpServerBindTo = mRequest.getPartAsStringFailsafe("nntpServerBindTo", 1024);
			if ("127.0.0.1".equals(nntpServerBindTo)) {
				nntpServerBindTo = null;
			}
			String nntpServerAllowedHosts = mRequest.getPartAsStringFailsafe("nntpServerAllowedHosts", 1024);
			if ("127.0.0.1".equals(nntpServerAllowedHosts)) {
				nntpServerAllowedHosts = null;
			}
			int nntpServerPort = mFreetalk.getConfig().getInt(Configuration.NNTP_SERVER_PORT);
			try {
				final int port = Integer.parseInt(mRequest.getPartAsStringFailsafe("nntpServerPort", 5).trim());
				if (port >= 1 && port <= 65535) {
					nntpServerPort = port;
				}
			} catch (NumberFormatException e) {
				// Keep the current port.
			}
            synchronized (mFreetalk.getConfig()) {
                mFreetalk.getConfig().set(Configuration.NNTP_SERVER_ENABLED, enableNntpServer);
                mFreetalk.getConfig().set(Configuration.NNTP_SERVER_BINDTO, nntpServerBindTo);
                mFreetalk.getConfig().set(Configuration.NNTP_SERVER_ALLOWED_HOSTS, nntpServerAllowedHosts);
                mFreetalk.getConfig().set(Configuration.NNTP_SERVER_PORT, nntpServerPort);
                mFreetalk.getConfig().storeAndCommit();
            }
            
            boolean autoSubscribeToNewBoards = mRequest.getPartAsStringFailsafe("AutoSubscribeToNewBoards", 4).equals("true");
            
            boolean autoSubscribeToNNTPBoards = mRequest.getPartAsStringFailsafe("AutoSubscribeToNNTPBoards", 4).equals("true");
            
            boolean allowImageDisplay = mRequest.getPartAsStringFailsafe("DisplayImages", 4).equals("true");
            
            WoTIdentityManager identityManager = (WoTIdentityManager)mFreetalk.getIdentityManager();
            
            synchronized(identityManager) {
            	try {
            		// Ensure that the identity still exists.
	            	WoTOwnIdentity identity = identityManager.getOwnIdentity(mOwnIdentity.getID());
	            	
	            	synchronized (identity) {
	            		identity.setAutoSubscribeToNewboards(autoSubscribeToNewBoards);
	            		identity.setNntpAutoSubscribeBoards(autoSubscribeToNNTPBoards);
	            		identity.setWantsImageDisplay(allowImageDisplay);
	            		identity.storeAndCommit();
	            	}
            	} catch(Exception e) {
            		new ErrorPage(mWebInterface, mOwnIdentity, mRequest, "Setting own identity options failed", e,
            				l10n()).addToPage(mContentNode);
            	}
            }
            
            HTMLNode aBox = addContentBox(l10n().getString("SettingsPage.SettingsSaved.Header"));
            aBox.addChild("p", l10n().getString("SettingsPage.SettingsSaved.Text"));
        }

        HTMLNode settingsBox = addContentBox(l10n().getString("SettingsPage.SettingsBox.Header"));
        HTMLNode formNode = addFormChild(settingsBox, Freetalk.PLUGIN_URI + "/Settings", "Settings");

        makeOwnSettingsBox(formNode);
        makeGlobalSettingsBox(formNode);
        
        formNode.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "submit", l10n().getString("SettingsPage.SaveButton")});
        makeNewsreaderBox();
    }

	private void makeNewsreaderBox() {
		final Configuration config = mFreetalk.getConfig();
		addNewsreaderHelp(addContentBox(l10n().getString("SettingsPage.Newsreader.Header")), config.getBoolean(Configuration.NNTP_SERVER_ENABLED),
			config.getInt(Configuration.NNTP_SERVER_PORT), mOwnIdentity.getNickname(), mOwnIdentity.getFreetalkAddress(), l10n());
	}

	/** Adds what the user has to enter in a newsreader. */
	static void addNewsreaderHelp(HTMLNode parent, boolean serverEnabled, int port, String nickname, String address, BaseL10n l10n) {
		parent.addChild("p", "id", NEWSREADER_HELP_ID, l10n.getString("SettingsPage.Newsreader.Text"));
		if(!serverEnabled)
			parent.addChild("p", l10n.getString("SettingsPage.Newsreader.Disabled"));
		final HTMLNode list = parent.addChild("ul", "class", "newsreader-help");
		list.addChild("li", l10n.getString("SettingsPage.Newsreader.Server", "port", Integer.toString(port)));
		l10n.addL10nSubstitution(list.addChild("li"), "SettingsPage.Newsreader.Name", new String[] { "nickname" },
			new HTMLNode[] { new HTMLNode("code", nickname) });
		l10n.addL10nSubstitution(list.addChild("li"), "SettingsPage.Newsreader.Address", new String[] { "address" },
			new HTMLNode[] { new HTMLNode("code", address) });
		list.addChild("li", l10n.getString("SettingsPage.Newsreader.Thunderbird"));
	}

    private final void makeOwnSettingsBox(HTMLNode formNode) {

        addSectionHeading(formNode, l10n().getString("SettingsPage.UserSettings.Header"));
        
        HTMLNode list = formNode.addChild("ul", "class", "config");
        HTMLNode item = list.addChild("li");
        
        /* *** Auto-subscribe to new boards ********************************************* */

        addShortDescription(item, booleanDefaultString(false), l10n().getString("SettingsPage.UserSettings.AutoSubscribeToNewBoards.Short"), "AutoSubscribeToNewBoards");
        
        item.addChild("span", "class", "config").addChild(addBooleanComboBox(mOwnIdentity.wantsAutoSubscribeToNewBoards(), "AutoSubscribeToNewBoards", false));
        
        item.addChild("span", "class", "configlongdesc").addChild("#", l10n().getString("SettingsPage.UserSettings.AutoSubscribeToNewBoards.Long"));
        
        /* *** NNTP - auto-subscribe to boards ********************************************* */
        
        item = list.addChild("li");
        
        addShortDescription(item, booleanDefaultString(false), l10n().getString("SettingsPage.UserSettings.NNTPAutoSubscribeBoards.Short"), "AutoSubscribeToNNTPBoards");
        
        item.addChild("span", "class", "config").addChild(addBooleanComboBox(mOwnIdentity.nntpAutoSubscribeBoards(), "AutoSubscribeToNNTPBoards", false));
        
        item.addChild("span", "class", "configlongdesc").addChild("#", l10n().getString("SettingsPage.UserSettings.NNTPAutoSubscribeBoards.Long"));
        
        /* *** Image display ********************************************* */
        
        item = list.addChild("li");
        
        addShortDescription(item, booleanDefaultString(false), l10n().getString("SettingsPage.UserSettings.AllowImageDisplay.Short"), "DisplayImages");
        
        item.addChild("span", "class", "config").addChild(addBooleanComboBox(mOwnIdentity.wantsImageDisplay(), "DisplayImages", false));
        
        item.addChild("span", "class", "configlongdesc").addChild("#", l10n().getString("SettingsPage.UserSettings.AllowImageDisplay.Long"));
    }

    private final void makeGlobalSettingsBox(HTMLNode formNode) {

        addSectionHeading(formNode, l10n().getString("SettingsPage.GlobalSettings.Header"));
        
        HTMLNode list = formNode.addChild("ul", "class", "config");
        HTMLNode item = list.addChild("li");
        
        /* *** NNTP Server enabled ********************************************* */
        
        addShortDescription(item, booleanDefaultString(true), l10n().getString("SettingsPage.GlobalSettings.NNTPEnableServer.Short"), "EnableNntpServer");
        
        item.addChild("span", "class", "config").addChild(addBooleanComboBox(mFreetalk.getConfig().getBoolean(Configuration.NNTP_SERVER_ENABLED), "EnableNntpServer", false));
        
        item.addChild("span", "class", "configlongdesc").addChild("#", l10n().getString("SettingsPage.GlobalSettings.NNTPEnableServer.Long"));

		item = list.addChild("li");
		addShortDescription(item, defaultString("127.0.0.1"), l10n().getString("SettingsPage.GlobalSettings.NNTPBindTo.Short"), "nntpServerBindTo");
		String currentValue = mFreetalk.getConfig().getString(Configuration.NNTP_SERVER_BINDTO);
		if (currentValue == null) {
			currentValue = "127.0.0.1";
		}
		item.addChild("span", "class", "config").addChild("input", new String[] { "type", "name", "id", "value" },
			new String[] { "text", "nntpServerBindTo", "nntpServerBindTo", currentValue });
		item.addChild("span", "class", "configlongdesc", l10n().getString("SettingsPage.GlobalSettings.NNTPBindTo.Long"));

		item = list.addChild("li");
		addShortDescription(item, defaultString("127.0.0.1"), l10n().getString("SettingsPage.GlobalSettings.NNTPAllowedHosts.Short"), "nntpServerAllowedHosts");
		String allowedHosts = mFreetalk.getConfig().getString(Configuration.NNTP_SERVER_ALLOWED_HOSTS);
		if (allowedHosts == null) {
			allowedHosts = "127.0.0.1";
		}
		item.addChild("span", "class", "config").addChild("input", new String[] { "type", "name", "id", "value" },
			new String[] { "text", "nntpServerAllowedHosts", "nntpServerAllowedHosts", allowedHosts });
		item.addChild("span", "class", "configlongdesc", l10n().getString("SettingsPage.GlobalSettings.NNTPAllowedHosts.Long"));

		item = list.addChild("li");
		addShortDescription(item, defaultString("1199"), l10n().getString("SettingsPage.GlobalSettings.NNTPPort.Short"), "nntpServerPort");
		item.addChild("span", "class", "config").addChild("input", new String[] { "type", "name", "id", "value" },
			new String[] { "text", "nntpServerPort", "nntpServerPort", Integer.toString(mFreetalk.getConfig().getInt(Configuration.NNTP_SERVER_PORT)) });
		item.addChild("span", "class", "configlongdesc", l10n().getString("SettingsPage.GlobalSettings.NNTPPort.Long"));
    }

	/**
	 * Adds the title of a section of the settings, styled like on the configuration pages of the node (div.configprefix). It is a
	 * heading for screen readers, of level 3 in the box of the settings, whose header is a heading of level 2: A div, because the themes
	 * of FProxy style div.configprefix.
	 */
	static HTMLNode addSectionHeading(HTMLNode formNode, String title) {
		return formNode.addChild("div", new String[] { "class", "role", "aria-level" }, new String[] { "configprefix", "heading", "3" }, title);
	}

	/**
	 * Adds the short description of a setting, as on the configuration pages of the node. It is the label of the form control with the
	 * given ID, whose ID is its name: A click on it focuses the control, and a screen reader reads it with the control.
	 *
	 * @param defaultValue Shown when the mouse is over the description.
	 */
	static HTMLNode addShortDescription(HTMLNode item, String defaultValue, String description, String controlID) {
		final HTMLNode span = item.addChild("span", new String[] { "class", "title" }, new String[] { "configshortdesc", defaultValue });
		span.addChild("label", "for", controlID, description);
		return span;
	}

	private String booleanDefaultString(boolean value) {
		return defaultString(value ? nodesL10n("true") : nodesL10n("false"));
	}

	private String defaultString(String value) {
		return NodeL10n.getBase().getString("ConfigToadlet.defaultIs", "default", value);
	}

    private static final String nodesL10n(String string) {
        return NodeL10n.getBase().getString("ConfigToadlet." + string);
    }

    private HTMLNode addBooleanComboBox(boolean value, String name, boolean disabled) {
        HTMLNode result;
        if (disabled)
            result = new HTMLNode("select",
                    new String[] { "name", "id", "disabled" },
                    new String[] { name, name, "disabled" });
        else
            result = new HTMLNode("select", new String[] { "name", "id" }, new String[] { name, name });

        if (value) {
            result.addChild("option", new String[] { "value", "selected" }, new String[] { "true", "selected" }, nodesL10n("true"));
            result.addChild("option", "value", "false", nodesL10n("false"));
        } else {
            result.addChild("option", "value", "true", nodesL10n("true"));
            result.addChild("option", new String[] { "value", "selected" }, new String[] { "false", "selected" }, nodesL10n("false"));
        }
        
        return result;
    }
    
    private void makeBreadcrumbs() {
        BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
        BoardsPage.addBreadcrumb(trail);
        SettingsPage.addBreadcrumb(trail);
        mContentNode.addChild(trail.getHTMLNode());
    }

    public static void addBreadcrumb(BreadcrumbTrail trail) {
        trail.addBreadcrumbInfo(trail.getL10n().getString("Breadcrumb.Settings"), Freetalk.PLUGIN_URI + "/Settings");
    }
}
