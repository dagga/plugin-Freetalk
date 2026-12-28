/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.net.URI;

import org.junit.Test;

import plugins.Freetalk.Freetalk;
import plugins.Freetalk.ui.web.OldDatabaseNotice.NoticeToadlet;
import plugins.Freetalk.ui.web.OldDatabaseNotice.State;
import freenet.clients.http.PageMaker;
import freenet.clients.http.PageMaker.THEME;
import freenet.support.HTMLNode;

/** Tests the page which Freetalk shows if there is only a database which it cannot read, see {@link OldDatabaseNotice}. */
public final class OldDatabaseNoticeTest {

	private static final URI HOME = URI.create(Freetalk.PLUGIN_URI + "/");

	/** The boxes only use {@link PageMaker#getInfobox(HTMLNode)}, which needs neither a node nor a theme file. */
	private static final PageMaker PAGE_MAKER = new PageMaker(THEME.CLEAN, null) { };

	private int mStarts = 0;

	private final NoticeToadlet mToadlet = new NoticeToadlet(null, null, new File("Freetalk.db4o"), () -> ++mStarts) {
		@Override String getFormPassword() {
			return WebInterfaceToadletPOSTTest.FORM_PASSWORD;
		}
	};

	private static String notice(File oldDatabase) {
		final HTMLNode parent = new HTMLNode("div");
		final HTMLNode startBox = OldDatabasePage.addNotice(parent, PAGE_MAKER, oldDatabase, NewReplyPageTest.english());
		assertEquals("infobox-content", startBox.getAttribute("class"));
		return parent.generate();
	}

	@Test public void testNotice() {
		final String html = notice(new File("Freetalk", "Freetalk.db4o"));
		assertTrue(html, html.contains("href=\"/external-link/?_CHECKED_HTTP_=https://github.com/dagga/plugin-Freetalk/releases/tag/v0.4.1\""));
		assertTrue(html, html.contains("href=\"/CHK@iv3uz14PRBE-3gZ-RAAdF3lg7odWgVZWkO9vy4BZjvo,SdZZL3oyPb5HXyO~zV6DcT4LpyrjZl4BJlwV3gPPIOw,"
			+ "AAMC--8/Freetalk-0.4.1.jar\""));
		assertTrue(html, html.contains("load version 0.4.1"));
		assertTrue(html, html.contains("<a href=\"/plugins/\">"));
		assertTrue(html, html.contains("subscriptions"));
		assertTrue(html, html.contains("<code>Freetalk.db4o</code> is kept"));
		assertFalse("Not replaced: " + html, html.contains("${"));
		assertFalse("Not translated: " + html, html.contains("OldDatabasePage."));
	}

	@Test public void testPathIsEscaped() {
		final String html = notice(new File("<b>\"&", "Freetalk.db4o"));
		assertTrue(html, html.contains("&lt;b&gt;&quot;&amp;" + File.separator + "Freetalk.db4o"));
		assertFalse(html, html.contains("<b>"));
	}

	/** @return Contains the reply. */
	private WebInterfaceToadletPOSTTest post(String... namesAndValues) throws Exception {
		final WebInterfaceToadletPOSTTest reply = new WebInterfaceToadletPOSTTest();
		mToadlet.handleMethodPOST(HOME, WebInterfaceToadletPOSTTest.post(namesAndValues), reply.context());
		return reply;
	}

	@Test public void testWithoutFormPassword() throws Exception {
		for(String password : new String[] { "", "wrong" }) {
			assertEquals(403, post("formPassword", password, OldDatabasePage.START_BUTTON, "Start").mReplyCode);
			assertEquals(0, mStarts);
			assertSame(State.NOTICE, mToadlet.mState.get());
		}
	}

	/** The form of another page, which the browser showed before Freetalk was updated. */
	@Test public void testOtherForm() throws Exception {
		assertEquals(303, post("CreateReply", "Send").mReplyCode);
		assertEquals(0, mStarts);
		assertSame(State.NOTICE, mToadlet.mState.get());
	}

	/** A second click does not start it twice. */
	@Test public void testStart() throws Exception {
		for(int i = 0; i < 2; ++i) {
			final WebInterfaceToadletPOSTTest reply = post(OldDatabasePage.START_BUTTON, "Start");
			assertEquals(303, reply.mReplyCode);
			assertEquals(HOME.toString(), reply.mReplyLocation);
			assertEquals(1, mStarts);
			assertSame(State.STARTING, mToadlet.mState.get());
		}
	}
}
