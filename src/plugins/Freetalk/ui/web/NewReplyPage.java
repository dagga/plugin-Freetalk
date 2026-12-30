/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.HashSet;

import plugins.Freetalk.Board;
import plugins.Freetalk.Identity;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.MessageURI;
import plugins.Freetalk.Quoting;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardThreadLink;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.MessageNotFetchedException;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageRatingException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotTrustedException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

public class NewReplyPage extends WebPageImpl {

	public static final byte INCREASE_TRUST_VALUE = 1;

	public static final byte DECREASE_TRUST_VALUE = -1;


	private final SubscribedBoard mBoard;
	private final BoardThreadLink mParentThread;
	private final Message mParentMessage;

	public NewReplyPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n)
	throws NoSuchBoardException, NoSuchMessageException {
		super(myWebInterface, viewer, request, _baseL10n);
		mBoard = mFreetalk.getMessageManager().getSubscription(mOwnIdentity, request.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH));

		mParentThread = mBoard.getThreadLink(request.getPartAsStringFailsafe("ParentThreadID", 128));
		mParentMessage = mFreetalk.getMessageManager().get(request.getPartAsStringFailsafe("ParentMessageID", 128)); /* TODO: adapt to maximal ID length when it has been decided */
	}

	@Override public void make() {
		makeBreadcrumbs();

		final AttachmentForm attachments = new AttachmentForm(mFreetalk, mOwnIdentity, mRequest, l10n());
		// Not mRequest.isPartSet() for the buttons: They are after the files
		final boolean isPreview = attachments.isSet("CreatePreview");
		if((attachments.isSet("CreateReply") || isPreview) && mRequest.getMethod().equals("POST")) {
			HashSet<Board> boards = new HashSet<Board>();
			boards.add(mBoard.getParentBoard());

			String replySubject = "";
			String replyText = "";
			byte selectedMessageRating = 0;

			try {
				 replySubject = mRequest.getPartAsStringFailsafe("ReplySubject", Message.MAX_MESSAGE_TITLE_TEXT_LENGTH * 2);
				 replyText = mRequest.getPartAsStringFailsafe("ReplyText", Message.MAX_MESSAGE_TEXT_LENGTH * 2);
				 selectedMessageRating = getMessageRating(mRequest);

				if(replySubject.length() > Message.MAX_MESSAGE_TITLE_TEXT_LENGTH)
					throw new Exception(l10n().getString("Common.Message.Subject.TooLong", "limit", Integer.toString(Message.MAX_MESSAGE_TITLE_TEXT_LENGTH)));

				if(replyText.length() > Message.MAX_MESSAGE_TEXT_LENGTH)
					throw new Exception(l10n().getString("Common.Message.Text.TooLong", "limit", Integer.toString(Message.MAX_MESSAGE_TEXT_LENGTH)));

				if (isPreview) {
					addFileErrorBox(attachments, "AttachmentForm.Errors");
					mContentNode.addChild(new PreviewPane(mWebInterface, mOwnIdentity, mRequest, replySubject, replyText, attachments.getPreview()).get());
					makeNewReplyPage(replySubject, replyText, selectedMessageRating, attachments, false);
				}
				else if(attachments.hasErrors()) {
					addFileErrorBox(attachments, "NewReplyPage.ReplyFailed.Header");
					makeNewReplyPage(replySubject, replyText, selectedMessageRating, attachments, false);
				}
				else {
				final MessageURI parentThreadURI = getParentThreadURI();

				// We do not always use the thread URI of the parent message because it might be the thread itself, then getThreadURI() will fail - threads have none.
				// Further, we cannot do "parentThreadURI = mParentMessage.isThread() ? mParentMessage.getURI() : mParentMessage.getThreadURI()" because
				// the parent thread might be a forked thread, i.e. isThread() will return false and getThreadURI() will return the URI of the original thread
				// - the replies would go to the original thread instead of to the forked one where they actually should go to.

				final String subject = replySubject;
				final String text = replyText;
				attachments.send(files -> mFreetalk.getMessageManager().postMessageWithFiles(parentThreadURI,
						mParentMessage, boards, mBoard.getParentBoard(), mOwnIdentity, subject, null, text, files));

				HTMLNode successBox = addContentBox(l10n().getString("NewReplyPage.ReplyCreated.Header"));
				successBox.addChild("p", l10n().getString("NewReplyPage.ReplyCreated.Text"));
				attachments.addWaitingNote(successBox);

				HTMLNode aChild = successBox.addChild("#");
                l10n().addL10nSubstitution(
                        aChild, 
                        "NewReplyPage.ReplyCreated.BackToParentThread",
                        new String[] { "link" }, 
                        new HTMLNode[] { HTMLNode.link(ThreadPage.getURI(mBoard, mParentThread)) });

				successBox.addChild("br");

				aChild = successBox.addChild("#");
                l10n().addL10nSubstitution(
                        aChild, 
                        "NewReplyPage.ReplyCreated.BackToBoard",
                        new String[] { "link", "boardname"}, 
                        new HTMLNode[] { HTMLNode.link(BoardPage.getURI(mBoard)), HTMLNode.text(mBoard.getName()) });

				rateMessage(selectedMessageRating); // Handles the case where no rating is desired
				}
			} catch (Exception e) {
				HTMLNode alertBox = addAlertBox(l10n().getString("NewReplyPage.ReplyFailed.Header"));
				alertBox.addChild("div", e.getMessage());

				makeNewReplyPage(replySubject, replyText, selectedMessageRating, attachments, true);
			}
			return;
		} else if(mRequest.isPartSet("ReplyText") && mRequest.getMethod().equals("POST")) {
			// Files were added or removed: Keep the rest, also if it is too long
			makeNewReplyPage(mRequest.getPartAsStringFailsafe("ReplySubject", Message.MAX_MESSAGE_TITLE_TEXT_LENGTH * 2),
				mRequest.getPartAsStringFailsafe("ReplyText", Message.MAX_MESSAGE_TEXT_LENGTH * 2), getMessageRating(mRequest), attachments, true);
		} else {
			String subject = mParentMessage.getTitle();
			if(!subject.startsWith("Re:"))
				subject = "Re: " + subject;

			String text = Quoting.getFullQuote(mParentMessage);

			makeNewReplyPage(subject, text, null, attachments, true);
		}
	}

	private MessageURI getParentThreadURI() throws NoSuchMessageException {
		try {
			return mParentThread.getMessage().getURI();
		}
		catch(MessageNotFetchedException e) {
			return mParentMessage.getThreadURI();
		}
	}

	private static byte getMessageRating(HTTPRequest request) {
		if(!request.isPartSet("RateMessage"))
			return 0;

		return (byte)request.getIntPart("RateMessage", 0);
	}

	private void rateMessage(byte value) {
		if(value == 0) // No change
			return;

		try {
			WoTMessageManager messageManager = (WoTMessageManager)mFreetalk.getMessageManager();

			// No lock: The message manager takes its locks. It throws if it does not know the current trust yet, or if the message
			// was deleted meanwhile.
			WoTMessage message = (WoTMessage)messageManager.get(mParentMessage.getID()); // It might have be deleted meanwhile, we must re-query
			messageManager.rateMessage((WoTOwnIdentity)mOwnIdentity, message, value);
			HTMLNode successBox = addContentBox(l10n().getString("NewReplyPage.RateMessageSucceededBox.Title"));
			successBox.addChild("div", l10n().getString("NewReplyPage.RateMessageSucceededBox.TrustChangePendingText", "value", Byte.toString(value)));
		} catch(Exception e) {
			HTMLNode alertBox = addAlertBox(l10n().getString("NewReplyPage.RateMessageFailedBox.Title"));
			alertBox.addChild("div", l10n().getString("NewReplyPage.RateMessageFailedBox.Text"));
			alertBox.addChild("div", e.getMessage());
		}
	}

	private void makeNewReplyPage(String replySubject, String replyText, Byte selectedMessageRating, AttachmentForm attachments,
			boolean showFileErrors) {

		final String trnsl = l10n().getString(
				"NewReplyPage.ReplyBox.Header",
				new String[] { "boardname" },
				new String[] { mBoard.getName() });
		HTMLNode replyBox = addContentBox(trnsl);

		HTMLNode newReplyForm = addFormChild(replyBox, Freetalk.PLUGIN_URI + "/NewReply", "NewReply");
		AttachmentForm.addDefaultButton(newReplyForm, "CreateReply");
		newReplyForm.addChild("input", new String[] { "type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		newReplyForm.addChild("input", new String[] { "type", "name", "value"}, new String[] {"hidden", "ParentThreadID", mParentThread.getThreadID()});
		newReplyForm.addChild("input", new String[] { "type", "name", "value"}, new String[] {"hidden", "ParentMessageID", mParentMessage.getID()});

		HTMLNode authorBox = addContentBox(newReplyForm, l10n().getString("NewReplyPage.ReplyBox.Author"));
		authorBox.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		authorBox.addChild("b", mOwnIdentity.getFreetalkAddress());

		HTMLNode subjectBox = addLabelledContentBox(newReplyForm, l10n().getString("NewReplyPage.ReplyBox.Subject"), "ReplySubject");
		subjectBox.addChild("input", new String[] {"type", "name", "id", "class", "size", "maxlength", "value"},
									new String[] {"text", "ReplySubject", "ReplySubject", "message-subject", "100", Integer.toString(Message.MAX_MESSAGE_TITLE_TEXT_LENGTH), replySubject});

		HTMLNode textBox = addLabelledContentBox(newReplyForm, l10n().getString("NewReplyPage.ReplyBox.Text"), "ReplyText");
		textBox.addChild("textarea", new String[] { "name", "id", "class", "cols", "rows", "wrap" },
				new String[] { "ReplyText", "ReplyText", "message-text", "80", "30", "soft" }, replyText);

		addRateMessageBox(newReplyForm, selectedMessageRating);

		// Last, see AttachmentForm.isSet()
		addAttachmentBox(newReplyForm, attachments, Freetalk.PLUGIN_URI + "/NewReply", showFileErrors);

		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "CreateReply", l10n().getString("NewReplyPage.ReplyBox.SubmitButton")});
		newReplyForm.addChild(PreviewPane.createPreviewButton(l10n(), "CreatePreview"));

		HTMLNode markdownBox = addContentBox(newReplyForm, l10n().getString("NewReplyPage.MarkdownHelp.Header"));
		addMarkdownHelp(markdownBox, l10n());
	}
	
	/**
	 * The Markdown syntax which {@link #addMarkdownHelp(HTMLNode, BaseL10n)} shows, with the suffix of the l10n key of its description,
	 * "NewReplyPage.MarkdownHelp." + suffix. The syntax itself is not translated, two spaces separate alternatives.
	 */
	static final String[][] MARKDOWN_HELP = {
		{ "*italic*  _italic_", "Italic" },
		{ "**bold**", "Bold" },
		{ "~~struck~~", "Strikethrough" },
		{ "`code`", "Code" },
		{ "```", "CodeBlock" },
		{ "# Heading  ## Heading", "Heading" },
		{ "---", "Rule" },
		{ "* item  1. item", "List" },
		{ "* [x] done  * [ ] to do", "Task" },
		{ "> quoted text", "Quote" },
		{ "| a | b |  |---|--:|", "Table" },
		{ "[text](USK@\u2026)  [text](https://example.org/ \"title\")", "Link" },
		{ "[text][name]  [name]: USK@\u2026", "Reference" },
		{ "CHK@\u2026  https://example.org/", "Key" },
		{ "![description](CHK@\u2026)", "Image" },
		{ "text[^1]  [^1]: note", "Footnote" },
		{ "\\*", "Escape" },
	};

	/** Adds a short help of the Markdown in which messages are written, see MarkdownParser. */
	public static void addMarkdownHelp(HTMLNode box, BaseL10n l10n) {
		box.addChild("p", l10n.getString("NewReplyPage.MarkdownHelp.Text"));
		final HTMLNode list = box.addChild("ul");
		for(String[] item : MARKDOWN_HELP) {
			final HTMLNode entry = list.addChild("li");
			final String[] alternatives = item[0].split("  ");
			for(int i = 0; i < alternatives.length; ++i) {
				if(i > 0)
					entry.addChild("#", " ");
				entry.addChild("code", alternatives[i]);
			}
			entry.addChild("#", " \u2014 " + l10n.getString("NewReplyPage.MarkdownHelp." + item[1]));
		}
	}

	/** The ID of the heading of the box which rates the parent message: It names the group of radio buttons. */
	static final String RATE_MESSAGE_HEADING_ID = "RateMessageHeader";

	private void addRateMessageBox(HTMLNode parent, Byte selectedMessageRating) {
		Identity identity = mParentMessage.getAuthor();

		if(identity == mOwnIdentity)
			return;

		HTMLNode rateMessageBox = addContentBoxWithHeadingID(parent, l10n().getString(
				"NewReplyPage.RateMessageBox.Header",
				new String[] { "identityname" },
				new String[] { identity.getShortestUniqueName() }), RATE_MESSAGE_HEADING_ID);

		try {
			mFreetalk.getMessageManager().getMessageRating(mOwnIdentity, mParentMessage);
			rateMessageBox.addChild("#", l10n().getString("NewReplyPage.RateMessageBox.AlreadyRated"));
			return;
		} catch(NoSuchMessageRatingException e) { }

		Byte currentTrust = null;

		try {
			final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
			// Does not wait for WoT: If the trust is neither in the last poll nor in the cache, it is fetched in the background.
			currentTrust = identityManager.getTrust((WoTOwnIdentity)mOwnIdentity, (WoTIdentity)identity);
		} catch(NotTrustedException e) {

		} catch (NotFetchedFromWoTYetException e) {
			rateMessageBox.addChild("p", l10n().getString("NewReplyPage.RateMessageBox.TrustNotFetchedYet"));
			return;
		} catch (Exception e) {
			Logger.error(this, "Getting current trust failed", e);
			rateMessageBox.addChild("p", l10n().getString("NewReplyPage.RateMessageBox.GetTrustError")); // TODO: Show the exception & stack trace
			return;
		}

		rateMessageBox.addChild("p", l10n().getString("NewReplyPage.RateMessageBox.CurrentTrust", "value",
				(currentTrust!= null ? currentTrust.toString() : l10n().getString("Common.WebOfTrust.Trust.None"))));

		// Named by the heading of the box
		final HTMLNode radioGroup = addRadioGroup(rateMessageBox, RATE_MESSAGE_HEADING_ID);
		HTMLNode increaseTrustDiv = radioGroup.addChild("div");
		HTMLNode keepTrustDiv = radioGroup.addChild("div");
		HTMLNode decreaseTrustDiv = radioGroup.addChild("div");

		HTMLNode selectedRadio;

		if(selectedMessageRating == null)
			selectedRadio = increaseTrustDiv;
		else {
			if(selectedMessageRating > 0)
				selectedRadio = increaseTrustDiv;
			else if(selectedMessageRating == 0)
				selectedRadio = keepTrustDiv;
			else
				selectedRadio = decreaseTrustDiv;
		}

		// TODO: Move those computations to class WoTMessageRating... there it is also explained why we dont just check for currentTrust<100 ...
		final boolean increasePossible = currentTrust == null || (currentTrust+INCREASE_TRUST_VALUE)<=100;  // TODO: Use a constant
		final boolean decreasePossible = currentTrust == null || (currentTrust+DECREASE_TRUST_VALUE) >= -100;
		final boolean increaseWillUnIgnore = currentTrust != null && currentTrust<0 && (currentTrust+INCREASE_TRUST_VALUE) >= 0;
		final boolean decreaseWillIgnore = currentTrust == null || (currentTrust >=0 && (currentTrust+DECREASE_TRUST_VALUE) < 0);

		if(increasePossible) {
			addLabelledInput(increaseTrustDiv, "radio", "RateMessage", Integer.toString(INCREASE_TRUST_VALUE), selectedRadio == increaseTrustDiv,
				!increaseWillUnIgnore
				? l10n().getString("NewReplyPage.RateMessageBox.IncreaseTrust", "value", Byte.toString(INCREASE_TRUST_VALUE))
				: l10n().getString("NewReplyPage.RateMessageBox.IncreaseTrustToPositive", "value", Byte.toString(INCREASE_TRUST_VALUE)));
		}

		addLabelledInput(keepTrustDiv, "radio", "RateMessage", "0",
			selectedRadio == keepTrustDiv ||
				(selectedRadio == increaseTrustDiv && !increasePossible) ||
				(selectedRadio == decreaseTrustDiv && !decreasePossible),
			l10n().getString("NewReplyPage.RateMessageBox.KeepTrust"));

		if(decreasePossible) {
			addLabelledInput(decreaseTrustDiv, "radio", "RateMessage", Integer.toString(DECREASE_TRUST_VALUE), selectedRadio == decreaseTrustDiv,
				!decreaseWillIgnore
				? l10n().getString("NewReplyPage.RateMessageBox.DecreaseTrust", "value", Byte.toString(DECREASE_TRUST_VALUE))
				: l10n().getString("NewReplyPage.RateMessageBox.DecreaseTrustToNegative", "value", Byte.toString(DECREASE_TRUST_VALUE)));
		}

	}

	private void makeBreadcrumbs() {
		BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		BoardsPage.addBreadcrumb(trail);
		BoardPage.addBreadcrumb(trail, mBoard);
		ThreadPage.addBreadcrumb(trail, mBoard, mParentThread);
		NewReplyPage.addBreadcrumb(trail);
		mContentNode.addChild(trail.getHTMLNode());
	}

	public static void addBreadcrumb(BreadcrumbTrail trail) {
		trail.addBreadcrumbInfo(trail.getL10n().getString("Breadcrumb.Reply"), "");
	}
}
