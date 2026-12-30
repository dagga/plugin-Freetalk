/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Identity;
import plugins.Freetalk.MessageStatistics;
import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.NoSuchIdentityException;

import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * 
 * @author xor, saces
 */
public final class IdentityEditor extends WebPageImpl {

	/** The number of known identities on a page of the list. */
	static final int PAGE_SIZE = 50;

	public IdentityEditor(WebInterface myWebInterface, OwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);
	}

	@Override public final void make() throws RedirectException {
		if(mOwnIdentity == null)
			throw new RedirectException(logIn);
		maybeDeleteOwnIdentity();
		final MessageStatistics statistics = mFreetalk.getMessageManager().getMessageStatistics();
		makeOwnIdentitiesBox(statistics);
		makeKnownIdentitiesBox(statistics);
	}
	
	/**
	 * Deletes the own identity which the user asked to delete, see {@link #makeDeleteOwnIdentityForm(HTMLNode, OwnIdentity)}: Freetalk
	 * never deletes own identities automatically, see {@link WoTIdentityManager#deleteOwnIdentity(String)}.
	 */
	private void maybeDeleteOwnIdentity() throws RedirectException {
		if(!"POST".equals(mRequest.getMethod()) || !mRequest.isPartSet("DeleteOwnIdentity"))
			return;
		
		if(!mRequest.isPartSet("ConfirmDelete")) {
			addAlertBox(l10n().getString("IdentityEditor.OwnIdentities.Delete.Failed"))
				.addChild("#", l10n().getString("IdentityEditor.OwnIdentities.Delete.NotConfirmed"));
			return;
		}
		
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();
		try {
			final OwnIdentity identity = identityManager.getOwnIdentity(mRequest.getPartAsStringFailsafe("OwnIdentityID", 128));
			identityManager.deleteOwnIdentity(identity.getID());
			addContentBox(l10n().getString("IdentityEditor.OwnIdentities.Deleted.Header"))
				.addChild("#", l10n().getString("IdentityEditor.OwnIdentities.Deleted.Text", "address", identity.getFreetalkAddress()));
		} catch(Exception e) {
			new ErrorPage(mWebInterface, mOwnIdentity, mRequest, l10n().getString("IdentityEditor.OwnIdentities.Delete.Failed"), e,
				l10n()).addToPage(mContentNode);
		}
	}
	
	/** For an own identity which WoT does not list anymore, see {@link WoTIdentityManager#isMissingFromWoT(OwnIdentity)}. */
	private void makeDeleteOwnIdentityForm(final HTMLNode cell, final OwnIdentity identity) {
		cell.addChild("b", l10n().getString("IdentityEditor.OwnIdentities.MissingFromWoT"));
		cell.addChild("br");
		cell.addChild("#", l10n().getString("IdentityEditor.OwnIdentities.MissingFromWoT.Explanation"));
		final HTMLNode form = addFormChild(cell, Freetalk.PLUGIN_URI + "/identities", "DeleteOwnIdentity");
		form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "OwnIdentityID", identity.getID() });
		form.addChild("input", new String[] { "type", "name", "value", "id" },
			new String[] { "checkbox", "ConfirmDelete", "true", "ConfirmDelete" + identity.getID() });
		form.addChild("label", "for", "ConfirmDelete" + identity.getID(),
			l10n().getString("IdentityEditor.OwnIdentities.Delete.Confirm"));
		form.addChild("input", new String[] { "type", "name", "value" },
			new String[] { "submit", "DeleteOwnIdentity", l10n().getString("IdentityEditor.OwnIdentities.Delete.Button") });
	}
	
	private void makeOwnIdentitiesBox(MessageStatistics statistics) {
		final HTMLNode box = addContentBox(l10n().getString("IdentityEditor.OwnIdentities.Header"));

		final List<WoTOwnIdentity> ownIdentities = new ArrayList<WoTOwnIdentity>();
		boolean isOneMissing = false;
		for(WoTOwnIdentity id : mFreetalk.getIdentityManager().ownIdentityIterator()) {
			ownIdentities.add(id);
			isOneMissing |= mFreetalk.getIdentityManager().isMissingFromWoT(id);
		}
		if(ownIdentities.isEmpty()) {
			box.addChild("p", l10n().getString("IdentityEditor.OwnIdentities.None"));
			return;
		}

		final String addressHeader = l10n().getString("IdentityEditor.Address");
		final String messagesHeader = l10n().getString("SelectBoardsPage.BoardTableHeader.Messages");
		final String wotHeader = l10n().getString("IdentityEditor.OwnIdentities.WoT");
		final HTMLNode table = box.addChild("table", "class", "list-table identities-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "author-cell", l10n().getString("IdentityEditor.Name"));
		header.addChild("th", "class", "main-cell", addressHeader);
		header.addChild("th", "class", "number-cell", messagesHeader);
		if(isOneMissing)
			header.addChild("th", wotHeader);
		final HTMLNode body = table.addChild("tbody");

		for(OwnIdentity id : ownIdentities) {
			final HTMLNode row = body.addChild("tr");
			ThreadPage.addAvatarAndName(row.addChild("td", "class", "author-cell"), id.getID(), id.getNickname());
			setColumnLabel(row.addChild("td", "class", "main-cell", id.getFreetalkAddress()), addressHeader);
			final MessageStatistics.Author messages = statistics.getAuthors().get(id.getID());
			SearchPage.addMessageCount(setColumnLabel(row.addChild("td", "class", "number-cell"), messagesHeader), l10n(), id.getID(),
				id.getNickname(), messages != null ? messages.getMessageCount() : 0);
			if(!isOneMissing)
				continue;
			final HTMLNode wotCell = row.addChild("td");
			if(mFreetalk.getIdentityManager().isMissingFromWoT(id))
				makeDeleteOwnIdentityForm(setColumnLabel(wotCell, wotHeader), id);
		}
	}

	/** There are thousands of them: The page shows a part, see {@link IdentityFilter}. */
	private void makeKnownIdentitiesBox(MessageStatistics statistics) {
		final HTMLNode box = addContentBox(l10n().getString("IdentityEditor.KnownIdentities.Header"));

		final List<IdentityFilter.Entry> all = new ArrayList<IdentityFilter.Entry>();
		for(Identity id : mFreetalk.getIdentityManager().getAllIdentities()) {
			if(!(id instanceof OwnIdentity))
				all.add(new IdentityFilter.Entry(id.getID(), id.getNickname(), statistics.getAuthors().get(id.getID())));
		}

		IdentityFilter filter = IdentityFilter.parse(mRequest);
		// After the installation there are no messages: An empty list would look like an error
		if(!all.stream().anyMatch(filter::matchesView))
			filter = filter.withView(IdentityFilter.View.All);
		addFilter(box, l10n(), filter, all);

		final List<IdentityFilter.Entry> identities = new ArrayList<IdentityFilter.Entry>();
		for(IdentityFilter.Entry identity : all) {
			if(filter.matchesView(identity) && filter.matchesText(identity))
				identities.add(identity);
		}
		if(identities.isEmpty()) {
			box.addChild("p", l10n().getString("IdentityEditor.KnownIdentities.None"));
			return;
		}
		Collections.sort(identities, filter.getComparator());

		final IdentityFilter currentFilter = filter;
		final int pageCount = PageLinks.getPageCount(identities.size(), PAGE_SIZE);
		final int page = Math.min(filter.mPage, pageCount);
		PageLinks.add(box, l10n(), page, pageCount, number -> currentFilter.withPage(number).getURI());
		final HTMLNode body = addIdentitiesTable(box, l10n());
		for(IdentityFilter.Entry entry : identities.subList((page - 1) * PAGE_SIZE, Math.min(page * PAGE_SIZE, identities.size()))) {
			try {
				final Identity identity = mFreetalk.getIdentityManager().getIdentity(entry.mID);
				addIdentityRow(body, l10n(), entry, identity.getShortestUniqueName(), getScoreText(identity));
			} catch(NoSuchIdentityException e) {
				// Deleted meanwhile
			}
		}
		PageLinks.add(box, l10n(), page, pageCount, number -> currentFilter.withPage(number).getURI());
	}

	/** The search, which identities to show, and the order. */
	static void addFilter(HTMLNode parent, BaseL10n l10n, IdentityFilter filter, List<IdentityFilter.Entry> all) {
		// GET, so the result can be bookmarked. It does not change anything, so it needs no form password.
		final HTMLNode filters = addFilterBox(parent);
		final HTMLNode form = filters.addChild("form", new String[] { "class", "action", "method", "role" },
			new String[] { "filter", Freetalk.PLUGIN_URI + "/identities", "get", "search" });
		if(filter.mView != IdentityFilter.View.WithMessages)
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "View", filter.mView.name() });
		if(filter.mSort != IdentityFilter.Sort.Latest)
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", "Sort", filter.mSort.name() });
		final HTMLNode label = form.addChild("label", new String[] { "class", "for" }, new String[] { "filter-label", "Search" });
		Icon.Search.addTo(label);
		label.addChild("#", l10n.getString("IdentityEditor.Search"));
		final HTMLNode controls = form.addChild("span", "class", "filter-controls");
		controls.addChild("#", " ");
		controls.addChild("input", new String[] { "type", "name", "id", "size", "maxlength", "value" },
			new String[] { "text", "Search", "Search", "30", "128", filter.mText });
		controls.addChild("#", " ");
		controls.addChild("input", new String[] { "type", "value" }, new String[] { "submit", l10n.getString("SelectBoardsPage.SearchButton") });

		// The number at each link is what the user gets with it
		final HTMLNode views = addFilterLinks(filters, l10n.getString("SelectBoardsPage.View"));
		for(IdentityFilter.View view : IdentityFilter.View.values()) {
			final IdentityFilter target = filter.withView(view);
			final long count = all.stream().filter(identity -> target.matchesView(identity) && target.matchesText(identity)).count();
			addFilterLink(views, l10n.getString("IdentityEditor.View." + view) + " (" + count + ")", target.getURI(), view == filter.mView);
		}

		final HTMLNode sorts = addFilterLinks(filters, l10n.getString("SelectBoardsPage.Sort"));
		for(IdentityFilter.Sort sort : IdentityFilter.Sort.values())
			addFilterLink(sorts, l10n.getString("SelectBoardsPage.Sort." + sort), filter.withSort(sort).getURI(), sort == filter.mSort);
	}

	/** @return The body of the table, for {@link #addIdentityRow}. */
	static HTMLNode addIdentitiesTable(HTMLNode parent, BaseL10n l10n) {
		final HTMLNode table = parent.addChild("table", "class", "list-table identities-table");
		final HTMLNode header = table.addChild("thead").addChild("tr");
		header.addChild("th", "class", "main-cell", l10n.getString("IdentityEditor.Name"));
		header.addChild("th", "class", "number-cell", l10n.getString("BoardPage.ThreadTableHeader.Trust"));
		header.addChild("th", "class", "number-cell", l10n.getString("SelectBoardsPage.BoardTableHeader.Messages"));
		header.addChild("th", "class", "date-cell", l10n.getString("SelectBoardsPage.BoardTableHeader.LatestMessage"));
		return table.addChild("tbody");
	}

	static void addIdentityRow(HTMLNode body, BaseL10n l10n, IdentityFilter.Entry identity, String name, String score) {
		final HTMLNode row = body.addChild("tr");
		final HTMLNode nameCell = row.addChild("td", "class", "main-cell");
		ThreadPage.addAvatarAndName(nameCell, identity.mID, name);
		setColumnLabel(row.addChild("td", "class", "number-cell", score), l10n.getString("BoardPage.ThreadTableHeader.Trust"));
		SearchPage.addMessageCount(setColumnLabel(row.addChild("td", "class", "number-cell"),
			l10n.getString("SelectBoardsPage.BoardTableHeader.Messages")), l10n, identity.mID, name, identity.mMessageCount);
		final HTMLNode dateCell = setColumnLabel(row.addChild("td", "class", "date-cell"),
			l10n.getString("SelectBoardsPage.BoardTableHeader.LatestMessage"));
		if(identity.mLatestMessage != null)
			addDate(dateCell, identity.mLatestMessage);
		else
			dateCell.addChild("#", "\u2013");
	}

}
