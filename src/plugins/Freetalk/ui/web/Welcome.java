/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.Map;

import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.WoT.WoTMessageManager;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

/**
 * The start page: the boards of the user, and how to read them with a newsreader.
 * 
 * @author xor, saces
 */
public final class Welcome extends WebPageImpl {
	
	public Welcome(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);
	}

	@Override public final void make() throws RedirectException {
		if(mOwnIdentity == null) {
			throw new RedirectException(logIn);
		}
		makeBreadcrumbs();
		if(mRequest.isPartSet("ChooseLanguage") && mRequest.getMethod().equals("POST"))
			subscribeToStartBoards(mRequest.getPartAsStringFailsafe("BoardLanguage", Board.MAX_BOARDNAME_TEXT_LENGTH));
		if(!mFreetalk.getMessageManager().hasMessagesInSubscribedBoards(mOwnIdentity))
			makeLoadingBox();
		makeBoardsBox();
		makeNewsreaderBox();
	}

	/** After the installation the first messages take hours. Meanwhile the user can choose a language, instead of searching for boards. */
	private void makeLoadingBox() {
		final HTMLNode box = addContentBox(l10n().getString("Welcome.Loading.Header"));
		final HTMLNode text = box.addChild("p");
		Icon.Waiting.addTo(text);
		text.addChild("#", l10n().getString("Welcome.Loading.Text"));

		final HTMLNode form = addFormChild(box, Freetalk.PLUGIN_URI + "/", "ChooseLanguage");
		addLanguageChoice(form, new LanguageNames(l10n()), l10n());
	}

	static void addLanguageChoice(HTMLNode form, LanguageNames names, BaseL10n l10n) {
		form.addChild("label", "for", "BoardLanguage", l10n.getString("Welcome.Loading.Language") + " ");
		final HTMLNode select = form.addChild("select", new String[] { "name", "id" }, new String[] { "BoardLanguage", "BoardLanguage" });
		final String current = names.getInterfaceLanguage();
		for(Map.Entry<String, String> language : names.getCommonLanguages().entrySet()) {
			final HTMLNode option = select.addChild("option", "value", language.getValue(), language.getKey());
			if(language.getValue().equals(current))
				option.addAttribute("selected", "selected");
		}
		form.addChild("#", " ");
		form.addChild("input", new String[] { "type", "name", "value" },
			new String[] { "submit", "ChooseLanguage", l10n.getString("Welcome.Loading.Button") });
		form.addChild("p", "class", "secondary", l10n.getString("Welcome.Loading.Explanation"));
	}

	private void subscribeToStartBoards(String language) {
		try {
			// Boards for all languages have no start board, except the test board, to which each new identity is subscribed
			if(!Board.getAllowedLanguages().containsKey(language) || language.equals("mul"))
				throw new IllegalArgumentException("Invalid language: " + language);

			mFreetalk.getMessageManager().subscribeToStartBoards(mOwnIdentity, language);
			addContentBox(l10n().getString("SelectBoardsPage.SubscriptionSucceededBox.Header")).addChild("p",
				l10n().getString("Welcome.Loading.Subscribed", "boards", String.join(", ", MessageManager.getStartBoards(language))));
		} catch(Exception e) {
			Logger.error(this, "Subscribing to the start boards failed", e);
			addAlertBox(l10n().getString("SelectBoardsPage.SubscribeFailed")).addChild("div", e.getMessage());
		}
	}

	/** The boards come first: They are what the user wants to see. */
	private void makeBoardsBox() {
		final WoTMessageManager messageManager = mFreetalk.getMessageManager();
		final int messagesWaiting;
		synchronized(messageManager) {
			// Not countUnsentMessages(): It counts the messages of all own identities, the outbox only shows those of this one.
			messagesWaiting = messageManager.getNotInsertedOwnMessages(mOwnIdentity).size();
		}

		final HTMLNode box = addContentBox(l10n().getString("BoardsPage.BoardList.Header"));
		addMessagesWaiting(box, messagesWaiting, l10n());
		BoardsPage.addBoards(box, messageManager, mOwnIdentity, l10n());
		BoardsPage.addSelectBoardsButton(box, l10n());
	}

	/** Adds the number of messages in the outbox, with a link to it. Nothing if it is empty. */
	static void addMessagesWaiting(HTMLNode parent, int count, BaseL10n l10n) {
		if(count > 0)
			Icon.Outbox.addLinkTo(parent.addChild("p"), OutboxPage.getURI(), l10n.getString("Welcome.MessagesWaiting", "count", Integer.toString(count)));
	}

	private void makeNewsreaderBox() {
		final Configuration config = mFreetalk.getConfig();
		addNewsreaderHelp(addContentBox(l10n().getString("Welcome.Newsreader.Header")), config.getBoolean(Configuration.NNTP_SERVER_ENABLED),
			config.getInt(Configuration.NNTP_SERVER_PORT), mOwnIdentity.getNickname(), mOwnIdentity.getFreetalkAddress(), l10n());
	}

	/** Adds what the user has to enter in a newsreader. */
	static void addNewsreaderHelp(HTMLNode parent, boolean serverEnabled, int port, String nickname, String address, BaseL10n l10n) {
		parent.addChild("p", l10n.getString("Welcome.Newsreader.Text"));
		if(!serverEnabled) {
			l10n.addL10nSubstitution(parent.addChild("p"), "Welcome.Newsreader.Disabled", new String[] { "link" },
				new HTMLNode[] { HTMLNode.link(Freetalk.PLUGIN_URI + "/Settings") });
		}
		final HTMLNode list = parent.addChild("ul", "class", "newsreader-help");
		list.addChild("li", l10n.getString("Welcome.Newsreader.Server", "port", Integer.toString(port)));
		l10n.addL10nSubstitution(list.addChild("li"), "Welcome.Newsreader.Name", new String[] { "nickname" },
			new HTMLNode[] { new HTMLNode("code", nickname) });
		l10n.addL10nSubstitution(list.addChild("li"), "Welcome.Newsreader.Address", new String[] { "address" },
			new HTMLNode[] { new HTMLNode("code", address) });
		list.addChild("li", l10n.getString("Welcome.Newsreader.Thunderbird"));
	}

	private void makeBreadcrumbs() {
		final BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		addBreadcrumb(trail);
		mContentNode.addChild(trail.getHTMLNode());
	}

	public static void addBreadcrumb(BreadcrumbTrail trail) {
		trail.addBreadcrumbInfo("Freetalk", Freetalk.PLUGIN_URI);
	}

	/*
	private static HTMLNode createBackupHintBox(Freetalk ft) {
		HTMLNode bhBox = ft.mPageMaker.getInfobox("The boring backup reminder");
		HTMLNode bhContent = ft.mPageMaker.getContentNode(bhBox);
		bhContent.addChild("P", "You can not turn me off, because I'm boring. :P");
		bhContent.addChild("P", "Don't forget to backup your data. You find the buttons below.");
		bhContent.addChild(createExportBox(ft));
		bhContent.addChild(createImportBox(ft));
		return bhBox;
	}
	*/
	
	/*
	private static HTMLNode createExportBox(Freetalk ft) {
		HTMLNode exportBox = ft.mPageMaker.getInfobox("Export");
		HTMLNode exportContent = ft.mPageMaker.getContentNode(exportBox);
		HTMLNode exportForm = ft.mPluginRespirator.addFormChild(exportContent, Freetalk.PLUGIN_URI + "/exportDB", "exportForm");
		exportForm.addChild("#", "Export the database (Identities etc pp) to xml file. \u00a0 ");
		exportForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "export", "Export" });
		exportForm.addChild("br");
		exportForm.addChild("#", "Store the backup at a safe place. You can reimport it at any node and continue flaming...");
		return exportBox;
	}
	*/
	
	/*
	private static HTMLNode createImportBox(Freetalk ft) {
		HTMLNode importBox = ft.mPageMaker.getInfobox("Import");
		HTMLNode importContent = ft.mPageMaker.getContentNode(importBox);
		HTMLNode importForm = ft.mPluginRespirator.addFormChild(importContent, Freetalk.PLUGIN_URI + "/importDB", "importForm");
		importForm.addChild("#", "Choose xml file to import.\u00a0");
		importForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "file", "filename", "" });
		importForm.addChild("#", "\u00a0");
		importForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "import", "Import" });
		importForm.addChild("br");
		importForm.addChild("#", "You should only try to import files that was exported with the function above. Otherwise call the rescue number.");
		return importBox;
	}
	*/
}
