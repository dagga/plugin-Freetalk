/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.URI;

import org.junit.Test;

import plugins.Freetalk.Freetalk;
import freenet.clients.http.RedirectException;
import freenet.clients.http.ToadletContext;
import freenet.node.NodeClientCore;
import freenet.support.MultiValueTable;
import freenet.support.api.HTTPRequest;

/**
 * Tests that a POST to a page of Freetalk never ends with a {@link RedirectException} thrown to fred.
 *
 * fred handles a RedirectException by calling the toadlet of its URI again, with the same method and the same POST data, without
 * limit. So a POST which redirects to the log-in page, e.g. because the session expired, then the POST to the log-in page which does
 * not name a known own identity and redirects to it again, made a thread of fred loop forever at full CPU, parsing and freeing the
 * POST data at each turn. After some of them, all pages of the node were unusable.
 */
public final class WebInterfaceToadletPOSTTest {

	private static final String FORM_PASSWORD = "formPasswordForTheTest";

	private static final URI LOG_IN = URI.create(Freetalk.PLUGIN_URI + "/LogIn");

	/** The reply which the toadlet sent: code and Location header. */
	private int mReplyCode = -1;
	private String mReplyLocation = null;

	/** A NodeClientCore with only its form password: its constructor starts a node. */
	private static NodeClientCore core() throws Exception {
		final Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
		unsafeField.setAccessible(true);
		final Object unsafe = unsafeField.get(null);
		final NodeClientCore core = (NodeClientCore)unsafe.getClass().getMethod("allocateInstance", Class.class)
			.invoke(unsafe, NodeClientCore.class);
		final Field formPassword = NodeClientCore.class.getDeclaredField("formPassword");
		formPassword.setAccessible(true);
		formPassword.set(core, FORM_PASSWORD);
		return core;
	}

	private ToadletContext context() {
		return (ToadletContext)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ToadletContext.class },
			(proxy, method, args) -> {
				switch(method.getName()) {
					case "checkFullAccess":
						return true;
					case "sendReplyHeaders":
						assertEquals("Only one reply", -1, mReplyCode);
						mReplyCode = (Integer)args[0];
						@SuppressWarnings("unchecked")
						final MultiValueTable<String, String> headers = (MultiValueTable<String, String>)args[2];
						mReplyLocation = headers != null ? headers.get("Location") : null;
						return null;
					case "writeData":
						return null;
					default:
						throw new UnsupportedOperationException(method.toString());
				}
			});
	}

	/** A POST of a form with the form password and the given parts. */
	private static HTTPRequest post(final String... namesAndValues) {
		return (HTTPRequest)Proxy.newProxyInstance(WebInterfaceToadletPOSTTest.class.getClassLoader(), new Class<?>[] { HTTPRequest.class },
			(proxy, method, args) -> {
				final String name = args != null && args.length > 0 && args[0] instanceof String ? (String)args[0] : null;
				String value = "formPassword".equals(name) ? FORM_PASSWORD : null;
				for(int i = 0; i < namesAndValues.length; i += 2) {
					if(namesAndValues[i].equals(name))
						value = namesAndValues[i + 1];
				}
				switch(method.getName()) {
					case "isPartSet":
						return value != null;
					case "getPartAsString":
					case "getPartAsStringFailsafe":
						return value != null ? value : "";
					case "getMethod":
						return "POST";
					default:
						throw new UnsupportedOperationException(method.toString());
				}
			});
	}

	/** A toadlet whose page redirects, like all pages which need a session when it expired. */
	private static WebInterfaceToadlet redirectingToadlet(NodeClientCore core) {
		return new WebInterfaceToadlet(null, null, core, "Test") {
			@Override WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
				throw new RedirectException(LOG_IN);
			}
		};
	}

	@Test public void testRedirectOfAPOSTIsAnHTTPRedirect() throws Exception {
		try {
			redirectingToadlet(core()).handleMethodPOST(URI.create(Freetalk.PLUGIN_URI + "/Test"), post(), context());
		} catch(RedirectException e) {
			fail("fred would POST to " + e.getTarget() + " again");
		}
		// 303: The browser GETs the new URI, and does not POST the form again
		assertEquals(303, mReplyCode);
		assertEquals(LOG_IN.toString(), mReplyLocation);
	}

	@Test public void testWrongFormPassword() throws Exception {
		try {
			redirectingToadlet(core()).handleMethodPOST(URI.create(Freetalk.PLUGIN_URI + "/Test"), post("formPassword", "wrong"),
				context());
		} catch(RedirectException e) {
			fail("fred would POST to " + e.getTarget() + " again");
		}
		assertEquals(403, mReplyCode);
	}
}
