/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import plugins.Freetalk.Message.Attachment;
import plugins.Freetalk.ui.AttachmentName;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.SizeUtil;

/**
 * The block with the attached files, below the text of a message.
 *
 * The author of the message chose the name, the type and the size of each file, so they can be wrong. They are only shown, nothing depends on
 * them, and the links do not tell FProxy the type: It uses the one of the file itself. For small pictures see {@link PicturePreviews}.
 *
 * Both ways to get a file go through the content filter of the node:<br>
 * - The name is a link to the file in FProxy, as the links in the text of a message. FProxy shows what its filter can make safe. For all other
 * types it shows a warning, and lets the user choose what to do.<br>
 * - The button adds the file to the downloads of the node, with the filter, as the page "Downloads" does by default. A file which the filter
 * does not know is shown there as failed, and can be downloaded without the filter.
 *
 * There is no link with "?forcedownload": It skips the filter and the warnings, and the browser would save, and maybe open, a file from a
 * stranger which can contact servers outside of Freenet, and so tell who reads the message.
 */
final class AttachmentList {

	/** What the icon shows. */
	enum Kind {
		Picture(Icon.Picture),
		Sound(Icon.Sound),
		Film(Icon.Film),
		Text(Icon.Text),
		Archive(Icon.Archive),
		File(Icon.File);

		final Icon mIcon;

		private Kind(Icon icon) {
			mIcon = icon;
		}

		static Kind of(String mimeType) {
			if(mimeType.startsWith("image/"))
				return Picture;
			if(mimeType.startsWith("audio/") || mimeType.equals("application/ogg"))
				return Sound;
			if(mimeType.startsWith("video/"))
				return Film;
			if(mimeType.startsWith("text/") || mimeType.equals("application/pdf"))
				return Text;
			if(mimeType.matches("application/(zip|rar|gzip|java-archive|x-(7z-compressed|tar|gtar|xz|bzip2?|gzip|lzma|rar-compressed|cpio|lzh|lha))"))
				return Archive;
			return File;
		}
	}

	/** An attached file. */
	static final class Item {
		/** Null if the file is not inserted yet, in the preview of a new message. */
		final FreenetURI mURI;
		/** Null if it has none. */
		final String mName;
		final String mMIMEType;
		/** In bytes, negative if unknown. */
		final long mSize;

		private Item(FreenetURI uri, String name, String mimeType, long size) {
			mURI = uri;
			mName = name != null ? AttachmentName.clean(name) : null;
			mMIMEType = mimeType;
			mSize = size;
		}

		/** A file which is in Freenet. */
		Item(FreenetURI uri, String mimeType, long size) {
			this(uri, AttachmentName.get(uri), mimeType, size);
		}

		/** A file which is not inserted yet. */
		Item(String name, String mimeType, long size) {
			this(null, name, mimeType, size);
		}
	}

	/** More files are hidden until the user opens the rest of the list: A message can have 256 of them. */
	static final int MAX_VISIBLE_FILES = 10;

	private AttachmentList() { }

	/** @param attachments May be null. */
	static List<Item> getItems(Attachment[] attachments) {
		final List<Item> result = new ArrayList<Item>();
		if(attachments != null) {
			for(Attachment attachment : attachments)
				result.add(new Item(attachment.getURI(), attachment.getMIMEType().toString(), attachment.getSize()));
		}
		return result;
	}

	/**
	 * Adds the block if there are files. It is closed at first, like the headers of the message.
	 *
	 * @param downloadForm Adds a form for {@link #addDownloadParameters(HTMLNode, File)} to the given node and returns it. Null if the files
	 *     can not be downloaded, because they are not inserted yet.
	 * @param previews Of the page, null if no pictures shall be shown.
	 */
	static void addTo(HTMLNode parent, List<Item> files, BaseL10n l10n, Function<HTMLNode, HTMLNode> downloadForm, PicturePreviews previews) {
		if(files.isEmpty())
			return;

		final HTMLNode block = parent.addChild("details", "class", "attachments");
		// The title of the message is an h2
		final HTMLNode title = block.addChild("summary").addChild("h3");
		Icon.Attachment.addTo(title);
		title.addChild("#", l10n.getString("AttachmentList.Title", "count", Integer.toString(files.size())));

		// One form for all: The button which is pressed sends the key
		final HTMLNode content = downloadForm != null ? downloadForm.apply(block) : block;
		addFiles(content, files.subList(0, Math.min(files.size(), MAX_VISIBLE_FILES)), l10n, downloadForm != null);
		if(files.size() > MAX_VISIBLE_FILES) {
			final HTMLNode rest = content.addChild("details");
			rest.addChild("summary", l10n.getString("AttachmentList.More", "count", Integer.toString(files.size() - MAX_VISIBLE_FILES)));
			addFiles(rest, files.subList(MAX_VISIBLE_FILES, files.size()), l10n, downloadForm != null);
		}
		if(downloadForm != null)
			addFilterChoice(content, l10n);
		if(previews != null)
			previews.addTo(block, files, l10n);
		if(downloadForm != null)
			block.addChild("p", "class", "secondary", l10n.getString("AttachmentList.Warning"));
	}

	/**
	 * Adds a paper clip with the number of attached files, for lists of messages. Adds nothing if there are none.
	 *
	 * @param parent Contains the link to the message, after which the paper clip is shown.
	 */
	static void addCount(HTMLNode parent, int count, BaseL10n l10n) {
		if(count <= 0)
			return;

		final String text = l10n.getString("AttachmentList.Count", "count", Integer.toString(count));
		parent.addChild("#", " ");
		final HTMLNode node = parent.addChild("span", new String[] { "class", "role", "aria-label", "title" },
			new String[] { "attachment-count secondary", "img", text, text });
		Icon.Attachment.addTo(node);
		node.addChild("#", Integer.toString(count));
	}

	private static void addFiles(HTMLNode parent, List<Item> files, BaseL10n l10n, boolean canDownload) {
		// Some browsers do not tell screen readers that it is a list if it has no visible markers
		final HTMLNode list = parent.addChild("ul", "role", "list");
		for(Item file : files) {
			final HTMLNode row = list.addChild("li");
			final Kind kind = Kind.of(file.mMIMEType);
			kind.mIcon.addTo(row);

			final String name = file.mName != null ? file.mName : l10n.getString("AttachmentList.NoName");
			final HTMLNode text = row.addChild("span", "class", "file");
			final String address = file.mURI != null ? KeyLink.getAddress(file.mURI) : null;
			// The filter of FProxy is used, see above
			final HTMLNode nameNode = address != null ? text.addChild("a", new String[] { "class", "href", "title" },
				new String[] { "name", address, l10n.getString("AttachmentList.Open") }) : text.addChild("span", "class", "name");
			nameNode.addChild("bdi", name); // Names which are written from right to left do not change the order of the texts around them

			text.addChild("#", " ");
			text.addChild("span", "class", "secondary", l10n.getString("AttachmentList.Details", new String[] { "kind", "type", "size" },
				new String[] { l10n.getString("AttachmentList.Kind." + kind), file.mMIMEType, formatSize(file.mSize, l10n) }));

			if(canDownload && address != null)
				row.addChild("button", new String[] { "type", "name", "value", "aria-label" }, new String[] { "submit", "key", file.mURI.toString(),
					l10n.getString("AttachmentList.DownloadFile", "name", name) }, l10n.getString("AttachmentList.Download"));
		}
	}

	/**
	 * The node only filters a download if this box is checked. It always is when the page is loaded: "autocomplete" prevents that the browser
	 * remembers that the user did not want the filter for another file.
	 */
	private static void addFilterChoice(HTMLNode form, BaseL10n l10n) {
		final HTMLNode choice = form.addChild("p");
		final HTMLNode label = choice.addChild("label");
		label.addChild("input", new String[] { "type", "name", "value", "checked", "autocomplete" },
			new String[] { "checkbox", "filterData", "filterData", "checked", "off" });
		label.addChild("#", " " + l10n.getString("AttachmentList.Filter"));
		choice.addChild("#", " ");
		choice.addChild("span", "class", "secondary", l10n.getString("AttachmentList.FilterNote"));
	}

	static String formatSize(long size, BaseL10n l10n) {
		return size >= 0 ? SizeUtil.formatSize(size) : l10n.getString("AttachmentList.UnknownSize");
	}

	/**
	 * Fills the form which adds the file, whose key the button sends, to the downloads of the node: the same parameters as those of the
	 * form which FProxy shows for a large file. Without the one for the filter, which the user can choose.
	 *
	 * @param directory Where the node saves the file, null to keep it in the temporary files of the node, which are encrypted.
	 */
	static HTMLNode addDownloadParameters(HTMLNode form, File directory) {
		addHidden(form, "download", "download");
		addHidden(form, "persistence", "forever");
		addHidden(form, "return-type", directory != null ? "disk" : "direct");
		if(directory != null)
			addHidden(form, "path", directory.getAbsolutePath());
		return form;
	}

	private static void addHidden(HTMLNode form, String name, String value) {
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", name, value });
	}
}
