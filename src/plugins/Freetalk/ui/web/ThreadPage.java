/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.NoSuchElementException;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import plugins.Freetalk.Board;
import plugins.Freetalk.Configuration;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.MarkdownParser;
import plugins.Freetalk.Message;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Quoting;
import plugins.Freetalk.SubscribedBoard;
import plugins.Freetalk.SubscribedBoard.BoardMessageLink;
import plugins.Freetalk.SubscribedBoard.BoardReplyLink;
import plugins.Freetalk.SubscribedBoard.BoardThreadLink;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTIdentityManager.TrustCounts;
import plugins.Freetalk.WoT.WoTMessageRating;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.MessageNotFetchedException;
import plugins.Freetalk.exceptions.NoSuchBoardException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import plugins.Freetalk.exceptions.NoSuchMessageException;
import plugins.Freetalk.exceptions.NoSuchMessageRatingException;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotInTrustTreeException;
import plugins.Freetalk.exceptions.NotTrustedException;
import freenet.keys.FreenetURI;
import freenet.l10n.BaseL10n;
import freenet.node.Node;
import freenet.node.SecurityLevels.PHYSICAL_THREAT_LEVEL;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

/**
 *
 * @author xor
 */
public final class ThreadPage extends WebPageImpl {

	private final SubscribedBoard mBoard;
	private final String mThreadID;
	private BoardThreadLink mThread;
	private final boolean mMarktThreadAsUnread;
	
	private boolean mFirstUnread = true;

	/** Null if the identity does not want to see pictures. */
	private final PicturePreviews mPicturePreviews;
	
	/**
	 * The trust counts of each author shown on this page, see {@link #getTrustCounts(Identity)}. Key = ID of the author.
	 * Filled by {@link #getTrustCountsOfAuthors()} before {@link #make()} takes its locks, from the cache of the identity manager, see
	 * {@link WoTIdentityManager#getTrustCounts(java.util.Collection)}.
	 */
	private Map<String, TrustCounts> mTrustCounts = new HashMap<String, TrustCounts>();

	public ThreadPage(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n)
	throws NoSuchMessageException, NoSuchBoardException, NoSuchElementException {
		super(myWebInterface, viewer, request, _baseL10n);

		String boardName = request.getParam("BoardName");
		if(boardName.length() == 0) // Also allow POST requests.
			boardName = request.getPartAsStringFailsafe("BoardName", Board.MAX_BOARDNAME_TEXT_LENGTH);

		String threadID = request.getParam("ThreadID");
		if(threadID.length() == 0)
			threadID = request.getPartAsStringFailsafe("ThreadID", 256); // TODO: Use a constant for max thread ID length

		mMarktThreadAsUnread = mRequest.isPartSet("MarkThreadAsUnread");

		mBoard = mFreetalk.getMessageManager().getSubscription(mOwnIdentity, boardName);
		mThreadID = threadID;
		mPicturePreviews = mOwnIdentity.wantsImageDisplay() ? new PicturePreviews() : null;
	}

	@Override public final void make() {
		// Before taking the locks below
		getTrustCountsOfAuthors();

		try {
			// TODO: Optimization: We do NOT want to lock the identity manager here. We have to do it to prevent deadlocks because there is
			// no non-locking getIdentity() which could be used in addThreadNotDownloadedWarning/addReplyNotDownloadedWarning
			synchronized(mFreetalk.getIdentityManager()) {
        	
        	// Normally, we would have to lock the MessageManager because we call storeAndCommit() on BoardMessageLink objects:
        	// The board might be deleted between getSubscription() and the synchronized(mBoard) - the storeAndCommit() would result in orphan objects.
        	// BUT BoardMessageLink.storeAndCommit() does a db.isStored() check and throws if the BoardMessageLink is not stored anymore.
        	
        	synchronized(mBoard) {
            	mThread = mBoard.getThreadLink(mThreadID);
            	
            	makeBreadcrumbs();
            	
            	// Mark as unread first, then display
            	if(mMarktThreadAsUnread)
        			mThread.markThreadAndRepliesAsUnreadAndCommit();

            	final List<BoardReplyLink> replies = getRepliesInDisplayOrder();
            	final ThreadIndex index = makeIndex(replies);

            	addFirstUnreadLink(mContentNode, index, l10n());
            	addTree(mContentNode, index, l10n());

            	try {
            		Message threadMessage = mThread.getMessage();
            		
            		if(threadMessage.isThread() == false)
            			addThreadIsNoThreadWarning(threadMessage);
            		else if(mBoard.contains(threadMessage) == false) // Do "else", one link to the original thread is enough.
            			addThreadBelongsToDifferentBoardWarning(threadMessage);

            		addMessageBox(threadMessage, mThread, index.get(0));
            	}
            	catch(MessageNotFetchedException e) {
            		addThreadNotDownloadedWarning(mThread, index.get(0));
            	}

                for(int i = 0; i < replies.size(); ++i) {
                	final BoardReplyLink reference = replies.get(i);
                	final ThreadIndex.Entry entry = index.get(i + 1);
                	try {
                		addMessageBox(reference.getMessage(), reference, entry);
                	} catch(MessageNotFetchedException e) {
                		addReplyNotDownloadedWarning(reference, entry);
                		// TODO: Ensure that the warning is not displayed before a message whose parent is present:
                		// An attacker whose is trying to attack a message X might post a message A with an invalid parent ID and set the date 
                		// of A to the date of X. The SubscribedBoard code will then guess the date of A's parent as its date minus 1
                		// millisecond,  resulting in the construction of a ghost BoardReplyLink for A's parent with date == date of X - 1ms.
                		// Therefore, the "Reply not downloaded" warning will be displayed before X even though X's parent might be available
                		// This problem is inherent to flat (i.e. non-treeview) thread display and therefore not fixed in SubscribedBoard...
                		// Right now this is only a TO-DO and not FIX-ME because the l10n of the not-downloaded-warning has been chosen carefully
                		// so it does not state that the not-downloaded message is parent of the next message, it just says "a message is missing here"
                	}
                }
                
                // After most of the displaying-code has not failed we mark as read
                if(!mMarktThreadAsUnread)
            		mThread.markThreadAndRepliesAsReadAndCommit();
        	}
			}
		} catch(NoSuchMessageException e) {
			mThread = null;
			makeBreadcrumbs();
			HTMLNode alertBox = addAlertBox(l10n().getString("ThreadPage.ThreadDeleted.Header"));
			alertBox.addChild("p", l10n().getString("ThreadPage.ThreadDeleted.Text1"));
			HTMLNode p = alertBox.addChild("p");

			l10n().addL10nSubstitution(
					p,
					"ThreadPage.ThreadDeleted.Text2",
                    new String[] { "link", "boardname" }, 
                    new HTMLNode[] { HTMLNode.link(BoardPage.getURI(mBoard)), HTMLNode.text(mBoard.getName()) });
		}
	}

	/** A thread with more messages has its tree closed: The user would have to scroll past it to the first message. */
	static final int MAX_MESSAGES_IN_OPEN_TREE = 20;

	/** Deeper messages in the tree are not indented further: There would be no room for them. freetalk.css has a class for each level. */
	static final int MAX_TREE_INDENTATION = 10;

	/**
	 * Adds the tree of the thread, as in a newsreader: The author, the date and an unread marker for each message, with a link to it. It is
	 * a flat list, whose items freetalk.css indents, not lists in lists: Neither {@link HTMLNode#generate()} nor a browser could cope with a
	 * thread of thousands of levels. Screen readers get the level from the attribute aria-level.
	 */
	static void addTree(HTMLNode parent, ThreadIndex index, BaseL10n l10n) {
		if(index.size() < 2)
			return;

		final HTMLNode details = parent.addChild("details", "class", "thread-tree");
		if(index.size() <= MAX_MESSAGES_IN_OPEN_TREE)
			details.addAttribute("open", "open");
		details.addChild("summary", l10n.getString("ThreadPage.Tree.Summary", new String[] { "count", "unread" },
			new String[] { Integer.toString(index.size()), Integer.toString(index.getUnreadCount()) }));

		// Some browsers do not tell screen readers that it is a list if it has no visible markers
		final HTMLNode list = details.addChild("ol", "role", "list");
		for(ThreadIndex.Entry entry : index.getTree()) {
			final HTMLNode item = list.addChild("li", new String[] { "class", "aria-level" },
				new String[] { "depth-" + Math.min(entry.getDepth(), MAX_TREE_INDENTATION), Integer.toString(entry.getDepth() + 1) });
			final HTMLNode marker = item.addChild("span", "class", "tree-marker");
			if(!entry.mWasRead)
				addUnreadMarker(marker, l10n);

			String text = entry.mAuthor;
			if(text == null)
				text = l10n.getString(entry.getNumber() == 1 ? "ThreadPage.ThreadNotDownloadedWarning.Title" : "ThreadPage.ReplyNotDownloadedWarning.Title");
			item.addChild("a", "href", "#" + entry.mMessageID, "#" + entry.getNumber() + " " + text);
			item.addChild("#", " ");
			addDate(item.addChild("span", "class", "secondary"), entry.mDate);
			AttachmentList.addCount(item, entry.mAttachmentCount, l10n);
		}
	}

	/**
	 * Adds the link from the top of the page to the first unread message. {@link #make()} marks the thread as read after it made the page:
	 * The links to unread messages and the markers show what was unread before, they are gone when the page is loaded again.
	 */
	static void addFirstUnreadLink(HTMLNode parent, ThreadIndex index, BaseL10n l10n) {
		final ThreadIndex.Entry first = index.getFirstUnread();
		if(first != null)
			Icon.Next.addLinkTo(parent.addChild("p", "class", "first-unread"), "#" + first.mMessageID,
				l10n.getString("ThreadPage.FirstUnread", "number", Integer.toString(first.getNumber())));
	}

	/** Adds the link from an unread message to the next one, or to the board if it is the last one. */
	static void addNextUnreadLink(HTMLNode actions, ThreadIndex.Entry entry, String boardName, BaseL10n l10n) {
		if(entry.mWasRead)
			return;

		final HTMLNode node = actions.addChild("div", "class", "next-unread");
		final ThreadIndex.Entry next = entry.getNextUnread();
		if(next != null)
			Icon.Next.addLinkTo(node, "#" + next.mMessageID, l10n.getString("ThreadPage.NextUnread", "number", Integer.toString(next.getNumber())));
		else // To the next unread thread of the board, if there is one
			node.addChild("a", "href", BoardPage.getFirstUnreadURI(boardName), l10n.getString("ThreadPage.NoMoreUnread", "board", boardName));
	}

	/** The parts of a message on the page, see {@link ThreadPage#addMessageNodes(HTMLNode, String, boolean)}. */
	static final class MessageNodes {
		/** Who wrote the message. */
		final HTMLNode author;
		/** All except the author: the title, the body, and the actions if there are any, see {@link ThreadPage#addActions(MessageNodes)}. */
		final HTMLNode main;
		/** The line with the title, the date and the number of the message. */
		final HTMLNode title;
		/** The text of the message. */
		final HTMLNode body;

		MessageNodes(HTMLNode author, HTMLNode main, HTMLNode title, HTMLNode body) {
			this.author = author;
			this.main = main;
			this.title = title;
			this.body = body;
		}
	}

	/**
	 * Adds the box of a message: The author on the left, the title and the text on the right. On a small screen freetalk.css shows the
	 * author above the title. Blocks, not a table: Without CSS they are shown one below the other, and a screen reader does not read the
	 * message as a table.
	 *
	 * @param messageID The ID of the element, the anchor of the message.
	 * @param read Whether the message was read: The title of an unread message is highlighted.
	 */
	static MessageNodes addMessageNodes(HTMLNode parent, String messageID, boolean read) {
		final HTMLNode message = parent.addChild("div", new String[] { "class", "id" }, new String[] { "message post", messageID });
		final HTMLNode author = message.addChild("div", "class", "author");
		final HTMLNode main = message.addChild("div", "class", "message-main");
		final HTMLNode title = main.addChild("div", "class", "title " + (read ? "read" : "unread"));
		final HTMLNode body = main.addChild("div", "class", "body");
		return new MessageNodes(author, main, title, body);
	}

	/** Adds the row with the buttons of the message, below its text. */
	static HTMLNode addActions(MessageNodes nodes) {
		return nodes.main.addChild("div", "class", "button-row message-actions");
	}

	/** Adds the title of a message, a heading: A screen reader can jump from message to message. */
	static HTMLNode addTitleText(HTMLNode title, String text) {
		return title.addChild("h2", "class", "text", text);
	}

	/**
	 * Adds the date of the message, and its number in the thread as a link to it.
	 *
	 * @param number See {@link ThreadIndex.Entry#getNumber()}.
	 */
	static void addDateAndNumber(HTMLNode title, Date date, int number, String uri, String linkTitle) {
		final HTMLNode info = title.addChild("div", "class", "message-info");
		addDate(info, date);
		info.addChild("#", " ");
		info.addChild("a", new String[] { "class", "href", "title" }, new String[] { "message-number", uri, linkTitle }, "#" + number);
	}

	/** Fills the line above the text of a message: an unread marker, the title, the date and the number. */
	private void addTitle(HTMLNode title, String text, Date date, BoardMessageLink ref, ThreadIndex.Entry entry) {
		if(!ref.wasRead())
			addUnreadMarker(title, l10n());
		addTitleText(title, text);
		addDateAndNumber(title, date, entry.getNumber(), getURI(mBoard, mThread) + "#" + ref.getMessageID(), l10n().getString("ThreadPage.LinkToMessage"));
		addInReplyTo(title, entry, l10n());
	}

	/** Tells to which message the given one is a reply, with a link to it. The first message of the thread is none, or to another thread. */
	static void addInReplyTo(HTMLNode title, ThreadIndex.Entry entry, BaseL10n l10n) {
		if(entry.getNumber() == 1 || !entry.isDownloaded())
			return;

		final HTMLNode node = title.addChild("div", "class", "in-reply-to secondary");
		Icon.Reply.addTo(node);
		final ThreadIndex.Entry parent = entry.getParent();
		if(parent == null) {
			node.addChild("#", l10n.getString("ThreadPage.InReplyTo.NotInThread"));
			return;
		}

		l10n.addL10nSubstitution(node, parent.isDownloaded() ? "ThreadPage.InReplyTo" : "ThreadPage.InReplyTo.NotDownloaded",
			new String[] { "link", "number", "author" },
			new HTMLNode[] { HTMLNode.link("#" + parent.mMessageID), HTMLNode.text(parent.getNumber()),
				HTMLNode.text(parent.isDownloaded() ? parent.mAuthor : "") });
	}

	private void addThreadNotDownloadedWarning(BoardThreadLink ref, ThreadIndex.Entry entry) {
		final MessageNodes nodes = addMessageNodes(mContentNode, ref.getMessageID(), ref.wasRead());

		try {
			addAuthorNode(nodes.author, mFreetalk.getIdentityManager().getIdentity(ref.getAuthorID()));
		} catch(NoSuchIdentityException e) {
			nodes.author.addChild("b").addChild("i").addChild("#", l10n().getString("ThreadPage.ThreadNotDownloadedWarning.Author"));
		}

		addTitle(nodes.title, l10n().getString("ThreadPage.ThreadNotDownloadedWarning.Title"), ref.getMessageDate(), ref, entry);

		// Body of the message
		addNotDownloadedText(nodes.body, l10n().getString("ThreadPage.ThreadNotDownloadedWarning.Content"));

		addMarkThreadAsUnreadButton(addActions(nodes));
	}

	private void addReplyNotDownloadedWarning(BoardReplyLink ref, ThreadIndex.Entry entry) {
		final MessageNodes nodes = addMessageNodes(mContentNode, ref.getMessageID(), ref.wasRead());

		try {
			addAuthorNode(nodes.author, mFreetalk.getIdentityManager().getIdentity(ref.getAuthorID()));
		} catch(NoSuchIdentityException e) {
			nodes.author.addChild("b").addChild("i").addChild("#", l10n().getString("ThreadPage.ReplyNotDownloadedWarning.Author"));
		}

		addTitle(nodes.title, l10n().getString("ThreadPage.ReplyNotDownloadedWarning.Title"), ref.getMessageDate(), ref, entry);

		// Body of the message
		addNotDownloadedText(nodes.body, l10n().getString("ThreadPage.ReplyNotDownloadedWarning.Content"));
	}

	private static void addNotDownloadedText(HTMLNode body, String text) {
		final HTMLNode box = body.addChild("div", "class", "not-downloaded");
		Icon.Waiting.addTo(box);
		box.addChild("#", text);
	}

	private void addThreadIsNoThreadWarning(Message threadWhichIsNoThread) {
		HTMLNode div = addAlertBox(l10n().getString("ThreadPage.ThreadIsNoThreadWarning.Header")).addChild("div");

		String realThreadID = threadWhichIsNoThread.getThreadIDSafe();

		Board realThreadBoard;

		// mBoard is a SubscribedBoard, getBoards() only returns a list of Board objects, so we must call getParentBoard()
		// TODO: This should be encapsulated in a function Message.containedInBoard(Board board)
		if(Arrays.binarySearch(threadWhichIsNoThread.getBoards(), mBoard.getParentBoard()) >= 0)
			realThreadBoard = mBoard;
		else {
			try {
				realThreadBoard = threadWhichIsNoThread.getReplyToBoard();
			} catch(NoSuchBoardException e) {
				// TODO: List all boards to which the original thread was sent, not only the first one
				realThreadBoard = threadWhichIsNoThread.getBoards()[0];
			}
		}

        l10n().addL10nSubstitution(
                div, 
                "ThreadPage.ThreadIsNoThreadWarning.Text",
                new String[] { "link" }, 
                new HTMLNode[] { HTMLNode.link(getURI(realThreadBoard.getName(), realThreadID)) });
	}

	private void addThreadBelongsToDifferentBoardWarning(Message thread) {
		HTMLNode div = addAlertBox(l10n().getString("ThreadPage.ThreadBelongsToDifferentBoardWarning.Header")).addChild("div");

		Board realThreadBoard;

		try {
			realThreadBoard = thread.getReplyToBoard();
		} catch(NoSuchBoardException e) {
			// TODO: List all boards to which the original thread was sent, not only the first one
			realThreadBoard = thread.getBoards()[0];
		}

        l10n().addL10nSubstitution(
                div, 
                "ThreadPage.ThreadBelongsToDifferentBoardWarning.Text",
                new String[] { "link" }, 
                new HTMLNode[] { HTMLNode.link(getURI(realThreadBoard.getName(), thread.isThread() ? thread.getID() : thread.getThreadIDSafe())) });
	}

	private void addAuthorNode(HTMLNode authorNode, WoTIdentity author) {
		addAvatarAndName(authorNode, author.getID(), author.getShortestUniqueName());
        authorNode.addChild("#", l10n().getString("ThreadPage.Author.Posts") + ": ");
        SearchPage.addMessageCount(authorNode, l10n(), author.getID(), author.getShortestUniqueName(),
        	mFreetalk.getMessageManager().getMessagesBy(author).size());
        authorNode.addChild("br");
        authorNode.addChild("#", l10n().getString("ThreadPage.Author.TrustersCount") + ": ");
        try {
        	addTrustersInfo(authorNode, author);
        }
        catch(Exception e) {
        	Logger.error(this, "addTrustersInfo() failed", e);
        	authorNode.addChild("#", l10n().getString("ThreadPage.Author.TrustersCountUnknown"));
        }
        
        authorNode.addChild("br");
        authorNode.addChild("#", l10n().getString("ThreadPage.Author.TrusteesCount") + ": ");
        try {
        	addTrusteesInfo(authorNode, author);
        }
        catch(Exception e) {
        	Logger.error(this, "addTrusteesInfo() failed", e);
        	authorNode.addChild("#", l10n().getString("ThreadPage.Author.TrusteesCountUnknown"));
        }
        
        Integer intTrust = null;
        
        if(author == mOwnIdentity) {
        	authorNode.addChild("br");
        	authorNode.addChild("br");
        	authorNode.addChild("#", l10n().getString("ThreadPage.Author.Yourself"));
        	authorNode.addChild("br");
        } else {
	        // Your trust value
	        authorNode.addChild("br");
	        
	        String trust;
	        try {
	            intTrust = ((WoTOwnIdentity)mOwnIdentity).getTrustIn(author);
	            trust = Integer.toString(intTrust); 
	        } catch (NotTrustedException e) {
	            trust = l10n().getString("ThreadPage.Author.YourTrustNone");
	        } catch (NotFetchedFromWoTYetException e) {
	        	trust = l10n().getString("ThreadPage.Author.YourTrustUnknown"); // Being fetched in the background
	        } catch (Exception e) {
	        	Logger.error(this, "getTrust() failed", e);
	        	trust = l10n().getString("ThreadPage.Author.YourTrustUnknown");
	        }
	        
	        authorNode.addChild("#", l10n().getString("ThreadPage.Author.YourTrust") + ": "+trust);
        
        
	        // Effective score of the identity
	        authorNode.addChild("br");
	        
	        String txtScore;
	        try {
	        	final int score = ((WoTIdentityManager)mFreetalk.getIdentityManager()).getScore((WoTOwnIdentity)mOwnIdentity, author);
	        	txtScore = Integer.toString(score);
	        } catch(NotInTrustTreeException e) {
	        	txtScore = l10n().getString("Common.WebOfTrust.ScoreNull");
	        } catch(NotFetchedFromWoTYetException e) {
	        	txtScore = "?"; // Being fetched in the background
	        } catch(Exception e) {
	        	Logger.error(this, "getScore() failed", e);
	        	txtScore = l10n().getString("Common.WebOfTrust.ScoreNull");
	        }
	        
	        authorNode.addChild("#", l10n().getString("Common.WebOfTrust.Score") + ": "+ txtScore);
        }
    }

	/** Adds the small picture of an identity, and beside it the name with a link to the page of the identity. */
	static void addAvatarAndName(HTMLNode authorNode, String identityID, String name) {
		final HTMLNode line = authorNode.addChild("div", "class", "avatar-and-name");
		Avatar.addTo(line, identityID);
		line.addChild("a", new String[] { "class", "href", "title" },
			new String[] { "identity-link", Freetalk.WOT_PLUGIN_URI + "/ShowIdentity?id=" + identityID, "Web of Trust Page" })
			.addChild("abbr", "title", identityID)
			.addChild("span", "class", "name", name);
	}

	/**
	 * Shows the given message.
	 *
	 * @param ref The reference to the message in the board, which knows whether the message was read.
	 */
	private void addMessageBox(Message message, BoardMessageLink ref, ThreadIndex.Entry entry) {
		final WoTIdentity author = (WoTIdentity)message.getAuthor();

		final MessageNodes nodes = addMessageNodes(mContentNode, ref.getMessageID(), ref.wasRead());

		if(mFirstUnread && !ref.wasRead()) {
			// The top of the message: the author is above the title on a small screen
			nodes.author.addAttribute("id", "FirstUnreadMessage");
			mFirstUnread = false;
		}

		addAuthorNode(nodes.author, author);
		addTitle(nodes.title, message.getTitle(), message.getDate(), ref, entry);

		// Body of the message
		Quoting.TextElement element = Quoting.parseText(message);
		if(mPicturePreviews != null)
			mPicturePreviews.limitInText(element.mChildren);
		final String anchorPrefix = anchorPrefix(message.getID());
		elementsToHTML(addContentNode(nodes.body), element.mChildren, mOwnIdentity, mFreetalk.getIdentityManager(), anchorPrefix);

		AttachmentList.addTo(nodes.main, AttachmentList.getItems(message.getAttachments()), l10n(),
			block -> addDownloadForm(block, anchorPrefix + "-attachments"), mPicturePreviews);

		final HTMLNode actions = addActions(nodes);
		addReplyButton(actions, message.getID());
		if(author != mOwnIdentity)
			addRatingButtons(actions, message, author);
		if(ref instanceof BoardThreadLink)
			addMarkThreadAsUnreadButton(actions);
		addNextUnreadLink(actions, entry, mBoard.getName(), l10n());

		addHeaders(nodes.main, getHeaders(message), l10n());
	}

	/** Adds a form for the buttons which add an attached file to the downloads of the node. FProxy checks the form password. */
	private HTMLNode addDownloadForm(HTMLNode parent, String name) {
		final Node node = mFreetalk.getPluginRespirator().getNode();
		final File directory = node.clientCore.getDownloadsDir();
		// At a high level the files on the disk should be encrypted: The user can still save the file from the page with the downloads.
		final PHYSICAL_THREAT_LEVEL level = node.securityLevels.getPhysicalThreatLevel();
		final boolean toDisk = (level == PHYSICAL_THREAT_LEVEL.LOW || level == PHYSICAL_THREAT_LEVEL.NORMAL)
			&& node.clientCore.allowDownloadTo(directory);
		return AttachmentList.addDownloadParameters(addFormChild(parent, "/downloads/", name), toDisk ? directory : null);
	}

	private void addRatingButtons(HTMLNode actions, Message message, WoTIdentity author) {
		try {
			WoTMessageRating rating = mFreetalk.getMessageManager().getMessageRating(mOwnIdentity, message);
			addRemoveRatingButton(actions, message, rating);
		} catch(NoSuchMessageRatingException e) {
			Integer intTrust;

			try {
				intTrust = ((WoTOwnIdentity)mOwnIdentity).getTrustIn(author);
			} catch(Exception e2) {
				intTrust = null;
			}

			if(intTrust == null || (intTrust+10) <= 100) { // TODO: Use constants
				addRateButton(actions, message, 10, (intTrust!=null ? intTrust : 0) + 10);
			}
			if(intTrust == null || (intTrust-10) >= -100) { // TODO: Use constants
				addRateButton(actions, message, -10, (intTrust!=null ? intTrust : 0) - 10);
			}
		}
	}

	/**
	 * Adds the element which holds the text of a message. The text is shown with "white-space: pre-wrap" to keep the spaces of its author, so
	 * the HTML in it must not get the indentation which {@link HTMLNode#generate()} adds into div, td and other block elements: the text is
	 * put into a span, and {@link #elementsToHTML(HTMLNode, List, OwnIdentity, WoTIdentityManager)} only adds inline elements, which the CSS
	 * shows as blocks where needed, with ARIA roles where the element has a meaning, as headings. The thread page and the preview of a
	 * new message, {@link PreviewPane}, both use it: the CSS of the text is under ".freetalk .content".
	 */
	public static HTMLNode addContentNode(HTMLNode parent) {
		return parent.addChild("span", "class", "content");
	}

	/**
	 * Adds the HTML of the elements which {@link MarkdownParser} parsed. Only links to Freenet keys, through FProxy, and to http(s) URIs,
	 * through the confirmation page of fred, are made; images are shown only if the viewer wants it, and only from Freenet keys. The
	 * text is escaped by {@link HTMLNode}.
	 *
	 * @param viewer The identity which views the text, may be null: then images are shown as links.
	 * @param identityManager Used to link the author of a quote to his identity, may be null: then the author is shown as text.
	 */
	public static void elementsToHTML(HTMLNode parent, List<Quoting.TextElement> elements, OwnIdentity viewer, WoTIdentityManager identityManager) {
		elementsToHTML(parent, elements, viewer, identityManager, "fn");
	}

	/**
	 * As {@link #elementsToHTML(HTMLNode, List, OwnIdentity, WoTIdentityManager)}, with the prefix of the IDs of the footnotes and of the
	 * references to them, which makes them unique on the page: a page shows several messages.
	 *
	 * @param anchorPrefix Letters, digits and "-" only, starting with a letter.
	 */
	public static void elementsToHTML(HTMLNode parent, List<Quoting.TextElement> elements, OwnIdentity viewer, WoTIdentityManager identityManager,
			String anchorPrefix) {
		for (final Quoting.TextElement t : elements) {
			switch(t.mType) {
			case PlainText: {
				addTextToNode(parent, t.mContent);
				break;
			}

			case Bold: {
				HTMLNode child = parent.addChild("b", "");
			   	elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
			   	break;
			}
			
			case Image: {
				final String uriText = t.mAttributes.get(MarkdownParser.URI);
				final String alt = t.mAttributes.get(MarkdownParser.ALT);
				final String title = t.mAttributes.get(MarkdownParser.TITLE);
				final FreenetURI uri = imageURI(t, viewer);
				if(uri != null) {
					final HTMLNode image = parent.addChild(new HTMLNode("img", new String[] { "src", "alt", "loading" },
						new String[] { KeyLink.getAddress(uri), alt != null && !alt.isEmpty() ? alt : uri.toString(), "lazy" }));
					if(title != null)
						image.addAttribute("title", title);
					break;
				}
				// Shown as a link, whose text is the alternative text.
				final List<Quoting.TextElement> label = new ArrayList<Quoting.TextElement>(1);
				if(alt != null && !alt.isEmpty())
					label.add(plainText(alt));
				addLink(parent, uriText, title, label, viewer, identityManager, anchorPrefix);
				break;
			}

			case Link: {
				addLink(parent, t.mAttributes.get(MarkdownParser.URI), t.mAttributes.get(MarkdownParser.TITLE), t.mChildren, viewer,
					identityManager, anchorPrefix);
				break;
			}

			case Strikethrough: {
				HTMLNode child = parent.addChild("del", "");
				elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case Italic: {
				HTMLNode child = parent.addChild("i", "");
				elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case Code: {
				HTMLNode child = parent.addChild("span", "class", "code");
				elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case InlineCode: {
				HTMLNode child = parent.addChild("code", "");
				elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case Heading: {
				addHeading(parent, t, viewer, identityManager, anchorPrefix);
				break;
			}

			case Rule: {
				parent.addChild("span", new String[] { "class", "role" }, new String[] { "rule", "separator" });
				break;
			}

			case List: {
				addList(parent, t, viewer, identityManager, anchorPrefix);
				break;
			}

			case FootnoteReference: {
				final String number = t.mAttributes.get(MarkdownParser.NUMBER);
				final String reference = t.mAttributes.get(MarkdownParser.REFERENCE);
				if(number == null || !number.matches("[0-9]{1,9}") || reference == null || !reference.matches("[0-9]{1,9}"))
					break;
				parent.addChild("sup", "class", "footnote-ref").addChild("a", new String[] { "href", "id" },
					new String[] { "#" + anchorPrefix + "-fn-" + number, footnoteReferenceID(anchorPrefix, number, reference) }, number);
				break;
			}

			case Footnotes: {
				addFootnotes(parent, t, viewer, identityManager, anchorPrefix);
				break;
			}

			case Footnote: {
				// Only in the footnotes, which add them.
				elementsToHTML(parent, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case Table: {
				addTable(parent, t, viewer, identityManager, anchorPrefix);
				break;
			}

			case TableRow:
			case TableCell: {
				// Only in a table, which adds them.
				elementsToHTML(parent, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case ListItem: {
				// Only in a list, which adds it.
				elementsToHTML(parent, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}

			case Quote: {
				HTMLNode child = parent.addChild("span", "class", "quote");
				HTMLNode authorNode = child.addChild("span", "class", "author");

				final String specifiedAuthor = t.mAttributes.get(MarkdownParser.AUTHOR);
				// TODO: Put a link to the message
				// final String messageID = t.mAttributes.get(MarkdownParser.MESSAGE);

				if(specifiedAuthor == null) {
					authorNode.addChild("b", "Quote");
				} else {
					authorNode.addChild("b", "Unvalidated quote of "); // TODO: l10n
					
					// TODO: Move to proper class
					// mNickname + "@" + mID + "." + Freetalk.WOT_CONTEXT.toLowerCase();
					final Matcher matcher = FREETALK_ADDRESS.matcher(specifiedAuthor);
					
					if (identityManager == null || !matcher.matches()) {
						authorNode.addChild("b", specifiedAuthor);
					} else {
						try {
							final WoTIdentity author = identityManager.getIdentity(matcher.group(1));
							authorNode.addChild("a", new String[] { "class", "href", "title" },
									new String[] { "identity-link", Freetalk.WOT_PLUGIN_URI + "/ShowIdentity?id=" + author.getID(), "Web of Trust Page" })
									.addChild("abbr", new String[] { "title" }, new String[] { author.getID() })
									.addChild("span", "class", "name", author.getShortestUniqueName());
						} catch (NoSuchIdentityException e) {
							authorNode.addChild("b", specifiedAuthor + " (Unknown identity)"); // TODO: l10n
						}
					}
				}

				authorNode.addChild("#", ":");

				elementsToHTML(child, t.mChildren, viewer, identityManager, anchorPrefix);
				break;
			}
			}
		}
	}

	/**
	 * Adds a heading of the text. It is a span with the role "heading", not an h3 to h6, after which {@link HTMLNode#generate()} adds a line
	 * break and indentation, which "white-space: pre-wrap" would show. The headings of the text are below the title of the message, an h2:
	 * "#" is at level 3, "##" at level 4, and so on, up to 6. The class "heading-N" has the level of the Markdown, which the CSS shows.
	 */
	private static void addHeading(HTMLNode parent, Quoting.TextElement heading, OwnIdentity viewer, WoTIdentityManager identityManager, String anchorPrefix) {
		int level;
		try {
			level = Integer.parseInt(heading.mAttributes.get(MarkdownParser.LEVEL));
		} catch(NumberFormatException e) {
			level = 1;
		}
		level = Math.max(1, Math.min(6, level));
		final HTMLNode node = parent.addChild("span", new String[] { "class", "role", "aria-level" },
			new String[] { "heading heading-" + level, "heading", Integer.toString(Math.min(level + 2, 6)) });
		elementsToHTML(node, heading.mChildren, viewer, identityManager, anchorPrefix);
	}

	/**
	 * Adds a list of the text: spans with the roles "list" and "listitem", not ul, ol and li, into which {@link HTMLNode#generate()} adds
	 * line breaks and indentation, which "white-space: pre-wrap" would show. Each item has a marker, its number in an ordered list, a
	 * bullet which screen readers skip in other lists, then its content. A task starts with a read-only checkbox: ☑ or ☐ with the role
	 * "checkbox".
	 */
	private static void addList(HTMLNode parent, Quoting.TextElement list, OwnIdentity viewer, WoTIdentityManager identityManager, String anchorPrefix) {
		final String start = list.mAttributes.get(MarkdownParser.START);
		long number = -1;
		if(start != null) {
			try {
				number = Math.max(0, Long.parseLong(start));
			} catch(NumberFormatException e) {
				number = 1;
			}
		}

		final HTMLNode listNode = parent.addChild("span", new String[] { "class", "role" },
			new String[] { number >= 0 ? "list ordered" : "list", "list" });
		for(final Quoting.TextElement item : list.mChildren) {
			final HTMLNode itemNode = listNode.addChild("span", new String[] { "class", "role" }, new String[] { "list-item", "listitem" });
			if(number >= 0)
				itemNode.addChild("span", "class", "marker", (number++) + ".");
			else
				itemNode.addChild("span", new String[] { "class", "aria-hidden" }, new String[] { "marker", "true" }, "\u2022");

			final HTMLNode content = itemNode.addChild("span", "class", "item");
			final String checked = item.mAttributes.get(MarkdownParser.CHECKED);
			if(checked != null) {
				final boolean done = "true".equals(checked);
				content.addChild("span", new String[] { "class", "role", "aria-checked", "aria-readonly" },
					new String[] { "task", "checkbox", Boolean.toString(done), "true" }, done ? "\u2611" : "\u2610");
			}
			elementsToHTML(content, item.mType == Quoting.TextElementType.ListItem ? item.mChildren : Arrays.asList(item), viewer,
				identityManager, anchorPrefix);
		}
	}

	/**
	 * Adds a table of the text: spans with the roles "table", "row", "columnheader" and "cell", not table, tr and td, into which
	 * {@link HTMLNode#generate()} adds line breaks and indentation, which "white-space: pre-wrap" would show. The CSS shows them as a
	 * table, in a box which scrolls sideways if the table is wider than the page.
	 */
	private static void addTable(HTMLNode parent, Quoting.TextElement table, OwnIdentity viewer, WoTIdentityManager identityManager, String anchorPrefix) {
		final HTMLNode tableNode = parent.addChild("span", "class", "table-box")
			.addChild("span", new String[] { "class", "role" }, new String[] { "table", "table" });
		for(final Quoting.TextElement row : table.mChildren) {
			final boolean header = "true".equals(row.mAttributes.get(MarkdownParser.HEADER));
			final HTMLNode rowNode = tableNode.addChild("span", new String[] { "class", "role" },
				new String[] { header ? "row header" : "row", "row" });
			for(final Quoting.TextElement cell : row.mChildren) {
				final String align = cell.mAttributes.get(MarkdownParser.ALIGN);
				final String alignClass = "left".equals(align) || "center".equals(align) || "right".equals(align) ? " align-" + align : "";
				final HTMLNode cellNode = rowNode.addChild("span", new String[] { "class", "role" },
					new String[] { "cell" + alignClass, header ? "columnheader" : "cell" });
				elementsToHTML(cellNode, cell.mChildren, viewer, identityManager, anchorPrefix);
			}
		}
	}

	/** @return The ID of a reference to a footnote: "prefix-fnref-1" for the first reference to footnote 1, "prefix-fnref-1-2" for the second. */
	private static String footnoteReferenceID(String anchorPrefix, String number, String reference) {
		return anchorPrefix + "-fnref-" + number + ("1".equals(reference) ? "" : "-" + reference);
	}

	/**
	 * Adds the footnotes of the text, at its end: below a rule, a list as {@link #addList(HTMLNode, Quoting.TextElement, OwnIdentity,
	 * WoTIdentityManager, String)} adds, each footnote with its ID, which its references link to, and a link back to its first reference.
	 */
	private static void addFootnotes(HTMLNode parent, Quoting.TextElement footnotes, OwnIdentity viewer, WoTIdentityManager identityManager,
			String anchorPrefix) {
		final HTMLNode listNode = parent.addChild("span", "class", "footnotes")
			.addChild("span", new String[] { "class", "role" }, new String[] { "list ordered", "list" });
		for(final Quoting.TextElement footnote : footnotes.mChildren) {
			final String number = footnote.mAttributes.get(MarkdownParser.NUMBER);
			if(footnote.mType != Quoting.TextElementType.Footnote || number == null || !number.matches("[0-9]{1,9}"))
				continue;
			final HTMLNode itemNode = listNode.addChild("span", new String[] { "class", "role", "id" },
				new String[] { "list-item", "listitem", anchorPrefix + "-fn-" + number });
			itemNode.addChild("span", "class", "marker", number + ".");
			final HTMLNode content = itemNode.addChild("span", "class", "item");
			elementsToHTML(content, footnote.mChildren, viewer, identityManager, anchorPrefix);
			content.addChild("#", " ");
			content.addChild("a", new String[] { "class", "href" },
				new String[] { "footnote-back", "#" + footnoteReferenceID(anchorPrefix, number, "1") }, "\u21a9");
		}
	}

	/** @return The prefix of the IDs of the footnotes of the message: "m" and a hash of its ID, see {@link #elementsToHTML(HTMLNode, List,
	 *     OwnIdentity, WoTIdentityManager, String)}. */
	static String anchorPrefix(String messageID) {
		try {
			final byte[] hash = MessageDigest.getInstance("SHA-256").digest(messageID.getBytes("UTF-8"));
			final StringBuilder prefix = new StringBuilder("m");
			for(int i = 0; i < 6; ++i)
				prefix.append(String.format("%02x", hash[i] & 0xff));
			return prefix.toString();
		} catch(Exception e) {
			return "m" + Integer.toHexString(messageID.hashCode());
		}
	}

	/** A Freetalk address, "nickname@identityID.freetalk": its group 1 is the ID of the identity. */
	private static final Pattern FREETALK_ADDRESS = Pattern.compile(".*@([^@]+)\\." + Pattern.quote(Freetalk.WOT_CONTEXT.toLowerCase()));

	/**
	 * @return The Freenet key from which the image is inserted, or null if it is not inserted: The viewer does not want images, or its URI
	 *     is not a Freenet key, or leads out of it, see {@link KeyLink}. An image is never inserted from outside Freenet,
	 *     which would tell the site who reads the message.
	 */
	private static FreenetURI imageURI(Quoting.TextElement image, OwnIdentity viewer) {
		final String uriText = image.mAttributes.get(MarkdownParser.URI);
		if(viewer == null || !viewer.wantsImageDisplay() || uriText == null)
			return null;
		try {
			final FreenetURI uri = new FreenetURI(uriText);
			return KeyLink.getAddress(uri) != null ? uri : null;
		} catch (MalformedURLException e) {
			return null;
		}
	}

	private static Quoting.TextElement plainText(String content) {
		final Quoting.TextElement text = new Quoting.TextElement(Quoting.TextElementType.PlainText);
		text.mContent = content;
		return text;
	}

	/**
	 * @return The text of a link without links: an image which is not inserted is its alternative text, not a link in the link, and a link
	 *     is its text, which only a tree that the parser did not make has.
	 */
	private static List<Quoting.TextElement> withoutLinks(List<Quoting.TextElement> label, OwnIdentity viewer) {
		final List<Quoting.TextElement> result = new ArrayList<Quoting.TextElement>(label.size());
		for(final Quoting.TextElement element : label) {
			if(element.mType == Quoting.TextElementType.Image && imageURI(element, viewer) == null) {
				final String alt = element.mAttributes.get(MarkdownParser.ALT);
				result.add(plainText(alt != null && !alt.isEmpty() ? alt : String.valueOf(element.mAttributes.get(MarkdownParser.URI))));
			} else if(element.mType == Quoting.TextElementType.Link) {
				if(element.mChildren.isEmpty())
					result.add(plainText(String.valueOf(element.mAttributes.get(MarkdownParser.URI))));
				else
					result.addAll(withoutLinks(element.mChildren, viewer));
			} else if(!element.mChildren.isEmpty()) {
				final Quoting.TextElement copy = new Quoting.TextElement(element.mType, element.mAttributes);
				copy.mContent = element.mContent;
				copy.mChildren.addAll(withoutLinks(element.mChildren, viewer));
				result.add(copy);
			} else
				result.add(element);
		}
		return result;
	}

	/**
	 * Adds a link to the URI: a Freenet key through FProxy, an http(s) URI through the confirmation page of fred. Any other URI, and a key
	 * whose link would lead out of it, see {@link KeyLink}, is added as text.
	 *
	 * @param title The title of the link, may be null.
	 * @param label The text of the link. If empty, the URI is the text.
	 */
	private static void addLink(HTMLNode parent, String uriText, String title, List<Quoting.TextElement> label, OwnIdentity viewer,
			WoTIdentityManager identityManager, String anchorPrefix) {
		if(uriText == null) {
			elementsToHTML(parent, label, viewer, identityManager, anchorPrefix);
			return;
		}

		HTMLNode linkNode = null;
		final String lower = uriText.toLowerCase();
		if(lower.startsWith("http://") || lower.startsWith("https://")) {
			try {
				final URI uri = new URI(uriText);
				if(uri.getHost() != null)
					linkNode = new HTMLNode("a", "href", "/?_CHECKED_HTTP_=" + uri.toString());
			} catch(URISyntaxException e) {
				// Shown as text.
			}
		}
		if(linkNode == null && MarkdownParser.isLinkable(uriText)) {
			try {
				final FreenetURI uri = new FreenetURI(uriText);
				final String address = KeyLink.getAddress(uri);
				if(address != null) {
					linkNode = new HTMLNode("a", "href", address);
					if(title != null)
						linkNode.addAttribute("title", title);
				}
				if(address != null && label.isEmpty()) {
					linkNode.addChild("abbr", "title", uri.toString(), uri.toShortString());
					parent.addChild(linkNode);
					return;
				}
			} catch(MalformedURLException e) {
				// Shown as text.
			}
		}

		if(linkNode == null) {
			// Not a link which may be shown: the text, then the URI, as text.
			if(!label.isEmpty()) {
				elementsToHTML(parent, label, viewer, identityManager, anchorPrefix);
				parent.addChild("#", " (" + uriText + ")");
			} else
				parent.addChild("#", uriText);
			return;
		}

		if(title != null && linkNode.getAttribute("title") == null)
			linkNode.addAttribute("title", title);
		parent.addChild(linkNode);
		if(label.isEmpty())
			linkNode.addChild("#", uriText);
		else
			elementsToHTML(linkNode, withoutLinks(label, viewer), viewer, identityManager, anchorPrefix);
	}

	private static void addTextToNode(HTMLNode parent, String text) {
		String[] lines = text.split("\r?\n", -1);

		parent.addChild("#", lines[0]);
		for(int i = 1; i < lines.length; i++) {
			parent.addChild("br");
			parent.addChild("#", lines[i]);
		}
	}

	/**
	 * @return The amounts of identities which trust the author, which distrust him, which he trusts and which he distrusts, as got by
	 *     {@link #getTrustCountsOfAuthors()}, or null if they are not known: They were never fetched from WoT, they are fetched in the
	 *     background then, or the author was added after.
	 */
	private TrustCounts getTrustCounts(Identity author) {
		return mTrustCounts.get(author.getID());
	}

	/**
	 * Gets the trust counts of each author of the thread from the cache of the identity manager, see {@link #mTrustCounts}, before
	 * {@link #make()} takes its locks. Does not wait for WoT: The counts which are not known are fetched in the background.
	 *
	 * Failures are ignored: The author box then shows that the value is unknown.
	 */
	private void getTrustCountsOfAuthors() {
		final HashSet<String> authorIDs = new HashSet<String>();
		try {
			synchronized(mBoard) {
				final BoardThreadLink thread = mBoard.getThreadLink(mThreadID);
				authorIDs.add(thread.getAuthorID());
				for(BoardReplyLink reply : mBoard.getAllThreadReplies(thread.getThreadID(), false))
					authorIDs.add(reply.getAuthorID());
			}
		} catch(NoSuchMessageException e) {
			return; // make() shows that the thread was deleted
		} catch(RuntimeException e) {
			Logger.normal(this, "Getting the authors of the thread failed, the board was maybe deleted meanwhile", e);
			return;
		}

		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		final ArrayList<WoTIdentity> authors = new ArrayList<WoTIdentity>(authorIDs.size());
		for(String authorID : authorIDs) {
			try {
				authors.add(identityManager.getIdentity(authorID));
			} catch(NoSuchIdentityException e) {
				// Not downloaded, or deleted meanwhile
			}
		}

		mTrustCounts = identityManager.getTrustCounts(authors);
	}

	private void addTrustersInfo(HTMLNode parent, Identity author) throws Exception {
		final TrustCounts counts = getTrustCounts(author);
		String trustedBy = counts != null ? String.valueOf(counts.trustedBy) : "?";
		String distrustedBy = counts != null ? String.valueOf(counts.distrustedBy) : "?";

		parent.addChild("abbr", new String[]{"title", "class"}, new String[]{ l10n().getString("Common.WebOfTrust.TrustedByCount.Description"), "trust-count"},
				trustedBy);

		parent.addChild("#", " / ");

		parent.addChild("abbr", new String[]{"title", "class"}, new String[]{ l10n().getString("Common.WebOfTrust.DistrustedByCount.Description"), "distrust-count"},
				distrustedBy);
	}

	private void addTrusteesInfo(HTMLNode parent, Identity author) throws Exception {
		final TrustCounts counts = getTrustCounts(author);
		String trustsCount = counts != null ? String.valueOf(counts.trusts) : "?";
		String distrustsCount = counts != null ? String.valueOf(counts.distrusts) : "?";

		parent.addChild("abbr", new String[]{"title", "class"},
				new String[]{ l10n().getString("Common.WebOfTrust.PositiveGivenTrustsCount.Description"), "trust-count"},
				trustsCount);

		parent.addChild("#", " / ");

		parent.addChild("abbr", new String[]{"title", "class"},
				new String[]{ l10n().getString("Common.WebOfTrust.NegativeGivenTrustsCount.Description"), "distrust-count"},
				distrustsCount);
	}

	private void addReplyButton(HTMLNode parent, String parentMessageID) {
		parent = parent.addChild("div", "class", "reply-button");
		HTMLNode newReplyForm = addFormChild(parent, Freetalk.PLUGIN_URI + "/NewReply", "NewReplyPage");
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "ParentThreadID", mThread.getThreadID()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "ParentMessageID", parentMessageID});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit", l10n().getString("ThreadPage.ReplyButton") });
	}

	private void addRateButton(HTMLNode parent, Message message, int change, int newTrust) {
		parent = parent.addChild("div", "class", "button-row-button");
		HTMLNode newReplyForm = addFormChild(parent, Freetalk.PLUGIN_URI + "/ChangeTrust", "ChangeTrustPage");
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "ThreadID", mThread.getThreadID()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "MessageID", message.getID()});
		newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "TrustChange", String.valueOf(change)});
		
		if(change >= 0) {
			newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit",
					l10n().getString("ThreadPage.Rating.Rate.Good.Text", "points", "+" + change)});
		} else { // distrust button
			if(newTrust >= 0) {
				newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit",
						l10n().getString("ThreadPage.Rating.Rate.Bad.Text", "points", Integer.toString(change))});
			} else {
				newReplyForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit",
						l10n().getString("ThreadPage.Rating.Rate.Ignore.Text", "points", Integer.toString(change))});
			}
		}
	}

	private void addRemoveRatingButton(HTMLNode parent, Message message, WoTMessageRating rating) {
		parent = parent.addChild("div", "class", "button-row-button");
		HTMLNode removeRatingForm = addFormChild(parent, Freetalk.PLUGIN_URI + "/ChangeTrust", "ChangeTrustPage");
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "ThreadID", mThread.getThreadID()});
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "MessageID", message.getID()});
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "RemoveRating", "true"});
		removeRatingForm.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit",
				l10n().getString(rating.isTrustChangePending() ? "ThreadPage.Rating.Remove.TrustChangePendingText" : "ThreadPage.Rating.Remove.Text",
					"points", (rating.getValue() >=0  ? "+" : "") + rating.getValue()) });
	}

	private void addMarkThreadAsUnreadButton(final HTMLNode actions) {
		HTMLNode span = actions.addChild("div", "class", "mark-unread-button");

		HTMLNode markAsUnreadButton = addFormChild(span, Freetalk.PLUGIN_URI + "/showThread", "ThreadPage");
		markAsUnreadButton.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "OwnIdentityID", mOwnIdentity.getID()});
		markAsUnreadButton.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "BoardName", mBoard.getName()});
		markAsUnreadButton.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "ThreadID", mThread.getThreadID()});
		markAsUnreadButton.addChild("input", new String[] {"type", "name", "value"}, new String[] {"hidden", "MarkThreadAsUnread", "true"});
		markAsUnreadButton.addChild("input", new String[] {"type", "name", "value"}, new String[] {"submit", "submit", l10n().getString("ThreadPage.MarkAsUnreadButton") });
	}

	/**
	 * @return The headers of the message by the key of their name: What its author published, as others see it too. Nothing which only this
	 *     node knows, as when the message was downloaded.
	 */
	private static Map<String, String> getHeaders(Message message) {
		final Map<String, String> headers = new LinkedHashMap<String, String>();
		headers.put("ThreadPage.Headers.Author", message.getAuthor().getFreetalkAddress());
		final SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT);
		utc.setTimeZone(TimeZone.getTimeZone("UTC"));
		headers.put("ThreadPage.Headers.Date", utc.format(message.getDate()));

		final StringBuilder boards = new StringBuilder();
		for(Board board : message.getBoards())
			boards.append(boards.length() > 0 ? ", " : "").append(board.getName());
		headers.put("ThreadPage.Headers.Boards", boards.toString());
		try {
			headers.put("ThreadPage.Headers.ReplyToBoard", message.getReplyToBoard().getName());
		} catch(NoSuchBoardException e) { }

		headers.put("ThreadPage.Headers.MessageID", message.getID());
		try {
			headers.put("ThreadPage.Headers.ThreadID", message.getThreadID());
		} catch(NoSuchMessageException e) { }
		try {
			headers.put("ThreadPage.Headers.ParentID", message.getParentID());
		} catch(NoSuchMessageException e) { }
		headers.put("ThreadPage.Headers.URI", message.getURI().toString());
		return headers;
	}

	/** Adds the headers of a message, which newsreaders show on request, closed. */
	static void addHeaders(HTMLNode parent, Map<String, String> headers, BaseL10n l10n) {
		final HTMLNode details = parent.addChild("details", "class", "message-headers secondary");
		details.addChild("summary", l10n.getString("ThreadPage.Headers"));
		final HTMLNode list = details.addChild("dl");
		for(Map.Entry<String, String> header : headers.entrySet()) {
			list.addChild("dt", l10n.getString(header.getKey()));
			list.addChild("dd", header.getValue());
		}
	}

	private void makeBreadcrumbs() {
		BreadcrumbTrail trail = new BreadcrumbTrail(l10n());
		BoardsPage.addBreadcrumb(trail);
		BoardPage.addBreadcrumb(trail, mBoard);
		if(mThread != null)
			ThreadPage.addBreadcrumb(trail, mBoard, mThread);
		mContentNode.addChild(trail.getHTMLNode());
	}
	
	public static String getFirstUnreadURI(final SubscribedBoard board, final BoardThreadLink thread) {
		return getURI(board, thread) + "#FirstUnreadMessage";
	}

	public static String getURI(final SubscribedBoard board, final BoardThreadLink thread) {
		return getURI(board.getName(), thread.getThreadID());
	}

	public static String getURI(final String boardName, final String threadID) {
		return Freetalk.PLUGIN_URI + "/showThread?BoardName=" + boardName + "&ThreadID=" + threadID;
	}

	public static URI getURI(final String boardName, final String threadID, final String messageID) {
		try {
			return new URI(Freetalk.PLUGIN_URI + "/showThread?BoardName=" + boardName + "&ThreadID=" + threadID + "#" + messageID);
		} catch (URISyntaxException e) {
			throw new RuntimeException(e);
		}
	}

	/** @return The index of the messages on the page: {@link #mThread}, then the given replies. */
	private ThreadIndex makeIndex(List<BoardReplyLink> replies) {
		final List<ThreadIndex.Entry> entries = new ArrayList<ThreadIndex.Entry>(replies.size() + 1);
		entries.add(makeIndexEntry(mThread));
		for(BoardReplyLink reply : replies)
			entries.add(makeIndexEntry(reply));
		return new ThreadIndex(entries);
	}

	private static ThreadIndex.Entry makeIndexEntry(BoardMessageLink ref) {
		String parentID = null;
		String author = null;
		int attachmentCount = 0;
		try {
			final Message message = ref.getMessage();
			attachmentCount = message.getAttachmentCount();
			author = message.getAuthor().getShortestUniqueName();
			parentID = message.getParentID();
		} catch(NoSuchMessageException e) {
			// Not downloaded, or it is a thread, which has no parent
		}
		return new ThreadIndex.Entry(ref.getMessageID(), parentID, author, ref.getMessageDate(), ref.wasRead(), attachmentCount);
	}

	/**
	 * @return The replies of {@link #mThread} sorted by date, except that a reply is never shown before its parent: a
	 *     reply which is dated before its parent, e.g. because the clock of its author was wrong, is moved after it.
	 */
	private List<BoardReplyLink> getRepliesInDisplayOrder() {
		final List<BoardReplyLink> replies = new ArrayList<BoardReplyLink>();
		final List<String> ids = new ArrayList<String>();
		final List<String> parentIDs = new ArrayList<String>();
		
		for(BoardReplyLink reply : mBoard.getAllThreadReplies(mThread.getThreadID(), true)) {
			replies.add(reply);
			ids.add(reply.getMessageID());
			String parentID = null;
			try {
				parentID = reply.getMessage().getParentIDSafe();
			} catch(MessageNotFetchedException e) {
				// Not downloaded yet: we do not know its parent, keep its place.
			}
			parentIDs.add(parentID);
		}
		
		final List<BoardReplyLink> result = new ArrayList<BoardReplyLink>(replies.size());
		for(int index : getDisplayOrder(ids, parentIDs))
			result.add(replies.get(index));
		return result;
	}
	
	/**
	 * @param ids The IDs of the replies, sorted by date.
	 * @param parentIDs For each reply the ID of its parent, or null if it is unknown.
	 * @return The indexes of the replies in the order in which they shall be shown: the given order, except that a reply
	 *     whose parent is in the list comes after its parent.
	 */
	static List<Integer> getDisplayOrder(List<String> ids, List<String> parentIDs) {
		final Set<String> idsInList = new HashSet<String>(ids);
		final Set<String> shown = new HashSet<String>();
		final Map<String, List<Integer>> waitingForParent = new HashMap<String, List<Integer>>();
		final List<Integer> order = new ArrayList<Integer>(ids.size());
		
		for(int i = 0; i < ids.size(); ++i) {
			final String parentID = parentIDs.get(i);
			if(parentID != null && idsInList.contains(parentID) && !shown.contains(parentID)
					&& !parentID.equals(ids.get(i))) {
				List<Integer> waiting = waitingForParent.get(parentID);
				if(waiting == null) {
					waiting = new ArrayList<Integer>();
					waitingForParent.put(parentID, waiting);
				}
				waiting.add(i);
				continue;
			}
			addToDisplayOrder(i, ids, order, shown, waitingForParent);
		}
		
		// Replies whose parent was never shown, which can only happen with a cycle of parents: keep them anyway.
		if(order.size() < ids.size()) {
			final Set<Integer> placed = new HashSet<Integer>(order);
			for(int i = 0; i < ids.size(); ++i) {
				if(!placed.contains(i))
					order.add(i);
			}
		}
		return order;
	}
	
	/** Adds the reply, then those which wait for it, and so on. No recursion: strangers can make a chain of any length. */
	private static void addToDisplayOrder(int index, List<String> ids, List<Integer> order, Set<String> shown,
			Map<String, List<Integer>> waitingForParent) {
		final ArrayDeque<Integer> stack = new ArrayDeque<Integer>();
		stack.push(index);
		while(!stack.isEmpty()) {
			final int current = stack.pop();
			order.add(current);
			shown.add(ids.get(current));
			final List<Integer> waiting = waitingForParent.remove(ids.get(current));
			if(waiting != null) {
				for(int i = waiting.size() - 1; i >= 0; --i)
					stack.push(waiting.get(i));
			}
		}
	}

	/**
	 *
	 * @param trail
	 * @param board
	 * @param firstMessageInThread The thread itself if it was downloaded already, if not, the first reply
	 * @param threadID
	 */
	public static void addBreadcrumb(BreadcrumbTrail trail, SubscribedBoard board, BoardThreadLink myThread) {
		Message firstMessage = null;

		try {
			firstMessage = myThread.getMessage();
		}
		catch (MessageNotFetchedException e) { // The thread was not downloaded yet, we use it's first reply for obtaining the information in the breadcrumb
			synchronized(board) {
			for(BoardReplyLink ref : board.getAllThreadReplies(myThread.getThreadID(), true)) {
				try  {
					firstMessage = ref.getMessage();
					break;
				} catch(MessageNotFetchedException e1) { }
			}
			}
		}

		if(firstMessage == null)
			throw new RuntimeException("Thread neither has a thread message nor any replies: " + myThread);

		trail.addBreadcrumbInfo(maxLength(firstMessage.getTitle(), 30), getURI(board, myThread));
	}
}
