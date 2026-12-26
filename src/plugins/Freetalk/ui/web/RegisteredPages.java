/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.ArrayList;
import java.util.List;

import freenet.clients.http.Toadlet;
import freenet.clients.http.ToadletContainer;
import freenet.clients.http.LinkEnabledCallback;

/**
 * Registers pages at FProxy, and remembers them for {@link #unregisterAll()}.
 *
 * One page which stays registered after Freetalk was unloaded keeps the whole old Freetalk in the memory of the node.
 */
final class RegisteredPages {

	private final ToadletContainer mContainer;

	/** Contains a page as often as it was registered: {@link ToadletContainer#unregister(Toadlet)} removes only one registration. */
	private final List<Toadlet> mPages = new ArrayList<Toadlet>();

	RegisteredPages(ToadletContainer container) {
		mContainer = container;
	}

	/** Registers a page with an entry in a menu. */
	<T extends Toadlet & LinkEnabledCallback> void register(T page, String menu, String uri, String name, String title) {
		mContainer.register(page, menu, uri, true, name, title, true, page);
		mPages.add(page);
	}

	/** Registers a page without an entry in a menu. */
	void register(Toadlet page, String uri) {
		mContainer.register(page, null, uri, true, true);
		mPages.add(page);
	}

	void unregisterAll() {
		for(Toadlet page : mPages)
			mContainer.unregister(page);
		mPages.clear();
	}
}
