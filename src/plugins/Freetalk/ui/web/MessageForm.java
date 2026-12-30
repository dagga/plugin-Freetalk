/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import plugins.Freetalk.Message;
import plugins.Freetalk.ui.web.ThreadPage.MessageNodes;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;

/**
 * The form for a new message, used by {@link NewThreadPage} and {@link NewReplyPage}: It looks like a message on the {@link ThreadPage}, whose
 * title and text can be edited. {@link PreviewPane} shows the message in the same frame.
 */
final class MessageForm {

	/** The class of the frame, in addition to those of a message. */
	private static final String CSS_CLASS = "message-form";

	private final BaseL10n mL10n;
	private final MessageNodes mNodes;

	/**
	 * Adds the frame with the author, the subject and the text.
	 *
	 * @param form What was added to it before is above the frame.
	 * @param subjectName The name and ID of the field with the subject.
	 * @param textName The name and ID of the field with the text.
	 */
	MessageForm(HTMLNode form, BaseL10n l10n, String authorID, String authorName, String subjectName, String subject, String textName, String text) {
		mL10n = l10n;
		mNodes = addFrame(form, CSS_CLASS, authorID, authorName);

		mNodes.title.addChild("label", "for", subjectName, l10n.getString("NewReplyPage.ReplyBox.Subject"));
		mNodes.title.addChild("input", new String[] { "type", "name", "id", "class", "maxlength", "value" },
			new String[] { "text", subjectName, subjectName, "message-subject", Integer.toString(Message.MAX_MESSAGE_TITLE_TEXT_LENGTH), subject });

		mNodes.body.addChild("label", "for", textName, l10n.getString("NewReplyPage.ReplyBox.Text"));
		// Browsers without CSS use the size of the attributes
		mNodes.body.addChild("textarea", new String[] { "name", "id", "class", "cols", "rows" },
			new String[] { textName, textName, "message-text", "80", "20" }, text);
	}

	/** Adds an empty message with its author. */
	private static MessageNodes addFrame(HTMLNode parent, String cssClass, String authorID, String authorName) {
		final HTMLNode frame = parent.addChild("div", "class", "message post " + cssClass);
		final HTMLNode author = frame.addChild("div", "class", "author");
		// Not a link as on the thread page: The user would lose the text
		final HTMLNode line = author.addChild("div", "class", "avatar-and-name");
		Avatar.addTo(line, authorID);
		line.addChild("span", "class", "identity-link").addChild("abbr", "title", authorID).addChild("span", "class", "name", authorName);
		final HTMLNode main = frame.addChild("div", "class", "message-main");
		return new MessageNodes(author, main, main.addChild("div", "class", "title"), main.addChild("div", "class", "body"));
	}

	/** Adds a heading above a form or a preview, as large as the headings of the page. */
	static void addHeading(HTMLNode parent, String text) {
		parent.addChild("h" + WebPageImpl.BOX_HEADING_LEVEL, "class", "form-heading", text);
	}

	/**
	 * Adds a part of the form below the text, with a line above it.
	 *
	 * @param headingID The ID of the heading, which can name a group of controls, see {@link WebPageImpl#addRadioGroup(HTMLNode, String)}.
	 */
	HTMLNode addSection(String title, String headingID) {
		final HTMLNode section = mNodes.main.addChild("div", "class", "form-section");
		section.addChild("h" + WebPageImpl.INNER_BOX_HEADING_LEVEL, new String[] { "id", "class" }, new String[] { headingID, "section-title" }, title);
		return section;
	}

	/**
	 * Adds the files. They must be after the other fields, see {@link AttachmentForm#isSet(String)}, but before the buttons.
	 *
	 * @param uri The one of the form.
	 * @param showErrors False if the page shows them somewhere else.
	 */
	void addAttachments(AttachmentForm attachments, String uri, boolean showErrors) {
		attachments.addTo(mNodes.main, uri, showErrors);
	}

	/** Adds the help for the formatting, closed, and below it the row with the buttons which send the message and show the preview. */
	void addButtons(String sendName, String sendText) {
		final HTMLNode help = mNodes.main.addChild("details", "class", "markdown-help");
		help.addChild("summary", mL10n.getString("NewReplyPage.MarkdownHelp.Header"));
		NewReplyPage.addMarkdownHelp(help, mL10n);

		final HTMLNode buttons = ThreadPage.addActions(mNodes);
		buttons.addChild("input", new String[] { "type", "name", "value", "class" }, new String[] { "submit", sendName, sendText, "main-button" });
		buttons.addChild(PreviewPane.createPreviewButton(mL10n, "CreatePreview"));
	}

	/** Adds the frame of a preview: a message as on the {@link ThreadPage}, without its text. */
	static MessageNodes addPreview(HTMLNode parent, BaseL10n l10n, String authorID, String authorName, String subject) {
		addHeading(parent, l10n.getString("PreviewPane.Button.Preview"));
		final MessageNodes nodes = addFrame(parent, "message-preview", authorID, authorName);
		nodes.title.addChild("h" + WebPageImpl.INNER_BOX_HEADING_LEVEL, "class", "text", subject);
		return nodes;
	}
}
