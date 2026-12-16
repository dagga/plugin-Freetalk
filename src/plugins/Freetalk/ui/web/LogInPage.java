/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTOwnIdentities;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import freenet.clients.http.InfoboxNode;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * The log-in page. It never offers to create an identity before WoT has told which own identities the user has: Right after Freetalk
 * or WoT started, while WoT is loading or busy, or after the database of WoT was replaced, the database of Freetalk can lack the
 * user's identity, and a user who followed the wizard would create a second identity instead of getting back the existing one.
 * So the page shows, see {@link #getState(boolean, boolean, WoTOwnIdentities)}:
 * - while WoT is not loaded, that Freetalk needs it, with a link to the plugins page of the node;
 * - while it is starting, or until it answered the first poll of Freetalk, only that Freetalk waits for it;
 * - then the own identities, see {@link OwnIdentityLists}: the ones of Freetalk to log in, then the other own identities of WoT, with
 *   a button to use them with Freetalk, and the creation of an identity as a secondary choice; the creation wizard first only if WoT
 *   has no own identity at all.
 * The page reloads itself while it waits.
 */
public final class LogInPage extends WebPageImpl {

	/** How often the page reloads itself while it waits for WoT, in seconds. */
	static final int REFRESH_SECONDS = 10;

	/** What the page shows. */
	enum State {
		/** WoT is not loaded, and the node does not start it: maybe it is not installed. */
		WOT_NOT_LOADED,
		/** WoT is starting, or it has not answered the first poll of Freetalk yet. */
		WAITING_FOR_WOT,
		/** WoT told which own identities the user has. */
		WOT_ANSWERED
	}

	public LogInPage(WebInterface myWebInterface, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, null, request, _baseL10n);
	}

	/**
	 * @param wotConnected Whether Freetalk is connected to WoT, see {@link Freetalk#wotConnected()}.
	 * @param wotLoadedOrStarting Whether the node has loaded WoT or is starting it, see {@link Freetalk#isWoTLoadedOrStarting()}.
	 * @param wotOwnIdentities See {@link WoTIdentityManager#getWoTOwnIdentities()}: null if WoT has not answered yet.
	 */
	static State getState(final boolean wotConnected, final boolean wotLoadedOrStarting, final WoTOwnIdentities wotOwnIdentities) {
		if(!wotConnected)
			return wotLoadedOrStarting ? State.WAITING_FOR_WOT : State.WOT_NOT_LOADED;
		return wotOwnIdentities == null ? State.WAITING_FOR_WOT : State.WOT_ANSWERED;
	}

	/** The own identities of WoT which Freetalk has not imported, sorted by what the page offers for them. */
	static final class OwnIdentityLists {
		/** WoT does not know their nickname yet, e.g. it restores them from the network: Freetalk imports them once it does. */
		final List<WoTOwnIdentities.Entry> restoring = new ArrayList<WoTOwnIdentities.Entry>();
		/**
		 * They have the Freetalk context, or the user asked to use them with Freetalk, see
		 * {@link WebInterface#isEnablingFreetalk(String)}: Freetalk imports them at its next poll.
		 */
		final List<WoTOwnIdentities.Entry> importing = new ArrayList<WoTOwnIdentities.Entry>();
		/** Not used with Freetalk: the page offers to. */
		final List<WoTOwnIdentities.Entry> notUsed = new ArrayList<WoTOwnIdentities.Entry>();

		/**
		 * @param storedIDs The IDs of the own identities in the database of Freetalk: The page offers to log in with them.
		 * @param enablingIDs The IDs of the own identities which the user asked to use with Freetalk, see
		 *     {@link WebInterface#isEnablingFreetalk(String)}.
		 */
		OwnIdentityLists(final WoTOwnIdentities wotOwnIdentities, final Set<String> storedIDs, final Set<String> enablingIDs) {
			for(final WoTOwnIdentities.Entry entry : wotOwnIdentities.getEntries()) {
				if(storedIDs.contains(entry.id))
					continue;
				if(entry.nickname == null)
					restoring.add(entry);
				else if(entry.hasFreetalkContext || enablingIDs.contains(entry.id))
					importing.add(entry);
				else
					notUsed.add(entry);
			}
		}

		boolean isEmpty() {
			return restoring.isEmpty() && importing.isEmpty() && notUsed.isEmpty();
		}

		/** @return True if the lists change soon by themselves, without action of the user: the page should reload itself. */
		boolean isChanging() {
			return !restoring.isEmpty() || !importing.isEmpty();
		}
	}

	@Override public void make() throws RedirectException {
		makeWelcomeBox();
		if(!addWoTStatusBoxIfNotAnswered(this))
			makeOwnIdentityBoxes();
	}

	/**
	 * Shows on the page that Freetalk waits for WoT, or that WoT is not loaded, unless WoT has answered, see
	 * {@link #getState(boolean, boolean, WoTOwnIdentities)}: Pages which would offer to create an identity, i.e. this page and the
	 * identity creation wizard, must not offer it before. Makes the page reload itself meanwhile.
	 *
	 * @return False if WoT has answered: Nothing was added.
	 */
	static boolean addWoTStatusBoxIfNotAnswered(final WebPageImpl page) {
		final Freetalk freetalk = page.mFreetalk;
		final WoTIdentityManager identityManager = freetalk.getIdentityManager();
		final State state = getState(freetalk.wotConnected(), freetalk.isWoTLoadedOrStarting(), identityManager.getWoTOwnIdentities());
		final BaseL10n l10n = page.l10n();
		switch(state) {
			case WOT_ANSWERED:
				return false;
			case WOT_NOT_LOADED: {
				final HTMLNode box = page.addAlertBox(l10n.getString("LoginPage.WoTNotLoaded.Header"));
				l10n.addL10nSubstitution(box.addChild("p"), "LoginPage.WoTNotLoaded.Text", new String[] { "link", "/link" },
					new String[] { "<a href=\"/plugins/\">", "</a>" });
				break;
			}
			case WAITING_FOR_WOT: {
				// The main loop polls at once: no need to wait for its next run
				identityManager.fetchOwnIdentitiesSoon();
				final HTMLNode box = page.addContentBox(l10n.getString("LoginPage.WaitingForWoT.Header"));
				box.addChild("p", l10n.getString("LoginPage.WaitingForWoT.Text"));
				break;
			}
		}
		page.setAutoRefresh(REFRESH_SECONDS);
		return true;
	}

	private void makeOwnIdentityBoxes() throws RedirectException {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final WoTOwnIdentities wotOwnIdentities = identityManager.getWoTOwnIdentities();

		final ArrayList<WoTOwnIdentity> stored = new ArrayList<WoTOwnIdentity>();
		final HashSet<String> storedIDs = new HashSet<String>();
		for(WoTOwnIdentity ownIdentity : identityManager.ownIdentityIterator()) {
			stored.add(ownIdentity);
			storedIDs.add(ownIdentity.getID());
		}
		final HashSet<String> enablingIDs = new HashSet<String>();
		for(WoTOwnIdentities.Entry entry : wotOwnIdentities.getEntries()) {
			if(mWebInterface.isEnablingFreetalk(entry.id))
				enablingIDs.add(entry.id);
		}
		final OwnIdentityLists others = new OwnIdentityLists(wotOwnIdentities, storedIDs, enablingIDs);

		if(stored.isEmpty() && others.isEmpty()) {
			// WoT answered that the user has no own identity at all
			new CreateIdentityWizard(mWebInterface, mRequest, l10n()).addToPage(mContentNode);
			return;
		}

		if(!stored.isEmpty())
			makeLoginBox(stored);
		if(!others.isEmpty())
			makeOtherOwnIdentitiesBox(others);
		makeCreateIdentityBox();

		if(others.isChanging()) {
			identityManager.fetchOwnIdentitiesSoon();
			setAutoRefresh(REFRESH_SECONDS);
		}
	}

	private final void makeWelcomeBox() {
	    final String[] l10nBoldSubstitutionInput = new String[] { "bold", "/bold" };
	    final String[] l10nBoldSubstitutionOutput = new String[] { "<b>", "</b>" };
	    HTMLNode aChild;
		HTMLNode welcomeBox = addContentBox(l10n().getString("LoginPage.Welcome.Header"));
		welcomeBox.addChild("p", l10n().getString("LoginPage.Welcome.Text1"));
		aChild = welcomeBox.addChild("p"); // allow bold in this section
		l10n().addL10nSubstitution(aChild, "LoginPage.Welcome.Text2", l10nBoldSubstitutionInput, l10nBoldSubstitutionOutput);
		aChild = welcomeBox.addChild("p"); // allow bold in this section
		l10n().addL10nSubstitution(aChild, "LoginPage.Welcome.Text3", l10nBoldSubstitutionInput, l10nBoldSubstitutionOutput);
	}

	private final void makeLoginBox(final Collection<WoTOwnIdentity> ownIdentities) {
		// The header of the box, a heading of a box on the page, is the label of the list of identities
		final InfoboxNode box = getLabelledInfobox(mPM, l10n().getString("LoginPage.LogIn.Header"), "OwnIdentityID", BOX_HEADING_LEVEL);
		mContentNode.addChild(box.outer);
		HTMLNode loginBox = box.content;

		HTMLNode selectForm = addFormChild(loginBox, Freetalk.PLUGIN_URI + "/LogIn", "LogIn");
		HTMLNode selectBox = selectForm.addChild("select", new String[] { "name", "id" }, new String[] { "OwnIdentityID", "OwnIdentityID" });
		for(WoTOwnIdentity ownIdentity : ownIdentities) {
			selectBox.addChild("option", "value", ownIdentity.getID(), ownIdentity.getShortestUniqueName());
		}
		selectForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "submit", l10n().getString("LoginPage.LogIn.Button") });
		selectForm.addChild("p", l10n().getString("LoginPage.CookiesRequired.Text"));
	}

	/** Lists the own identities of WoT which Freetalk has not imported, see {@link OwnIdentityLists}. */
	private void makeOtherOwnIdentitiesBox(final OwnIdentityLists others) {
		final HTMLNode box = addContentBox(l10n().getString("LoginPage.OtherOwnIdentities.Header"));
		box.addChild("p", l10n().getString("LoginPage.OtherOwnIdentities.Text"));
		final HTMLNode list = box.addChild("ul");

		for(final WoTOwnIdentities.Entry entry : others.notUsed) {
			final HTMLNode item = list.addChild("li");
			item.addChild("b", entry.nickname + "@" + entry.id);
			final HTMLNode form = addFormChild(item, Freetalk.PLUGIN_URI + "/LogIn", "EnableFreetalk");
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "EnableFreetalkOwnIdentityID", entry.id });
			form.addChild("input", new String[] { "type", "name", "value" },
				new String[] { "submit", "submit", l10n().getString("LoginPage.OtherOwnIdentities.EnableButton") });
		}
		for(final WoTOwnIdentities.Entry entry : others.importing) {
			final HTMLNode item = list.addChild("li");
			item.addChild("b", entry.nickname + "@" + entry.id);
			item.addChild("#", ": " + l10n().getString("LoginPage.OtherOwnIdentities.Importing"));
		}
		for(final WoTOwnIdentities.Entry entry : others.restoring) {
			final HTMLNode item = list.addChild("li");
			item.addChild("b", entry.id);
			item.addChild("#", ": " + l10n().getString("LoginPage.OtherOwnIdentities.Restoring"));
		}
		if(!others.notUsed.isEmpty())
			box.addChild("p", l10n().getString("LoginPage.OtherOwnIdentities.EnableText"));
	}

	protected static final void addLoginButton(WebPageImpl page, HTMLNode contentNode, OwnIdentity identity, BaseL10n l10n) {
		HTMLNode logInForm = page.addFormChild(contentNode, Freetalk.PLUGIN_URI + "/LogIn", "LogIn");
		logInForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "OwnIdentityID", identity.getID() });
		logInForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "submit", l10n.getString("LoginPage.LogIn.Button") });
		logInForm.addChild("p", l10n.getString("LoginPage.CookiesRequired.Text"));
	}

	private void makeCreateIdentityBox() {
		HTMLNode createIdentityBox = addContentBox(l10n().getString("LoginPage.CreateOwnIdentity.Header"));
		HTMLNode aChild = createIdentityBox.addChild("p");
        l10n().addL10nSubstitution(
                aChild,
                "LoginPage.CreateOwnIdentity.Text",
                new String[] { "link", "/link" },
                new String[] { "<a href=\""+Freetalk.PLUGIN_URI+"/CreateIdentity\">", "</a>" });
	}
}
