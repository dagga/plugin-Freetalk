/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.lang.reflect.Proxy;
import java.net.URI;

import org.junit.Test;

import plugins.Freetalk.Freetalk;
import freenet.clients.http.RedirectException;
import freenet.clients.http.ToadletContext;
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

	static final String FORM_PASSWORD = "formPasswordForTheTest";

	private static final URI LOG_IN = URI.create(Freetalk.PLUGIN_URI + "/LogIn");

	/** The reply which the toadlet sent: code and Location header. */
	int mReplyCode = -1;
	String mReplyLocation = null;

	/** Receives one reply. Also used by OldDatabaseNoticeTest. */
	ToadletContext context() {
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
	static HTTPRequest post(final String... namesAndValues) {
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
	private static WebInterfaceToadlet redirectingToadlet() {
		return new WebInterfaceToadlet(null, null, null, "Test") {
			@Override String getFormPassword() {
				return FORM_PASSWORD;
			}

			@Override WebPage makeWebPage(HTTPRequest req, ToadletContext context) throws RedirectException {
				throw new RedirectException(LOG_IN);
			}
		};
	}

	/** The compiler checks that no {@link RedirectException} is thrown to fred, which would POST to its URI again. */
	@Test public void testRedirectOfAPOSTIsAnHTTPRedirect() throws Exception {
		redirectingToadlet().handleMethodPOST(URI.create(Freetalk.PLUGIN_URI + "/Test"), post(), context());
		// 303: The browser GETs the new URI, and does not POST the form again
		assertEquals(303, mReplyCode);
		assertEquals(LOG_IN.toString(), mReplyLocation);
	}

	@Test public void testWrongFormPassword() throws Exception {
		redirectingToadlet().handleMethodPOST(URI.create(Freetalk.PLUGIN_URI + "/Test"), post("formPassword", "wrong"), context());
		assertEquals(403, mReplyCode);
	}

	/** {@link WebInterface.NewThreadWebInterfaceToadlet} and {@link WebInterface.NewReplyWebInterfaceToadlet} without their form. */
	@Test public void testPageWithoutBoardRedirectsHome() throws Exception {
		for(HTTPRequest request : new HTTPRequest[] { post(), post("BoardName", "") }) {
			try {
				WebInterfaceToadlet.redirectHomeWithoutBoard(request);
				fail("Not redirected");
			} catch(RedirectException e) {
				assertEquals(URI.create(Freetalk.PLUGIN_URI + "/"), e.getTarget());
			}
		}
	}

	/** An unknown board is still reported by the page. */
	@Test public void testPageWithBoardIsNotRedirected() throws Exception {
		WebInterfaceToadlet.redirectHomeWithoutBoard(post("BoardName", "eng.test"));
	}
}
