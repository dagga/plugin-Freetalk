/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import plugins.Freetalk.Message.Attachment;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.SizeUtil;

/**
 * The block with the attached files, below the text of a message.
 *
 * The author of the message chose the name, the type and the size of each file, so they can be wrong. They are only shown, nothing depends on
 * them, and FProxy never gets the type from here: It uses the one of the file itself.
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
			mName = name != null ? cleanName(name) : null;
			mMIMEType = mimeType;
			mSize = size;
		}

		/** A file which is in Freenet. */
		Item(FreenetURI uri, String mimeType, long size) {
			this(uri, getName(uri), mimeType, size);
		}

		/** A file which is not inserted yet. */
		Item(String name, String mimeType, long size) {
			this(null, name, mimeType, size);
		}
	}

	/** More files are hidden until the user opens the rest of the list: A message can have 256 of them. */
	static final int MAX_VISIBLE_FILES = 10;

	/** In characters. Longer names are cut in the middle. */
	static final int MAX_NAME_LENGTH = 100;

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
	 * The last part of the address. Not {@link FreenetURI#getPreferredFilename()}: It replaces the characters which the file system does not
	 * support, on Windows with an older Java all Hebrew ones, for example.
	 *
	 * @return Null if the address does not contain a name.
	 */
	private static String getName(FreenetURI uri) {
		final List<String> parts = getParts(uri);
		for(int i = parts.size() - 1; i >= 0; --i) {
			if(cleanName(parts.get(i)) != null)
				return parts.get(i);
		}
		return null;
	}

	/** @return The parts of the address after the key. */
	private static List<String> getParts(FreenetURI uri) {
		final List<String> parts = new ArrayList<String>();
		if(uri.getDocName() != null)
			parts.add(uri.getDocName());
		if(uri.getAllMetaStrings() != null)
			parts.addAll(Arrays.asList(uri.getAllMetaStrings()));
		return parts;
	}

	/**
	 * Removes the characters which are not visible: Those which change the direction of the text can show "photo[RLO]gnp.exe" as
	 * "photoexe.png". Cuts a long name in the middle, because the end tells what the file is.
	 *
	 * @return Null if nothing remains.
	 */
	static String cleanName(String name) {
		final int[] characters = name.codePoints().filter(c -> {
			switch(Character.getType(c)) {
				case Character.CONTROL:
				case Character.FORMAT:
				case Character.SURROGATE:
				case Character.LINE_SEPARATOR:
				case Character.PARAGRAPH_SEPARATOR:
				case Character.UNASSIGNED:
					return false;
				default:
					return true;
			}
		}).toArray();

		final String result;
		if(characters.length > MAX_NAME_LENGTH) {
			final int end = MAX_NAME_LENGTH / 3;
			final int start = MAX_NAME_LENGTH - end - 1;
			result = new String(characters, 0, start) + "\u2026" + new String(characters, characters.length - end, end);
		} else
			result = new String(characters, 0, characters.length);
		return result.trim().isEmpty() ? null : result.trim();
	}

	/**
	 * A browser removes "/a/.." from an address: "/KSK@a/../../config/" would not be a link to a file in Freenet, but to another page of
	 * the node.
	 */
	static boolean isLinkable(FreenetURI uri) {
		final List<String> parts = getParts(uri);
		return !parts.contains(".") && !parts.contains("..");
	}

	/**
	 * Adds the block if there are files.
	 *
	 * @param downloadForm Adds a form for {@link #addDownloadParameters(HTMLNode, File)} to the given node and returns it. Null if the files
	 *     can not be downloaded, because they are not inserted yet.
	 */
	static void addTo(HTMLNode parent, List<Item> files, BaseL10n l10n, Function<HTMLNode, HTMLNode> downloadForm) {
		if(files.isEmpty())
			return;

		final HTMLNode block = parent.addChild("div", "class", "attachments");
		// The title of the message is an h2
		final HTMLNode title = block.addChild("h3");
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
			final boolean isLink = file.mURI != null && isLinkable(file.mURI);
			// The filter of FProxy is used, see above
			final HTMLNode nameNode = isLink ? text.addChild("a", new String[] { "class", "href", "title" },
				new String[] { "name", "/" + file.mURI.toString(), l10n.getString("AttachmentList.Open") }) : text.addChild("span", "class", "name");
			nameNode.addChild("bdi", name); // Names which are written from right to left do not change the order of the texts around them

			text.addChild("#", " ");
			text.addChild("span", "class", "secondary", l10n.getString("AttachmentList.Details", new String[] { "kind", "type", "size" },
				new String[] { l10n.getString("AttachmentList.Kind." + kind), file.mMIMEType, formatSize(file.mSize, l10n) }));

			if(canDownload && isLink)
				row.addChild("button", new String[] { "type", "name", "value", "aria-label" }, new String[] { "submit", "key", file.mURI.toString(),
					l10n.getString("AttachmentList.DownloadFile", "name", name) }, l10n.getString("AttachmentList.Download"));
		}
	}

	static String formatSize(long size, BaseL10n l10n) {
		return size >= 0 ? SizeUtil.formatSize(size) : l10n.getString("AttachmentList.UnknownSize");
	}

	/**
	 * Fills the form which adds the file, whose key the button sends, to the downloads of the node: the same parameters as those of the
	 * form which FProxy shows for a large file.
	 *
	 * @param directory Where the node saves the file, null to keep it in the temporary files of the node, which are encrypted.
	 */
	static HTMLNode addDownloadParameters(HTMLNode form, File directory) {
		addHidden(form, "download", "download");
		addHidden(form, "persistence", "forever");
		addHidden(form, "filterData", "filterData");
		addHidden(form, "return-type", directory != null ? "disk" : "direct");
		if(directory != null)
			addHidden(form, "path", directory.getAbsolutePath());
		return form;
	}

	private static void addHidden(HTMLNode form, String name, String value) {
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", name, value });
	}
}
