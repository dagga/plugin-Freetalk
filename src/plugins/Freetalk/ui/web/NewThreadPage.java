/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.HashSet;

import plugins.Freetalk.Board;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

public final class NewThreadPage extends WebPageImpl {

	private final Board mBoard;
	
	public NewThreadPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) throws NoSuchBoardException {
		super(myWebInterface, viewer, request, _baseL10n);
		mBoard = mFreetalk.getMessageManager().getBoardByName(request.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH));
	}

	@Override public void make() {
		String threadSubject = "";
		String threadText = "";
		
		final AttachmentForm attachments = new AttachmentForm(mFreetalk, mOwnIdentity, mRequest, l10n());
		
		// Not mRequest.isPartSet() for the buttons: They are after the files
		final boolean isPreview = attachments.isSet("CreatePreview");
		if((attachments.isSet("CreateThread") || isPreview) && mRequest.getMethod().equals("POST")) { 
			HashSet<Board> boards = new HashSet<Board>();
			boards.add(mBoard);

			try {
				threadSubject = mRequest.getPartAsStringFailsafe("ThreadSubject", Message.MAX_MESSAGE_TITLE_TEXT_LENGTH * 2);
				threadText = mRequest.getPartAsStringFailsafe("ThreadText", Message.MAX_MESSAGE_TEXT_LENGTH * 2);
				
				if(threadSubject.length() > Message.MAX_MESSAGE_TITLE_TEXT_LENGTH)
					throw new Exception(l10n().getString("Common.Message.Subject.TooLong", "limit", Integer.toString(Message.MAX_MESSAGE_TITLE_TEXT_LENGTH)));
				
				if(threadText.length() > Message.MAX_MESSAGE_TEXT_LENGTH)
					throw new Exception(l10n().getString("Common.Message.Text.TooLong", "limit", Integer.toString(Message.MAX_MESSAGE_TEXT_LENGTH)));
				
				if (isPreview) {
					addFileErrorBox(attachments, "AttachmentForm.Errors");
					mContentNode.addChild(new PreviewPane(mWebInterface, mOwnIdentity, mRequest, threadSubject, threadText, attachments.getPreview()).get());
					makeNewThreadPage(threadSubject, threadText, attachments, false);
				} else if(attachments.hasErrors()) {
					addFileErrorBox(attachments, "NewThreadPage.ThreadFailed.Header");
					makeNewThreadPage(threadSubject, threadText, attachments, false);
				} else {
				final String subject = threadSubject;
				final String text = threadText;
				attachments.send(files ->
					mFreetalk.getMessageManager().postMessageWithFiles(null, null, boards, mBoard, mOwnIdentity, subject, null, text, files));

				HTMLNode successBox = addContentBox(l10n().getString("NewThreadPage.ThreadCreated.Header"));
				successBox.addChild("p", l10n().getString("NewThreadPage.ThreadCreated.Text"));
				attachments.addWaitingNote(successBox);
				HTMLNode aChild = successBox.addChild("#");
                l10n().addL10nSubstitution(
                        aChild, 
                        "NewThreadPage.ThreadCreated.BackToBoard",
                        new String[] { "link", "boardname" }, 
                        new HTMLNode[] { HTMLNode.link(BoardPage.getURI(mBoard)), HTMLNode.text(mBoard.getName()) });
				}
			} catch (Exception e) {
				HTMLNode alertBox = addAlertBox(l10n().getString("NewThreadPage.ThreadFailed.Header"));
				alertBox.addChild("div", e.getMessage());
				
				makeNewThreadPage(threadSubject, threadText, attachments, true);
			}
			return;
		}
		else {
			if(mRequest.getMethod().equals("POST")) { // Files were added or removed: Keep the rest, also if it is too long
				threadSubject = mRequest.getPartAsStringFailsafe("ThreadSubject", Message.MAX_MESSAGE_TITLE_TEXT_LENGTH * 2);
				threadText = mRequest.getPartAsStringFailsafe("ThreadText", Message.MAX_MESSAGE_TEXT_LENGTH * 2);
			}
			makeNewThreadPage(threadSubject, threadText, attachments, true);
		}
	}

	private void makeNewThreadPage(String threadSubject, String threadText, AttachmentForm attachments, boolean showFileErrors) {
        final String trnsl = l10n().getString(
                "NewThreadPage.ThreadBox.Header",
                new String[] { "boardname" }, 
                new String[] { mBoard.getName() });
        HTMLNode threadBox = addContentBox(trnsl);
	    
		HTMLNode newThreadForm = addFormChild(threadBox, Freetalk.PLUGIN_URI + "/NewThread", "NewThread");
		AttachmentForm.addDefaultButton(newThreadForm, "CreateThread");
		newThreadForm.addChild("input", new String[] { "type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		
		HTMLNode authorBox = addContentBox(newThreadForm, l10n().getString("NewThreadPage.ThreadBox.Author"));
		authorBox.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		authorBox.addChild("b", mOwnIdentity.getFreetalkAddress());
		
		HTMLNode subjectBox = addLabelledContentBox(newThreadForm, l10n().getString("NewThreadPage.ThreadBox.Subject"), "ThreadSubject");
		subjectBox.addChild("input", new String[] {"type", "name", "id", "class", "size", "maxlength", "value"},
				new String[] {"text", "ThreadSubject", "ThreadSubject", "message-subject", "100", Integer.toString(Message.MAX_MESSAGE_TITLE_TEXT_LENGTH), threadSubject});		
		
		HTMLNode textBox = addLabelledContentBox(newThreadForm, l10n().getString("NewThreadPage.ThreadBox.Text"), "ThreadText");
		textBox.addChild("textarea", new String[] { "name", "id", "class", "cols", "rows" },
				new String[] { "ThreadText", "ThreadText", "message-text", "80", "30" }, threadText);
		
		addAttachmentBox(newThreadForm, attachments, Freetalk.PLUGIN_URI + "/NewThread", showFileErrors);
		
		newThreadForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "CreateThread", l10n().getString("NewThreadPage.ThreadBox.SubmitButton")});
		newThreadForm.addChild(PreviewPane.createPreviewButton(l10n(), "CreatePreview"));
		
		HTMLNode markdownBox = addContentBox(newThreadForm, l10n().getString("NewReplyPage.MarkdownHelp.Header"));
		NewReplyPage.addMarkdownHelp(markdownBox, l10n());
	}
}
