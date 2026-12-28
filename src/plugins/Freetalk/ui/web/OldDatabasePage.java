/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.File;

import plugins.Freetalk.Freetalk;
import freenet.clients.http.ExternalLinkToadlet;
import freenet.clients.http.PageMaker;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/** The page of the {@link OldDatabaseNotice}. Must not use the database or the managers of Freetalk: They do not exist. */
final class OldDatabasePage extends WebPageImpl {

	/** The name of the button which starts Freetalk without the old data. */
	static final String START_BUTTON = "StartWithoutOldData";

	private static final int REFRESH_SECONDS = 2;

	private final File mOldDatabase;

	private final OldDatabaseNotice.State mState;

	OldDatabasePage(Freetalk freetalk, HTTPRequest request, File oldDatabase, OldDatabaseNotice.State state) {
		super(freetalk, request);
		mOldDatabase = oldDatabase;
		mState = state;
	}

	@Override public void make() {
		switch(mState) {
			case NOTICE: {
				final HTMLNode box = addNotice(mContentNode, mPM, mOldDatabase, l10n());
				final HTMLNode form = addFormChild(box, Freetalk.PLUGIN_URI + "/", START_BUTTON);
				form.addChild("input", new String[] { "type", "name", "value" },
					new String[] { "submit", START_BUTTON, l10n().getString("OldDatabasePage.Start.Button") });
				break;
			}
			case STARTING:
				addContentBox(l10n().getString("OldDatabasePage.Starting.Header"))
					.addChild("p", l10n().getString("OldDatabasePage.Starting.Text"));
				setAutoRefresh(REFRESH_SECONDS); // Until the pages of the WebInterface replace this one
				break;
			case FAILED:
				l10n().addL10nSubstitution(addAlertBox(l10n().getString("OldDatabasePage.Failed.Header")).addChild("p"),
					"OldDatabasePage.Failed.Text", new String[] { "link" }, new HTMLNode[] { HTMLNode.link("/plugins/") });
				break;
		}
	}

	/** @return The box about the start without the old data, to which the page adds the button. */
	static HTMLNode addNotice(HTMLNode parent, PageMaker pageMaker, File oldDatabase, BaseL10n l10n) {
		final HTMLNode page = parent.addChild("div", "class", "old-database");
		final String[] file = new String[] { "file" };
		final HTMLNode[] fileName = new HTMLNode[] { new HTMLNode("code", oldDatabase.getName()) };

		final HTMLNode notice = addInfobox(page, getAlertInfobox(pageMaker, l10n.getString("OldDatabasePage.Header"), BOX_HEADING_LEVEL));
		l10n.addL10nSubstitution(notice.addChild("p"), "OldDatabasePage.Text", file,
			new HTMLNode[] { new HTMLNode("code", oldDatabase.getPath()) });

		final HTMLNode keep = addInfobox(page, getInfobox(pageMaker, l10n.getString("OldDatabasePage.Keep.Header"), BOX_HEADING_LEVEL));
		final HTMLNode steps = keep.addChild("ol");
		final HTMLNode load = steps.addChild("li");
		l10n.addL10nSubstitution(load, "OldDatabasePage.Keep.Load", new String[] { "link", "version" },
			new HTMLNode[] { HTMLNode.link("/plugins/"), HTMLNode.text(OldDatabaseNotice.CONVERTER_VERSION) });
		final HTMLNode addresses = load.addChild("ul");
		addresses.addChild("li").addChild("a", "href", ExternalLinkToadlet.escape(OldDatabaseNotice.CONVERTER_RELEASE_URI),
			OldDatabaseNotice.CONVERTER_RELEASE_URI);
		addresses.addChild("li").addChild("a", "href", "/" + OldDatabaseNotice.CONVERTER_FREENET_KEY, OldDatabaseNotice.CONVERTER_FREENET_KEY);
		steps.addChild("li", l10n.getString("OldDatabasePage.Keep.Copy"));
		steps.addChild("li", l10n.getString("OldDatabasePage.Keep.Update"));
		keep.addChild("p", l10n.getString("OldDatabasePage.Keep.Again", "version", OldDatabaseNotice.CONVERTER_VERSION));

		final HTMLNode start = addInfobox(page, getInfobox(pageMaker, l10n.getString("OldDatabasePage.Start.Header"), BOX_HEADING_LEVEL));
		l10n.addL10nSubstitution(start.addChild("p"), "OldDatabasePage.Start.Text", file, fileName);
		return start;
	}

}
