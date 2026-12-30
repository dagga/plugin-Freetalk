/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Version;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.NotFetchedFromWoTYetException;
import plugins.Freetalk.exceptions.NotInTrustTreeException;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.tasks.PersistentTaskManager;
import freenet.clients.http.InfoboxNode;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageNode;
import freenet.clients.http.RedirectException;
import freenet.clients.http.ToadletContext;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

/**
 * Basic implementation of the WebPage interface. It contains common features
 * for every WebPages.
 * 
 * @author Julien Cornuwel (batosai@freenetproject.org), xor
 */
public abstract class WebPageImpl implements WebPage {

	/** Null for a page of {@link #WebPageImpl(Freetalk, HTTPRequest)}. */
	protected final WebInterface mWebInterface;
	
	/** A reference to Freetalk */
	protected final Freetalk mFreetalk;
	
	/** The node's pagemaker */
	protected final PageMaker mPM;
	
	/** The request performed by the user */
	protected final HTTPRequest mRequest;
	
	/**
	 * The OwnIdentity which is viewing this page.
	 */
	protected final OwnIdentity mOwnIdentity;
	
	protected HTMLNode mContentNode;

	protected final URI logIn;
	
    protected final BaseL10n baseL10n;
	
	/**
	 * Creates a new WebPageImpl. It is abstract because only a subclass can run
	 * the desired make() method to generate the content.
	 * @param viewer The OwnIdentity which is viewing this page.
	 * @param request
	 *            the request from the user.
	 * @param _baseL10n TODO
	 * @param mFreetalk
	 *            a reference to Freetalk, used to get references to database,
	 *            client, whatever is needed.
	 */
    @Deprecated
	public WebPageImpl(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		
		try {
			logIn = new URI(Freetalk.PLUGIN_URI+"/LogIn");
		} catch (URISyntaxException e) {
			throw new Error(e);
		}
		
		mWebInterface = myWebInterface;
		
		mFreetalk = mWebInterface.getFreetalk();
		
		mPM = mWebInterface.getPageMaker();
		
		mOwnIdentity = viewer;

		mRequest = request;

		baseL10n = _baseL10n;
	}
    
	/**
	 * @param myWebInterface The WebInterface to which this page belongs.
	 * @param viewer The OwnIdentity which is viewing this page.
	 * @param request The request from the user.
	 */
	public WebPageImpl(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request) {
		
		try {
			logIn = new URI(Freetalk.PLUGIN_URI+"/LogIn");
		} catch (URISyntaxException e) {
			throw new Error(e);
		}
		
		mWebInterface = myWebInterface;
		
		mFreetalk = mWebInterface.getFreetalk();
		
		mPM = mWebInterface.getPageMaker();
		
		mOwnIdentity = viewer;

		mRequest = request;

		baseL10n = myWebInterface.l10n();
	}

	/** For a page which is shown while there is no {@link WebInterface}, because Freetalk did not start, see {@link OldDatabaseNotice}. */
	WebPageImpl(Freetalk freetalk, HTTPRequest request) {
		logIn = URI.create(Freetalk.PLUGIN_URI + "/LogIn");
		mWebInterface = null;
		mFreetalk = freetalk;
		mPM = freetalk.getPluginRespirator().getPageMaker();
		mOwnIdentity = null;
		mRequest = request;
		baseL10n = freetalk.getBaseL10n();
	}

	/**
	 * Generates the HTML code that will be sent to the browser.
	 * 
	 * @return HTML code of the page.
	 * @throws RedirectException 
	 */
	@Override public final String toHTML(ToadletContext ctx) throws RedirectException {
		PageNode page;
		if(mOwnIdentity != null)
			page = mPM.getPageNode(Freetalk.PLUGIN_TITLE + " - " + mOwnIdentity.getShortestUniqueName(), ctx);
		else
			page = mPM.getPageNode(Freetalk.PLUGIN_TITLE, ctx);
		page.addCustomStyleSheet(Freetalk.PLUGIN_URI + "/css/freetalk.css");
		page.content.addAttribute("class", "freetalk");

		if(mOwnIdentity != null && !(this instanceof TaskPage)) {
			PersistentTaskManager taskManager = mFreetalk.getTaskManager();
			
			// TODO: Use a timeout here when trying to acquire the lock, the tasks are being displayed on every page anyway, so it does not matter if they are not
			// being displayed once due to the task manager being locked.
			final ArrayList<WebPage> taskPages = new ArrayList<WebPage>();
			synchronized(taskManager) { 
				for(PersistentTask task :taskManager.getVisibleTasks(mOwnIdentity))
					taskPages.add(task.display(mWebInterface));
			}
			// Not while holding the lock: A task page may ask WoT, for example the introduction puzzles.
			for(WebPage taskPage : taskPages)
				taskPage.addToPage(page.content);
		}
		
		addToPage(page.content);
		page.content.addChild("footer", "class", "version", VERSION);
		if(mAutoRefreshSeconds > 0) {
			page.headNode.addChild("meta", new String[] { "http-equiv", "content" },
				new String[] { "refresh", Integer.toString(mAutoRefreshSeconds) });
		}
		return page.outer.generate();
	}

	/** Computed only once: The revision is read from a file in the JAR. */
	static final String VERSION = describeVersion(Version.getMarketingVersion(), Version.getRealVersion());

	/**
	 * @param version Release and Git revision, see {@link Version#getMarketingVersion()}.
	 * @return The text at the bottom of all pages, for example "Freetalk 0.3 \u00b7 build 26". A test version has its revision, too.
	 */
	static String describeVersion(String version, long build) {
		final String[] releaseAndRevision = version.split(" ", 2);
		final String release = releaseAndRevision[0];
		final String text = Freetalk.PLUGIN_TITLE + " " + release + " \u00b7 build " + build;
		if(releaseAndRevision.length < 2 || releaseAndRevision[1].equals("v" + release))
			return text;
		return text + " \u00b7 " + releaseAndRevision[1];
	}

	/** See {@link #setAutoRefresh(int)}. 0 if the page is not reloaded. */
	private int mAutoRefreshSeconds = 0;

	/**
	 * Makes the browser reload the page after the given delay, for a page which waits for something, e.g. for WoT. Call it from
	 * {@link #make()}. Only works when the page is shown on its own, see {@link #toHTML(ToadletContext)}.
	 */
	protected final void setAutoRefresh(final int seconds) {
		mAutoRefreshSeconds = seconds;
	}

	/** @return The delay set by {@link #setAutoRefresh(int)}, 0 if none. */
	final int getAutoRefresh() {
		return mAutoRefreshSeconds;
	}
	
	/**
	 * Adds this WebPage to the given page as a HTMLNode.
	 * @throws RedirectException 
	 */
	@Override public final void addToPage(HTMLNode contentNode) throws RedirectException {
		mContentNode = contentNode;
		make();
	}

	/**
	 * The level of the heading of a box on the page, below the title of the page, the h1 of FProxy. See {@link #boxHeading(String, int)}.
	 */
	static final int BOX_HEADING_LEVEL = 2;

	/** The level of the heading of a box inside a box, see {@link #addContentBox(HTMLNode, String)}. */
	static final int INNER_BOX_HEADING_LEVEL = BOX_HEADING_LEVEL + 1;

	/**
	 * Gets the header of a box: A heading of the given level, so a screen reader can list the boxes of a page and jump to them.
	 * freetalk.css shows it like the text of the header which the FProxy theme styles.
	 *
	 * @param level 2 for a box on the page, 3 for a box inside it, etc.
	 */
	static HTMLNode boxHeading(String title, int level) {
		return boxHeading(new HTMLNode("#", title), level);
	}

	/** Gets the header of a box whose content is the given node, e.g. a label. See {@link #boxHeading(String, int)}. */
	static HTMLNode boxHeading(HTMLNode content, int level) {
		if(level < 1 || level > 6)
			throw new IllegalArgumentException("Invalid heading level: " + level);
		final HTMLNode heading = new HTMLNode("h" + level, "class", "box-title");
		heading.addChild(content);
		return heading;
	}

	/** Gets a box whose header is a heading of the given level, see {@link #boxHeading(String, int)}. */
	static InfoboxNode getInfobox(PageMaker pageMaker, String title, int level) {
		return pageMaker.getInfobox(boxHeading(title, level));
	}

	/**
	 * Gets a box whose header is a heading of the given level with the given ID: The heading can name a group of controls of the box, see
	 * {@link #addRadioGroup(HTMLNode, String)}.
	 */
	static InfoboxNode getInfobox(PageMaker pageMaker, String title, int level, String headingID) {
		final HTMLNode heading = boxHeading(title, level);
		heading.addAttribute("id", headingID);
		return pageMaker.getInfobox(heading);
	}

	/** Gets an alert box whose header is a heading of the given level, see {@link #boxHeading(String, int)}. */
	static InfoboxNode getAlertInfobox(PageMaker pageMaker, String title, int level) {
		return pageMaker.getInfobox("infobox-alert", boxHeading(title, level));
	}

	/**
	 * Adds the box to the parent.
	 *
	 * @return The content of the box: What is added to it is inside the div.infobox-content which the FProxy themes style, e.g. with a
	 *         padding.
	 */
	static HTMLNode addInfobox(HTMLNode parent, InfoboxNode box) {
		parent.addChild(box.outer);
		return box.content;
	}

	/**
	 * Adds a new InfoBox to the WebPage. Its header is a heading of level 2, see {@link #boxHeading(String, int)}.
	 * 
	 * @param title The title of the desired InfoBox
	 * @return the contentNode of the newly created InfoBox
	 */
	protected final HTMLNode addContentBox(String title) {
		return addInfobox(mContentNode, getInfobox(mPM, title, BOX_HEADING_LEVEL));
	}
	
	/**
	 * Adds a new Infobox to the given node, e.g. inside another Infobox: Its header is a heading of level 3, see
	 * {@link #boxHeading(String, int)}.
	 * @param title The title of the desired Infobox
	 * @return the contentNode of the newly created Infobox
	 */
	protected final HTMLNode addContentBox(HTMLNode parent, String title) {
		return addContentBox(parent, title, INNER_BOX_HEADING_LEVEL);
	}

	/**
	 * Adds a new Infobox to the given node, whose header is a heading of the given level, see {@link #boxHeading(String, int)}: 2 for a
	 * box on the page, 4 for a box in a box in a box.
	 * @return the contentNode of the newly created Infobox
	 */
	protected final HTMLNode addContentBox(HTMLNode parent, String title, int headingLevel) {
		return addInfobox(parent, getInfobox(mPM, title, headingLevel));
	}
	
	/**
	 * Adds a new Infobox to the given node, whose heading, of level 3, has the given ID: The heading can name a group of controls of the
	 * box, see {@link #addRadioGroup(HTMLNode, String)}.
	 * @return the contentNode of the newly created Infobox
	 */
	protected final HTMLNode addContentBoxWithHeadingID(HTMLNode parent, String title, String headingID) {
		return addInfobox(parent, getInfobox(mPM, title, INNER_BOX_HEADING_LEVEL, headingID));
	}
	
	/**
	 * Adds a new Infobox to the given node, whose header is the label of the form control with the given ID: A click on the header
	 * focuses the control, and a screen reader reads the header with it. The header is a heading of level 3, the box is inside the box
	 * of the form, see {@link #addContentBox(HTMLNode, String)}.
	 * @return the contentNode of the newly created Infobox
	 */
	protected final HTMLNode addLabelledContentBox(HTMLNode parent, String title, String controlID) {
		return addInfobox(parent, getLabelledInfobox(mPM, title, controlID, INNER_BOX_HEADING_LEVEL));
	}

	/**
	 * Gets a box whose header is a heading of the given level, see {@link #boxHeading(String, int)}, which holds the label of the form
	 * control with the given ID.
	 */
	static InfoboxNode getLabelledInfobox(PageMaker pageMaker, String title, String controlID, int level) {
		return pageMaker.getInfobox(boxHeading(new HTMLNode("label", "for", controlID, title), level));
	}

	/**
	 * Adds a radio button or a checkbox inside the label which holds its text: A click on the text selects it, and a screen reader reads
	 * the text with it.
	 *
	 * @param type "radio" or "checkbox".
	 * @return The label.
	 */
	static HTMLNode addLabelledInput(HTMLNode parent, String type, String name, String value, boolean checked, String text) {
		final HTMLNode label = parent.addChild("label");
		final HTMLNode input = label.addChild("input", new String[] { "type", "name", "value" }, new String[] { type, name, value });
		if(checked)
			input.addAttribute("checked", "checked");
		label.addChild("#", text);
		return label;
	}

	/**
	 * Adds a group for radio buttons, named by the element with the given ID, e.g. the heading of their box: A screen reader announces
	 * the name of the group with the radio button which gets the focus. Unlike a fieldset, it does not repeat the heading with a legend.
	 *
	 * @return The group, to which the radio buttons are added, see {@link #addLabelledInput(HTMLNode, String, String, String, boolean,
	 *         String)}.
	 */
	static HTMLNode addRadioGroup(HTMLNode parent, String labelID) {
		return parent.addChild("div", new String[] { "role", "aria-labelledby" }, new String[] { "radiogroup", labelID });
	}

	/**
	 * Adds a label and the text input which it names: A click on the label focuses the input, and a screen reader reads the label with
	 * it. The ID of the input is its name.
	 *
	 * @return The input.
	 */
	static HTMLNode addLabelledTextInput(HTMLNode parent, String text, String name, String size, String value) {
		parent.addChild("label", "for", name, text);
		return parent.addChild("input", new String[] { "type", "name", "id", "size", "value" }, new String[] { "text", name, name, size, value });
	}

	/**
	 * Adds an alert box to the given node, e.g. inside a box: Its header is a heading of level 3, see {@link #boxHeading(String, int)}.
	 * @return The content of the box.
	 */
	protected final HTMLNode addAlertBox(HTMLNode parent, String title) {
		return addInfobox(parent, getAlertInfobox(mPM, title, INNER_BOX_HEADING_LEVEL));
	}
	
	/** Adds an alert box to the page: Its header is a heading of level 2, see {@link #boxHeading(String, int)}. */
	protected final HTMLNode addAlertBox(String title) {
		return addInfobox(mContentNode, getAlertInfobox(mPM, title, BOX_HEADING_LEVEL));
	}
	
	/** Adds the box in which the user chooses the files for a new message. It must be after the other fields, see {@link AttachmentForm#isSet(String)}. */
	final void addAttachmentBox(HTMLNode form, AttachmentForm attachments, String uri, boolean showErrors) {
		attachments.addTo(addContentBoxWithHeadingID(form, l10n().getString("AttachmentForm.Header"), AttachmentForm.BOX_ID), uri, showErrors);
	}

	/** Tells at the start of the page why files of a new message were not accepted. Does nothing if all were. */
	final void addFileErrorBox(AttachmentForm attachments, String headerKey) {
		if(attachments.hasErrors())
			attachments.addErrors(addAlertBox(l10n().getString(headerKey)));
	}

	protected HTMLNode addFormChild(HTMLNode parentNode, String target, String name) {
		return mFreetalk.getPluginRespirator().addFormChild(parentNode, target, name);
	}
	
	/**
	 * Sets the header of the column of a table cell as its "data-label": On a small screen freetalk.css shows each row of a list as a
	 * block, with the header before the content of each cell.
	 *
	 * @return The cell.
	 */
	static HTMLNode setColumnLabel(HTMLNode cell, String columnHeader) {
		cell.addAttribute("data-label", columnHeader);
		return cell;
	}

	/**
	 * Adds a box for the search and the groups of links which choose what a page shows. The stylesheet shows them in one line if the
	 * page is wide enough. Each group has a "filter-label", and the rest in one "filter-controls".
	 */
	static HTMLNode addFilterBox(HTMLNode parent) {
		return parent.addChild("div", "class", "filters");
	}

	/**
	 * Adds a group for links which choose what a page shows, to a {@link #addFilterBox(HTMLNode)} if there are several.
	 * @return The parent for {@link #addFilterLink(HTMLNode, String, String, boolean)}.
	 */
	static HTMLNode addFilterLinks(HTMLNode parent, String label) {
		final HTMLNode links = parent.addChild("div", new String[] { "class", "role", "aria-label" }, new String[] { "filter-links", "group", label });
		links.addChild("span", "class", "filter-label", label);
		return links.addChild("span", "class", "filter-controls");
	}

	/**
	 * @param isCurrent True if the page shows this already.
	 * @return The link.
	 */
	static HTMLNode addFilterLink(HTMLNode links, String text, String uri, boolean isCurrent) {
		links.addChild("#", " ");
		final HTMLNode link = links.addChild("a", "href", uri, text);
		if(isCurrent)
			link.addAttribute("aria-current", "true");
		return link;
	}

	/** @return The score of the identity in the view of {@link #mOwnIdentity}, "?" if it is not known. */
	final String getScoreText(Identity identity) {
		try {
			// TODO: Get rid of the cast somehow
			final int score = ((WoTOwnIdentity)mOwnIdentity).getScoreFor((WoTIdentity)identity);
			return score == Integer.MAX_VALUE ? l10n().getString("Common.WebOfTrust.Score.Infinite") : Integer.toString(score);
		} catch(NotInTrustTreeException e) {
			return l10n().getString("Common.WebOfTrust.ScoreNull");
		} catch(NotFetchedFromWoTYetException e) {
			// Being fetched in the background, it must not be fetched while holding locks
		} catch(Exception e) {
			Logger.error(this, "getScoreFor() failed", e);
		}
		return "?";
	}

	/** Adds the marker of a board, thread or message which has something the user did not read yet: the same one on all pages. */
	static HTMLNode addUnreadMarker(HTMLNode parent, BaseL10n l10n) {
		final String text = l10n.getString("Common.Unread");
		return parent.addChild("span", new String[] { "class", "role", "aria-label", "title" }, new String[] { "unread-marker", "img", text, text }, "\u25CF");
	}

	/** @return The date in the time zone of the node: the same format on all pages and in all languages, so dates can be compared. */
	static String formatDate(Date date) {
		return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(date);
	}

	/** Adds a date, see {@link #formatDate(Date)}. */
	static HTMLNode addDate(HTMLNode parent, Date date) {
		final SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.ROOT);
		utc.setTimeZone(TimeZone.getTimeZone("UTC"));
		return parent.addChild("time", "datetime", utc.format(date), formatDate(date));
	}

	/** Adds a date of a message list, which has only the day, in UTC. */
	static HTMLNode addDay(HTMLNode parent, Date date) {
		final SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
		utc.setTimeZone(TimeZone.getTimeZone("UTC"));
		return parent.addChild("time", "datetime", utc.format(date), utc.format(date));
	}

	protected static String maxLength(String s, int max) {
		if(s.length() > max) {
			s = s.substring(0, max-3) + "...";
		}
		return s;
	}
	
    protected BaseL10n l10n() {
        return baseL10n;
    }
}
