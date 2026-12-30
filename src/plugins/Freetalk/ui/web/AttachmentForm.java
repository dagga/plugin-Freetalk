/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import freenet.client.DefaultMIMETypes;
import freenet.keys.ClientCHK;
import freenet.keys.ClientSSK;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;
import plugins.Freetalk.AttachmentDrafts;
import plugins.Freetalk.AttachmentFiles;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.PictureMetadata;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.ui.AttachmentName;
import plugins.Freetalk.util.MimeType;
import plugins.Freetalk.util.MimeTypeParseException;

/**
 * The part of the forms for new messages, {@link NewThreadPage} and {@link NewReplyPage}, in which the user chooses the files to attach.
 *
 * It works without JavaScript: Each button of the form sends the newly chosen files, too. They are stored at once and get a hidden field in the next
 * page, see {@link AttachmentDrafts}. So they are only uploaded once.
 */
final class AttachmentForm {

	/** The hidden fields for the files which were received already, and for the keys. */
	static final String ATTACHED_FILE = "AttachedFile";

	/** A hidden field, see {@link AttachmentDrafts#addSentForm(String)}. */
	static final String FORM_ID = "FormID";

	/** If it is checked the metadata of pictures are not removed. Must be before the files in the form, because they are stored while it is read. */
	static final String KEEP_METADATA = "KeepMetadata";

	/** Where the user chooses files. */
	static final String NEW_FILES = "NewFiles";

	/** Where the user enters the keys of files which are in Freenet already, one per line. */
	static final String NEW_KEYS = "NewKeys";

	static final String ATTACH_BUTTON = "Attach";

	/** The value of this button is the one of the hidden field. */
	static final String REMOVE_BUTTON = "RemoveAttachment";

	/** The ID of the block. */
	static final String BOX_ID = "Attachments";

	/** Posts the message. */
	interface Sender {
		void send(List<OutgoingAttachment> attachments) throws Exception;
	}

	private final Freetalk mFreetalk;
	private final AttachmentFiles mFiles;
	private final AttachmentDrafts mDrafts;
	private final String mOwnerID;
	private final HTTPRequest mRequest;
	private final BaseL10n mL10n;

	/** Null if the form did not contain it. */
	private String mFormID = null;

	/** The names of the fields which are not files. */
	private final Set<String> mFields = new HashSet<String>();

	/** Key = value of the hidden field. */
	private final Map<String, OutgoingAttachment> mAttachments = new LinkedHashMap<String, OutgoingAttachment>();

	/** The lines of {@link #NEW_KEYS} which were not accepted. The user can correct them. */
	private final List<String> mWrongKeys = new ArrayList<String>();

	/** Without duplicates: Several files can have the same problem. */
	private final Set<String> mErrors = new LinkedHashSet<String>();

	/**
	 * Stores the files which the form contains, which can take long: No lock must be held.
	 *
	 * @param request If it is not the form, there are no attachments.
	 */
	AttachmentForm(Freetalk freetalk, OwnIdentity author, HTTPRequest request, BaseL10n l10n) {
		mFreetalk = freetalk;
		mFiles = freetalk.getAttachmentFiles();
		mDrafts = freetalk.getAttachmentDrafts();
		mOwnerID = author.getID();
		mRequest = request;
		mL10n = l10n;
		if(!"POST".equals(request.getMethod()))
			return;

		try {
			MultipartReader.read(request, new MultipartReader.Handler() {
				@Override public void onField(String name, String value) {
					mFields.add(name);
					if(name.equals(ATTACHED_FILE)) {
						if(value.indexOf('@') == -1) // Not a key
							addKnownFile(value);
						else
							addKey(value);
					} else if(name.equals(NEW_KEYS))
						Pattern.compile("\\s*[\\r\\n]\\s*").splitAsStream(value.trim()).filter(key -> !key.isEmpty()).forEach(key -> addKey(key));
					else if(name.equals(REMOVE_BUTTON))
						remove(value);
					else if(name.equals(FORM_ID))
						mFormID = value;
				}

				@Override public void onFile(String name, String filename, InputStream content) {
					if(name.equals(NEW_FILES) && !filename.isEmpty()) // Empty if the user did not choose one
						addNewFile(OutgoingAttachment.cleanFilename(filename), content);
				}
			});
		} catch(IOException e) {
			Logger.error(this, "Cannot read the form", e);
			addError("Incomplete");
		}
	}

	/** @return True if the form contained the given button or field. Unlike {@link HTTPRequest#isPartSet(String)} it finds those after the files. */
	boolean isSet(String name) {
		return mFields.contains(name) || mRequest.isPartSet(name);
	}

	private void addError(String key) {
		mErrors.add(mL10n.getString("AttachmentForm.Error." + key));
	}

	private void addFileError(String key, String filename) {
		mErrors.add(mL10n.getString("AttachmentForm.Error." + key, new String[] { "file", "limit" }, new String[] { filename,
			key.equals("TooMany") ? Integer.toString(OutgoingAttachment.MAX_ATTACHMENTS)
			: formatLimit(key.equals("TooLarge") ? OutgoingAttachment.MAX_FILE_SIZE : OutgoingAttachment.MAX_SIZE_OF_ALL_FILES) }));
	}

	/** Without the decimals of {@link AttachmentList#formatSize(long, BaseL10n)}. */
	private static String formatLimit(long size) {
		return size / (1024 * 1024) + " MiB";
	}

	private void addKnownFile(String storedFile) {
		final OutgoingAttachment attachment = mDrafts.get(mOwnerID, storedFile);
		if(attachment != null) {
			if(mAttachments.size() < OutgoingAttachment.MAX_ATTACHMENTS) // More are only possible if the form was changed
				mAttachments.put(storedFile, attachment);
		} else if(mDrafts.wasSent(mOwnerID, storedFile))
			addError("SentAlready");
		else
			addError("NotAvailable");
	}

	/** @param key What the user entered. */
	private void addKey(String key) {
		final FreenetURI uri = parseKey(key);
		if(uri == null) {
			// The message is not too long to be understood if the user entered something else
			mErrors.add(mL10n.getString("AttachmentForm.Error.WrongKey", "key", AttachmentName.clean(key)));
			mWrongKeys.add(key);
			return;
		}

		final String name = AttachmentName.get(uri);
		if(mAttachments.containsKey(uri.toString()))
			return;
		if(mAttachments.size() >= OutgoingAttachment.MAX_ATTACHMENTS) {
			addFileError("TooMany", name != null ? name : AttachmentName.clean(key));
			return;
		}
		try {
			mAttachments.put(uri.toString(), new OutgoingAttachment(uri,
				new MimeType(name != null ? DefaultMIMETypes.guessMIMEType(name, false) : DefaultMIMETypes.DEFAULT_MIME_TYPE), -1));
		} catch(MimeTypeParseException e) {
			throw new RuntimeException(e); // MimeType knows all types of DefaultMIMETypes
		}
	}

	/**
	 * Only accepts keys whose content cannot change after the message is sent: Everybody can insert something else with a KSK, and an USK is a whole
	 * site. An SSK for inserts is refused, too: It would tell the private key of the user to everybody.
	 *
	 * @param key Can have the address of the node before it, if the user copied it from the browser.
	 * @return Null if the key is not accepted.
	 */
	static FreenetURI parseKey(String key) {
		try {
			final FreenetURI uri = new FreenetURI(key);
			if(uri.isCHK())
				new ClientCHK(uri); // Throws if a part is missing
			else if(uri.isSSK())
				new ClientSSK(uri); // Same, and if it is one for inserts
			else
				return null;
			return KeyLink.getAddress(uri) != null ? uri : null;
		} catch(MalformedURLException e) {
			return null;
		}
	}

	private void addNewFile(String filename, InputStream content) {
		if(mAttachments.size() >= OutgoingAttachment.MAX_ATTACHMENTS) {
			addFileError("TooMany", filename);
			return;
		}

		long freeSize = OutgoingAttachment.MAX_SIZE_OF_ALL_FILES;
		for(OutgoingAttachment attachment : mAttachments.values()) {
			if(!attachment.wasInserted())
				freeSize -= attachment.getSize();
		}

		String storedFile = null;
		boolean isAccepted = false;
		try {
			// Not the type which the browser sent: It depends on the programs which the user has installed
			final MimeType mimeType = new MimeType(DefaultMIMETypes.guessMIMEType(filename, false));
			final long maximalSize = Math.max(0, Math.min(OutgoingAttachment.MAX_FILE_SIZE, freeSize));
			storedFile = mFields.contains(KEEP_METADATA) ? mFiles.store(content, maximalSize)
				: mFiles.storeWithoutMetadata(content, mimeType, maximalSize);
			final long size = mFiles.getSize(storedFile);
			if(size == 0) {
				addFileError("Empty", filename);
				return;
			}
			mDrafts.add(mOwnerID, storedFile, filename, mimeType, size);
			isAccepted = true;
			mAttachments.put(storedFile, mDrafts.get(mOwnerID, storedFile));
		} catch(InvalidParameterException e) {
			addFileError(freeSize >= OutgoingAttachment.MAX_FILE_SIZE ? "TooLarge" : "TooLargeTogether", filename);
		} catch(PictureMetadata.UnreadablePictureException e) {
			Logger.normal(this, "Cannot remove the metadata of an attached file", e);
			addFileError("Metadata", filename);
		} catch(IOException | MimeTypeParseException e) {
			Logger.error(this, "Cannot store an attached file", e);
			mErrors.add(mL10n.getString("AttachmentForm.Error.NotStored", new String[] { "file", "error" },
				new String[] { filename, String.valueOf(e.getMessage()) }));
		} finally {
			if(storedFile != null && !isAccepted)
				mFiles.delete(storedFile);
		}
	}

	private void remove(String storedFile) {
		mDrafts.remove(mOwnerID, storedFile);
		mAttachments.remove(storedFile);
	}

	/** @return True if a file was not accepted: The message must not be sent, because the user expects that it has the file. */
	boolean hasErrors() {
		return !mErrors.isEmpty();
	}

	Collection<OutgoingAttachment> getAttachments() {
		return mAttachments.values();
	}

	/** @return The attachments for {@link PreviewPane}. */
	List<AttachmentList.Item> getPreview() {
		final List<AttachmentList.Item> result = new ArrayList<AttachmentList.Item>();
		for(OutgoingAttachment attachment : mAttachments.values())
			result.add(getItem(attachment));
		return result;
	}

	private static AttachmentList.Item getItem(OutgoingAttachment attachment) {
		final String type = attachment.getMIMEType().toString();
		return attachment.wasInserted() ? new AttachmentList.Item(attachment.getURI(), type, attachment.getSize())
			: new AttachmentList.Item(attachment.getFilename(), type, attachment.getSize());
	}

	/** Posts the message with the attachments. If this throws, the form still has them. */
	void send(Sender sender) throws Exception {
		if(mAttachments.isEmpty()) {
			sender.send(new ArrayList<OutgoingAttachment>());
			return;
		}

		if(mFormID != null && !mDrafts.addSentForm(mFormID))
			throw new Exception(mL10n.getString("AttachmentForm.Error.FormSentAlready"));

		final List<String> storedFiles = new ArrayList<String>();
		for(OutgoingAttachment attachment : mAttachments.values()) {
			if(!attachment.wasInserted())
				storedFiles.add(attachment.getStoredFile());
		}
		boolean wasSent = false;
		try {
			if(!mDrafts.take(mOwnerID, storedFiles)) {
				storedFiles.clear();
				throw new Exception(mL10n.getString("AttachmentForm.Error.SentAlready")); // Another thread was faster
			}
			sender.send(new ArrayList<OutgoingAttachment>(mAttachments.values()));
			wasSent = true;
		} finally {
			if(!wasSent) {
				// It could also have failed after the message was stored
				final boolean isPosted = storedFiles.removeIf(file -> mFreetalk.getMessageManager().isAttachedFile(file));
				mDrafts.giveBack(storedFiles);
				if(mFormID != null && !isPosted)
					mDrafts.removeSentForm(mFormID);
			}
		}
	}

	/** Adds the reasons why files were not accepted. */
	void addErrors(HTMLNode parent) {
		if(mErrors.isEmpty())
			return;
		final HTMLNode errors = parent.addChild("div", new String[] { "class", "role" }, new String[] { "form-error", "alert" });
		for(String error : mErrors)
			errors.addChild("p", error);
	}

	/**
	 * Must be called first after the form was created. If the user presses the enter key in a text field, browsers press the first button of the form,
	 * which would remove a file.
	 *
	 * @param name The button which sends the message.
	 */
	static void addDefaultButton(HTMLNode form, String name) {
		form.addChild("input", new String[] { "type", "name", "value", "hidden" }, new String[] { "submit", name, "", "hidden" });
	}

	/**
	 * Adds the block with the list of the files and the controls to change it. It is closed as long as there is nothing to see in it, like the
	 * attachments of a message.
	 *
	 * @param uri The one of the form.
	 * @param showErrors False if the page shows them somewhere else.
	 */
	void addTo(HTMLNode parent, String uri, boolean showErrors) {
		final HTMLNode box = parent.addChild("details", new String[] { "class", "id" }, new String[] { "attachments attachment-form", BOX_ID });
		if(!mAttachments.isEmpty() || hasErrors())
			box.addAttribute("open", "open");
		final HTMLNode title = box.addChild("summary").addChild("h" + WebPageImpl.INNER_BOX_HEADING_LEVEL);
		Icon.Attachment.addTo(title);
		title.addChild("#", mAttachments.isEmpty() ? mL10n.getString("AttachmentForm.Header")
			: mL10n.getString("AttachmentList.Title", "count", Integer.toString(mAttachments.size())));

		if(showErrors)
			addErrors(box);

		box.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", FORM_ID, UUID.randomUUID().toString() });

		// The page is loaded again: Show this part of it, not its start
		final String target = uri + "#" + BOX_ID;
		if(!mAttachments.isEmpty()) {
			final HTMLNode list = box.addChild("ul", new String[] { "class", "role" }, new String[] { "attached-files", "list" });
			for(Map.Entry<String, OutgoingAttachment> entry : mAttachments.entrySet()) {
				final AttachmentList.Item file = getItem(entry.getValue());
				final String name = file.mName != null ? file.mName : mL10n.getString("AttachmentList.NoName");
				final HTMLNode item = list.addChild("li");
				item.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", ATTACHED_FILE, entry.getKey() });
				AttachmentList.Kind.of(file.mMIMEType).mIcon.addTo(item);
				final HTMLNode text = item.addChild("span", "class", "file");
				text.addChild("bdi", name);
				text.addChild("#", " ");
				text.addChild("span", "class", "secondary", AttachmentList.formatSize(file.mSize, mL10n));
				item.addChild("button", new String[] { "type", "name", "value", "formaction", "aria-label" },
					new String[] { "submit", REMOVE_BUTTON, entry.getKey(), target,
						mL10n.getString("AttachmentForm.RemoveFile", "file", name) },
					mL10n.getString("AttachmentForm.Remove"));
			}
		}

		if(mAttachments.size() < OutgoingAttachment.MAX_ATTACHMENTS) {
			// Never checked when the page is loaded: Otherwise the user could forget it, and publish the metadata of the next file
			final HTMLNode metadata = box.addChild("p");
			metadata.addChild("input", new String[] { "type", "name", "id", "aria-describedby" },
				new String[] { "checkbox", KEEP_METADATA, KEEP_METADATA, KEEP_METADATA + "Note" });
			metadata.addChild("#", " ");
			metadata.addChild("label", "for", KEEP_METADATA, mL10n.getString("AttachmentForm.KeepMetadata"));

			final HTMLNode choice = box.addChild("p", "class", "file-choice");
			choice.addChild("label", "for", NEW_FILES, mL10n.getString("AttachmentForm.Choose"));
			choice.addChild("#", " ");
			choice.addChild("input", new String[] { "type", "name", "id", "multiple", "aria-describedby" },
				new String[] { "file", NEW_FILES, NEW_FILES, "multiple", BOX_ID + "Limits" });

			choice.addChild("button", new String[] { "type", "name", "value", "formaction" },
				new String[] { "submit", ATTACH_BUTTON, "Attach", target }, mL10n.getString("AttachmentForm.Attach"));

			final HTMLNode keys = box.addChild("details", "class", "key-choice");
			if(!mWrongKeys.isEmpty())
				keys.addAttribute("open", "open");
			keys.addChild("summary", mL10n.getString("AttachmentForm.KeysTitle"));
			keys.addChild("label", "for", NEW_KEYS, mL10n.getString("AttachmentForm.Keys"));
			// Several lines, also because the enter key in a field with one line would send the message
			keys.addChild("textarea", new String[] { "name", "id", "class", "cols", "rows", "spellcheck" },
				new String[] { NEW_KEYS, NEW_KEYS, "attached-keys", "80", "2", "false" }, String.join("\n", mWrongKeys));

			keys.addChild("button", new String[] { "type", "name", "value", "formaction" },
				new String[] { "submit", ATTACH_BUTTON, "Attach", target }, mL10n.getString("AttachmentForm.Attach"));
		}
		box.addChild("p", new String[] { "class", "id" }, new String[] { "secondary", BOX_ID + "Limits" }, mL10n.getString("AttachmentForm.Limits",
			new String[] { "count", "size", "sum" }, new String[] { Integer.toString(OutgoingAttachment.MAX_ATTACHMENTS),
				formatLimit(OutgoingAttachment.MAX_FILE_SIZE), formatLimit(OutgoingAttachment.MAX_SIZE_OF_ALL_FILES) }));
		box.addChild("p", new String[] { "class", "id" }, new String[] { "secondary", KEEP_METADATA + "Note" },
			mL10n.getString("AttachmentForm.Metadata"));
		box.addChild("p", "class", "secondary", mL10n.getString("AttachmentForm.Warning"));
	}

	/** Tells after the message was posted that it waits for its files. */
	void addWaitingNote(HTMLNode parent) {
		if(mAttachments.values().stream().anyMatch(attachment -> !attachment.wasInserted())) {
			mL10n.addL10nSubstitution(parent.addChild("p"), "AttachmentForm.Waiting", new String[] { "link" },
				new HTMLNode[] { HTMLNode.link(OutboxPage.getURI()) });
		}
	}
}
