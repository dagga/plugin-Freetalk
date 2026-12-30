/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.MarkdownParser;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.Quoting.TextElement;
import plugins.Freetalk.Quoting.TextElementType;
import plugins.Freetalk.ui.web.AttachmentList.Item;
import freenet.client.filter.ContentFilter;
import freenet.client.filter.FilterMIMEType;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/**
 * Shows the attached pictures of the messages of one page, small, below the list of the files, and limits the pictures in their texts. Only
 * for identities which want to see pictures.
 *
 * The author of the message chose the declared type and size, so they can be wrong. Therefore the node enforces both:<br>
 * - "max-size" limits what FProxy downloads. It stops if the file is larger than that, whatever the message says.<br>
 * - "type" makes FProxy use the filter of this type of picture, whatever the type of the file is. The filter refuses anything else.<br>
 * A file which is refused, or not found, is a broken picture: The list above always has the name, the link and the button of the file.
 *
 * FProxy only answers when the whole picture is there, or was not found, which can take minutes. Browsers have about 6 connections to a
 * server. If pictures occupy all of them, then no other page of the node can be opened in this browser. So the attached pictures of a message
 * are only loaded when the user opens the block with its files, and only a few pictures in the texts are loaded without a click. This counts
 * for the whole page, because a stranger can also write many messages.
 */
final class PicturePreviews {

	/** In bytes. About the limit which FProxy has by default for pictures. */
	static final long MAX_SIZE = 2 * 1024 * 1024;

	/**
	 * So many attached pictures of a message are shown when the user opens the block: all of them, as Freetalk does not attach more files to a
	 * message. Another program can attach 256. The rest needs another click then.
	 */
	static final int MAX_VISIBLE_PER_MESSAGE = OutgoingAttachment.MAX_ATTACHMENTS;

	/** So many pictures of the texts are loaded without a click. Those of the attachments need one. One less than the connections of the browser, so that other pages of the node can be opened. */
	static final int MAX_VISIBLE_PER_PAGE = 5;

	/** The browser loads the same address only once, for example if a picture is quoted in several messages. */
	private final Set<String> mVisible = new HashSet<String>();

	/** @return The address of the small picture, null if the file has none. */
	static String getAddress(Item file) {
		if(file.mURI == null || file.mSize > MAX_SIZE)
			return null;

		final String address = KeyLink.getAddress(file.mURI);
		// Null if the filter of the node does not know the type. Older versions do not know all which newer ones do.
		final FilterMIMEType type = ContentFilter.getMIMEType(file.mMIMEType);
		if(address == null || type == null || type.readFilter == null || !type.primaryMimeType.startsWith("image/"))
			return null;
		return address + "?type=" + type.primaryMimeType + "&max-size=" + MAX_SIZE;
	}

	/**
	 * The pictures in the text of a message occupy the connections of the browser as well. Replaces those which are too many for the page by
	 * links to them. FProxy limits their size by default.
	 *
	 * @param elements Of a text which was parsed for this page only: They are changed.
	 */
	void limitInText(List<TextElement> elements) {
		for(int i = 0; i < elements.size(); ++i) {
			final TextElement element = elements.get(i);
			if(element.mType != TextElementType.Image) {
				limitInText(element.mChildren);
				continue;
			}

			final String address;
			try {
				address = KeyLink.getAddress(new FreenetURI(element.mAttributes.get(MarkdownParser.URI)));
			} catch(MalformedURLException e) {
				continue; // Not shown as a picture
			}
			if(address == null || mVisible.contains(address))
				continue;
			if(mVisible.size() < MAX_VISIBLE_PER_PAGE) {
				mVisible.add(address);
				continue;
			}

			final TextElement link = new TextElement(TextElementType.Link, element.mAttributes);
			final String alt = element.mAttributes.get(MarkdownParser.ALT);
			if(alt != null && !alt.isEmpty()) {
				final TextElement text = new TextElement(TextElementType.PlainText);
				text.mContent = alt;
				link.mChildren.add(text);
			}
			elements.set(i, link);
		}
	}

	/**
	 * Adds the pictures of one message, nothing if there are none.
	 *
	 * @param parent Must be closed when the page is loaded: The browser does not load lazy pictures in there before the user opens it.
	 */
	void addTo(HTMLNode parent, List<Item> files, BaseL10n l10n) {
		final List<Item> pictures = new ArrayList<Item>();
		for(Item file : files) {
			if(getAddress(file) != null)
				pictures.add(file);
		}
		if(pictures.isEmpty())
			return;

		final int visible = Math.min(pictures.size(), MAX_VISIBLE_PER_MESSAGE);
		addPictures(parent, pictures.subList(0, visible), l10n);
		if(pictures.size() > visible) {
			final HTMLNode rest = parent.addChild("details");
			rest.addChild("summary", l10n.getString("AttachmentList.MorePictures", "count", Integer.toString(pictures.size() - visible)));
			addPictures(rest, pictures.subList(visible, pictures.size()), l10n);
		}
	}

	private static void addPictures(HTMLNode parent, List<Item> pictures, BaseL10n l10n) {
		final HTMLNode previews = parent.addChild("div", "class", "previews");
		for(Item picture : pictures) {
			// Leads to the page of FProxy which shows the progress, and has no limit of the size
			previews.addChild("a", "href", KeyLink.getAddress(picture.mURI)).addChild("img", new String[] { "src", "alt", "loading" },
				new String[] { getAddress(picture), picture.mName != null ? picture.mName : l10n.getString("AttachmentList.NoName"), "lazy" });
		}
	}
}
