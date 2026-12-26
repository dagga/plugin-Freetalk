/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.text.Collator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageManager;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.SubscribedBoard;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.l10n.ISO639_3.LanguageCode;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

public final class NewBoardPage extends WebPageImpl {

	public NewBoardPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);
	}

	@Override public void make() throws RedirectException {
		if(mOwnIdentity == null) {
			throw new RedirectException(logIn);
		}
		
		makeBreadcrumbs();

		String boardLanguage = "";
		String boardName = "";
		
		if(mRequest.isPartSet("CreateBoard") && mRequest.getMethod().equals("POST")) {
			try {
				// TODO: Maybe introduce a specific limit for the language length... its not so important though, we have a limit, thats sufficient.
			    boardLanguage = mRequest.getPartAsStringThrowing("BoardLanguage", Board.MAX_BOARDNAME_TEXT_LENGTH);
				boardName = mRequest.getPartAsStringThrowing("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH);
				
				final String fullBoardName = boardLanguage + "." + boardName;
				
				mFreetalk.getMessageManager().getOrCreateBoard(fullBoardName);
				
				SubscribedBoard subscribedBoard = mFreetalk.getMessageManager().subscribeToBoard(mOwnIdentity, fullBoardName);
				
				HTMLNode successBox = addContentBox(l10n().getString("NewBoardPage.CreateBoardSuccess.Header"));
	            l10n().addL10nSubstitution(
	                    successBox.addChild("div"), 
	                    "NewBoardPage.CreateBoardSuccess.Text",
	                    new String[] { "link", "boardname" },
	                    new HTMLNode[] {
	                    	HTMLNode.link(BoardPage.getURI(subscribedBoard)),
	                    	HTMLNode.text(subscribedBoard.getName()) }
	                    );


				makeNewBoardPage(boardLanguage, "");
			} catch (Exception e) {
				HTMLNode alertBox = addAlertBox(l10n().getString("NewBoardPage.CreateBoardError"));
				alertBox.addChild("div", e.getMessage());
				
				makeNewBoardPage(boardLanguage, boardName);
			}
		}
		else {
			makeNewBoardPage("mul", ""); // Encourage the usage of multilingual boards by making it the default
		}
	}
	
	/**
	 * The languages which boards use already are the first ones: Nobody finds their language among the 6,928 of ISO 639-3.
	 *
	 * @param usedLanguages The codes of the languages of the existing boards.
	 * @param allLanguages Otherwise only those which have a code of two letters in ISO 639-1, which are about 160.
	 */
	static HTMLNode getLanguageComboBox(String defaultLanguage, Set<String> usedLanguages, boolean allLanguages, LanguageNames names, BaseL10n l10n) {
		final SortedMap<String, String> used = new TreeMap<String, String>(Collator.getInstance(names.getLocale()));
		final SortedMap<String, String> others = new TreeMap<String, String>(Collator.getInstance(names.getLocale()));

		for(LanguageCode language : Board.getAllowedLanguages().values()) {
			final String name = names.get(language) + " (" + language.id + ")";
			// The default is a language which the user has chosen before, it must not get lost
			if(usedLanguages.contains(language.id) || language.id.equals("mul"))
				used.put(name, language.id);
			else if(allLanguages || LanguageNames.getShortCode(language) != null || language.id.equals(defaultLanguage))
				others.put(name, language.id);
		}

		final HTMLNode result = new HTMLNode("select", new String[] { "name", "id" }, new String[] { "BoardLanguage", "BoardLanguage" });
		addLanguages(result, l10n.getString("NewBoardPage.NewBoardBox.LanguageBox.Used"), used, defaultLanguage);
		addLanguages(result, l10n.getString("NewBoardPage.NewBoardBox.LanguageBox.Others"), others, defaultLanguage);
		return result;
	}

	private static void addLanguages(HTMLNode select, String label, SortedMap<String, String> languages, String defaultLanguage) {
		final HTMLNode group = select.addChild("optgroup", "label", label);
		for(Map.Entry<String, String> language : languages.entrySet()) {
			final HTMLNode option = group.addChild("option", "value", language.getValue(), language.getKey());
			if(language.getValue().equals(defaultLanguage))
				option.addAttribute("selected", "selected");
		}
	}

	private Set<String> getUsedLanguages() {
		final Set<String> result = new HashSet<String>();
		final MessageManager messageManager = mFreetalk.getMessageManager();
		synchronized(messageManager) {
			for(Board board : messageManager.boardIteratorSortedByName())
				result.add(board.getLanguage().id);
		}
		return result;
	}

	private void makeBreadcrumbs() {
		final BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		Welcome.addBreadcrumb(trail);
		BoardsPage.addBreadcrumb(trail);
		SelectBoardsPage.addBreadcrumb(trail);
		trail.addBreadcrumbInfo(l10n().getString("NewBoardPage.NewBoardBox.Header"), Freetalk.PLUGIN_URI + "/NewBoard");
		mContentNode.addChild(trail.getHTMLNode());
	}

	private void makeNewBoardPage(String boardLanguage, String boardName) {
		HTMLNode newBoardBox = addContentBox(l10n().getString("NewBoardPage.NewBoardBox.Header"));
		
		newBoardBox.addChild("p", l10n().getString("NewBoardPage.NewBoardBox.Text"));
		
		l10n().addL10nSubstitution(newBoardBox.addChild("p"), "NewBoardPage.NewBoardBox.Text2", new String[] { "bold" }, new HTMLNode[] { new HTMLNode("b")});
		
		HTMLNode newBoardForm = addFormChild(newBoardBox, Freetalk.PLUGIN_URI + "/NewBoard", "NewBoard");
		newBoardForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		
		HTMLNode languageBox = addLabelledContentBox(newBoardForm, l10n().getString("NewBoardPage.NewBoardBox.LanguageBox.Header"), "BoardLanguage");
		languageBox.addChild("p", l10n().getString("NewBoardPage.NewBoardBox.LanguageBox.Text"));
		final boolean allLanguages = mRequest.isParameterSet("AllLanguages");
		languageBox.addChild(getLanguageComboBox(boardLanguage, getUsedLanguages(), allLanguages, new LanguageNames(l10n()), l10n()));
		if(!allLanguages) {
			languageBox.addChild("#", " ");
			languageBox.addChild("a", "href", Freetalk.PLUGIN_URI + "/NewBoard?AllLanguages", l10n().getString("NewBoardPage.NewBoardBox.LanguageBox.ShowAll"));
		}
		
		HTMLNode nameBox = addLabelledContentBox(newBoardForm, l10n().getString("NewBoardPage.NewBoardBox.BoardNameBox.Header"), "BoardName");
		nameBox.addChild("p", l10n().getString("NewBoardPage.NewBoardBox.BoardNameBox.Text"));
		
		nameBox.addChild("input", new String[] { "type", "class", "size", "maxlength", "name", "id", "value"},
				new String[] {"text", "board-name", "128", Integer.toString(Board.MAX_BOARDNAME_TEXT_LENGTH), "BoardName", "BoardName", boardName});
		
		newBoardForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "CreateBoard", l10n().getString("NewBoardPage.NewBoardButton")});
	}
}
