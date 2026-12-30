/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.MalformedURLException;
import java.net.URI;

import org.junit.Test;

import freenet.keys.FreenetURI;

/** Tests {@link KeyLink}. */
public final class KeyLinkTest {

	private static final String CHK = "CHK@HdV8T8CQTH0~Xny1MKjecVqPmMq8s~M7YswzkMhRCZw,TxAZebnkrxH0ziyHQqoQocB1ZRQ5RVd6iI47fNf4LHs,AAMC--8";
	private static final String SITE = "@nwa8lHa271k2QvJ8aa0Ov7IHAV-DFOCFgmDt3X6BpCI,DuQSUZiI~agF8c-6tjsFFGuZ8eICrzWCILB60nT8KKo,AQACAAE/";

	private static String address(String key) throws MalformedURLException {
		return KeyLink.getAddress(new FreenetURI(key));
	}

	@Test public void testUsualKeys() throws MalformedURLException {
		for(String key : new String[] { CHK, CHK + "/cat.png", "SSK" + SITE + "site-1/cat.png", "USK" + SITE + "site/1/a/b.html", "KSK@a", "KSK@a/",
				"KSK@.hidden", "KSK@..", "KSK@a...", "KSK@.../a..b/c" })
			assertEquals("/" + key, address(key));
	}

	@Test public void testKeysWhichLeadOutOfThemselves() throws MalformedURLException {
		for(String key : new String[] { "KSK@a/../../config/", "KSK@a/%2e%2e/%2e%2e/config/", "KSK@a/.%2e/%2E./config/", "KSK@a/..", "KSK@a/.",
				CHK + "/..", CHK + "/a/../..", "SSK" + SITE + "../../config/", "SSK" + SITE + "site-1/../../config/", "USK" + SITE + "../1/", "USK" + SITE + "site/1/../../../config/",
				"KSK@a/../b" })
			assertNull(key, address(key));
	}

	/** Whatever is between the slashes: If there is an address, then a browser sends it as it is. */
	@Test public void testLikeABrowser() throws Exception {
		final String[] parts = { "", ".", "..", "...", "%2e", "%2E%2e", ".%2e", "%252e%252e", "..%2f", "%2f..", "..%5c", "..\\", "..;", "..;x", "..%09", "..%0a", " ..", "..%20",
			"..%23", "..#", "..%3f", "\uff0e\uff0e", "\u2025", "config", "Freetalk", "LogOut" };
		int linked = 0;
		for(String key : new String[] { "KSK@a/", CHK + "/", "SSK" + SITE, "USK" + SITE + "a/1/" }) {
			for(String a : parts) for(String b : parts) for(String c : parts) {
				final FreenetURI uri;
				try {
					uri = new FreenetURI(key + a + "/" + b + "/" + c);
				} catch(MalformedURLException e) {
					continue;
				}
				final String address = KeyLink.getAddress(uri);
				if(address == null)
					continue;
				++linked;
				assertTrue(address, address.startsWith("/" + key.substring(0, 4)));
				// The WHATWG standard for URLs: "%2e" is a dot, a backslash is a slash, tabs and line breaks are removed
				final String path = address.replaceAll("[\t\r\n]", "").replace('\\', '/').replaceAll("(?i)%2e", ".");
				final URI resolved = new URI("http", "node", path.replace("%", "%25").replaceAll("/(?=/)", "/x"), null);
				assertEquals(address, resolved.getRawPath(), resolved.normalize().getRawPath());
				assertNotNull(address, resolved.getPath());
				assertNull("No parameters: " + address, new URI("http://node" + address).getRawQuery());
				assertNull(address, new URI("http://node" + address).getRawFragment());
			}
		}
		assertTrue(linked > 1000);
	}
}
