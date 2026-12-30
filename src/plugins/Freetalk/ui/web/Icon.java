/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import freenet.support.HTMLNode;

/**
 * The icons of the web interface. They are drawn in the page: no file has to be loaded, and freetalk.css gives them the colour and the size
 * of the text beside them, so they fit all themes.
 *
 * Use them rarely, and only beside a text which says the same: They are hidden from screen readers. Buttons have none, they look as those of
 * the rest of the node.
 */
enum Icon {
	/** A magnifying glass */
	Search("M10 4a6 6 0 1 0 0 12a6 6 0 1 0 0-12M14.5 14.5L20 20"),
	/** An arrow which goes back */
	Reply("M9 6l-5 5l5 5M4 11h10a6 6 0 0 1 6 6v1"),
	/** An arrow down */
	Next("M12 5v14M6 13l6 6l6-6"),
	/** An arrow which leaves a tray */
	Outbox("M12 15V4M8 8l4-4l4 4M4 14v5h16v-5"),
	/** An hourglass: Something is not downloaded yet */
	Waiting("M7 4h10M7 20h10M8 4v3l8 10v3M16 4v3l-8 10v3"),
	/** A paper clip */
	Attachment("M17 8v8a5 5 0 0 1-10 0V7a3.5 3.5 0 0 1 7 0v9a2 2 0 0 1-4 0V8"),
	/** A landscape in a frame */
	Picture("M4 5h16v14H4V5M4 16l5-5l4 4l3-3l4 4M15 8.5h.01"),
	/** Notes */
	Sound("M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0M19 16a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0"),
	/** A screen with the sign for "play" */
	Film("M4 5h16v14H4V5M10 9v6l5-3L10 9"),
	/** A page with lines */
	Text("M6 3h12v18H6V3M9 8h6M9 12h6M9 16h4"),
	/** A box with a lid */
	Archive("M4 8h16v12H4V8M4 8l2-4h12l2 4M10 12h4"),
	/** A page with a folded corner: any other file */
	File("M6 3h8l4 4v14H6V3M14 3v4h4");

	/** The lines, in a square of 24 x 24 */
	private final String mPath;

	private Icon(String path) {
		mPath = path;
	}

	/** Adds the icon. The text which it belongs to must follow. */
	void addTo(HTMLNode parent) {
		parent.addChild("svg", new String[] { "class", "viewBox", "aria-hidden", "focusable" }, new String[] { "icon", "0 0 24 24", "true", "false" })
			.addChild("path", "d", mPath);
	}

	/** Adds a link with the icon and the text. */
	void addLinkTo(HTMLNode parent, String uri, String text) {
		final HTMLNode link = parent.addChild("a", "href", uri);
		addTo(link);
		link.addChild("#", text);
	}
}
