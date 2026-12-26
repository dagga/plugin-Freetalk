/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import freenet.clients.http.ToadletContainer;
import freenet.clients.http.ToadletContext;
import freenet.support.api.HTTPRequest;

/** Tests that no page stays registered at FProxy after Freetalk was unloaded: One is enough to keep all of it in the memory of the node. */
public final class RegisteredPagesTest {

	/** The pages which are registered. As in fred, unregister() removes the first registration of the page only. */
	private final List<Object> mRegistered = new ArrayList<Object>();

	private final RegisteredPages mPages = new RegisteredPages((ToadletContainer)Proxy.newProxyInstance(getClass().getClassLoader(),
		new Class<?>[] { ToadletContainer.class }, (proxy, method, args) -> {
			switch(method.getName()) {
				case "register": mRegistered.add(args[0]); return null;
				case "unregister": mRegistered.remove(args[0]); return null;
				default: throw new UnsupportedOperationException(method.toString());
			}
		}));

	private static WebInterfaceToadlet page(String name) {
		return new WebInterfaceToadlet(null, null, null, name) {
			@Override WebPage makeWebPage(HTTPRequest request, ToadletContext context) {
				throw new UnsupportedOperationException();
			}
		};
	}

	@Test public void testUnregisterAll() {
		final WebInterfaceToadlet logIn = page("LogIn");
		mPages.register(logIn, "menu", "/Freetalk/LogIn", "name", "title");
		mPages.register(page("ChangeTrust"), "/Freetalk/ChangeTrust");
		mPages.register(logIn, "/Freetalk/LogIn"); // The same page again, as in WebInterface
		assertEquals(3, mRegistered.size());

		mPages.unregisterAll();
		assertTrue(mRegistered.toString(), mRegistered.isEmpty());
	}

	/** WebInterface needs a running node, so this checks its source code: It must not register pages by itself. */
	@Test public void testWebInterfaceUsesIt() throws IOException {
		final String code = new String(Files.readAllBytes(new File(NoInlineStylesTest.findPages(), "WebInterface.java").toPath()),
			StandardCharsets.UTF_8);
		assertTrue(code.contains("mPages.register("));
		assertTrue(code.contains("mPages.unregisterAll();"));
		assertFalse(code.contains("getToadletContainer().register(") || code.contains("container.register("));
	}
}
