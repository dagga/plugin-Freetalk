/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.OutgoingAttachment;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Quoting;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTMessageManager;
import plugins.Freetalk.WoT.WoTOwnMessage;
import freenet.client.InsertException;
import freenet.client.InsertException.InsertExceptionMode;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * Shows a list of OwnMessages which have not been inserted yet and allows the user to delete them.
 * TODO: Also allow deletion of messages which have been inserted but whose MessageList has not been inserted yet.
 * 		If you implement this, also update l10n of "OutboxPage.Outbox.Table.Empty"
 * 
 * @author xor (xor@freenetproject.org)
 */
public final class OutboxPage extends WebPageImpl {

	public OutboxPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request) {
		super(myWebInterface, viewer, request);
	}
	
	public static String getURI() {
		return Freetalk.PLUGIN_URI + "/Outbox";
	}

	@Override
	public void make() throws RedirectException {
		maybeDeleteMessages();
		makeOutbox();
	}
	
	private void maybeDeleteMessages() throws RedirectException {
		if(!mRequest.isPartSet("DeleteMessage"))
			return;
		
		try {
			mFreetalk.getMessageManager().deleteUnsentMessage(mRequest.getPartAsStringFailsafe("MessageID", 256));
			
			final HTMLNode deletedBox = addContentBox(l10n().getString("OutboxPage.DeletedMessage.Header"));
			deletedBox.addChild("#", l10n().getString("OutboxPage.DeletedMessage.Text"));
		} catch(Exception e) {
			new ErrorPage(mWebInterface, mOwnIdentity, mRequest, l10n().getString("OutboxPage.DeleteMessage.Failed"), e, l10n())
				.addToPage(mContentNode);
		}
	}
	
	private void makeOutbox() {
		final HTMLNode outbox = addContentBox(l10n().getString("OutboxPage.Outbox.Header")).addChild("div", "class", "outbox");

		// Before locking the message manager, see getMessagesBeingInserted()
		final Set<String> beingInserted = mFreetalk.getMessageInserter().getMessagesBeingInserted();
		final int minutes = mFreetalk.getMessageInserter().getMinutesUntilNextIteration();
		final WoTMessageManager messageManager = mFreetalk.getMessageManager();
		HTMLNode body = null;
		boolean areFilesWaiting = false;
		// Added after the lock is released: The names of the authors of quotes need the lock of the identity manager, which must be taken first
		final List<Runnable> texts = new ArrayList<Runnable>();

		synchronized(messageManager) {
			for(final WoTOwnMessage message : messageManager.getNotInsertedOwnMessages(mOwnIdentity)) {
				if(body == null)
					body = addTable(outbox, l10n());
				final HTMLNode row = body.addChild("tr");
				final HTMLNode title = row.addChild("td", "class", "main-cell", message.getTitle());
				final HTMLNode textParent = title.addChild("div");
				final String text = message.getText(), anchorPrefix = "text" + texts.size();
				texts.add(() -> addText(textParent, l10n(), text, mOwnIdentity, mFreetalk.getIdentityManager(), anchorPrefix));
				final List<OutgoingAttachment> attachments = message.getOutgoingAttachments();
				areFilesWaiting |= !attachments.isEmpty();
				addFileErrors(title, l10n(), attachments);

				final StringBuilder boards = new StringBuilder(128);
				for(Board board : message.getBoards())
					boards.append(boards.length() > 0 ? ", " : "").append(board.getName());
				setColumnLabel(row.addChild("td", boards.toString()), l10n().getString("OutboxPage.Outbox.Table.Boards"));
				addDate(setColumnLabel(row.addChild("td", "class", "date-cell"), l10n().getString("OutboxPage.Outbox.Table.Date")), message.getDate());
				final String state = attachments.isEmpty() ? getState(l10n(), beingInserted.contains(message.getID()), minutes)
					: getFilesState(l10n(), attachments);
				setColumnLabel(row.addChild("td", "class", "state-cell", state), l10n().getString("OutboxPage.Outbox.Table.State"));

				final HTMLNode form = addFormChild(row.addChild("td", "class", "action-cell"), getURI(), "DeleteMessage");
				form.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "MessageID", message.getID()});
				form.addChild("input", new String[] { "type", "name", "value" }, new String[] {"submit", "DeleteMessage", l10n().getString("OutboxPage.Outbox.Table.DeleteButton") });
			}
		}

		for(Runnable text : texts)
			text.run();

		outbox.addChild("p", "class", "secondary", l10n().getString(body == null ? "OutboxPage.Outbox.Table.Empty" : "OutboxPage.Outbox.Explanation"));
		if(areFilesWaiting)
			outbox.addChild("p", "class", "secondary", l10n().getString("OutboxPage.Outbox.FilesExplanation"));
	}

	/** Adds the text of a message as the thread page shows it, closed at first. */
	static void addText(HTMLNode parent, BaseL10n l10n, String text, OwnIdentity viewer, WoTIdentityManager identityManager, String anchorPrefix) {
		final HTMLNode details = parent.addChild("details", "class", "outbox-text");
		details.addChild("summary", l10n.getString("OutboxPage.Outbox.ShowText"));
		ThreadPage.elementsToHTML(ThreadPage.addContentNode(details), Quoting.parseText(text).mChildren, viewer, identityManager, anchorPrefix);
	}

	/** @return The body of the table. */
	private static HTMLNode addTable(HTMLNode parent, BaseL10n l10n) {
		final HTMLNode table = parent.addChild("table", "class", "list-table outbox-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n.getString("OutboxPage.Outbox.Table.Title"));
		header.addChild("th", l10n.getString("OutboxPage.Outbox.Table.Boards"));
		header.addChild("th", "class", "date-cell", l10n.getString("OutboxPage.Outbox.Table.Date"));
		header.addChild("th", "class", "state-cell", l10n.getString("OutboxPage.Outbox.Table.State"));
		header.addChild("th", "class", "action-cell", l10n.getString("OutboxPage.Outbox.Table.Delete"));
		return table.addChild("tbody");
	}

	/** Freetalk does not send at once: Without this text the user would believe that it does not work. */
	static String getState(BaseL10n l10n, boolean isBeingInserted, int minutes) {
		return isBeingInserted ? l10n.getString("OutboxPage.Outbox.State.Sending")
			: l10n.getString("OutboxPage.Outbox.State.Waiting", "minutes", Integer.toString(minutes));
	}

	/** The state of a message which waits for its files. Those which were in Freenet already are not counted, the user did not give us a file. */
	static String getFilesState(BaseL10n l10n, List<OutgoingAttachment> attachments) {
		int files = 0;
		int insertedFiles = 0;
		for(OutgoingAttachment attachment : attachments) {
			if(attachment.isFileMissing())
				return l10n.getString("OutboxPage.Outbox.State.FileMissing");
			if(attachment.getStoredFile() == null)
				continue;
			++files;
			if(attachment.wasInserted())
				++insertedFiles;
		}
		return l10n.getString("OutboxPage.Outbox.State.Files", new String[] { "inserted", "count" },
			new String[] { Integer.toString(insertedFiles), Integer.toString(files) });
	}

	/** Below the title and not in the column of the state, whose lines do not wrap. */
	static void addFileErrors(HTMLNode parent, BaseL10n l10n, List<OutgoingAttachment> attachments) {
		for(OutgoingAttachment attachment : attachments) {
			final InsertExceptionMode error = attachment.getInsertError();
			final String text;
			if(attachment.isFileMissing())
				text = l10n.getString("OutboxPage.Outbox.FileMissing", "file", attachment.getFilename());
			else if(error != null) {
				text = l10n.getString(InsertException.isFatal(error) ? "OutboxPage.Outbox.FileFailedFatally" : "OutboxPage.Outbox.FileFailed",
					new String[] { "file", "error" }, new String[] { attachment.getFilename(), InsertException.getShortMessage(error) });
			} else
				continue;
			parent.addChild("div", "class", "secondary", text);
		}
	}

}
