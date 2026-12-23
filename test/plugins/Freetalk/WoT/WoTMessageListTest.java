/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.*;

import java.net.MalformedURLException;

import org.junit.Test;

import freenet.keys.FreenetURI;

/** Tests {@link WoTMessageList#getIndexFromSSK(FreenetURI)}. */
public final class WoTMessageListTest {

	private static final String KEY = "SSK@SZmdqGtog7v1wN3buILoMpucyD6V5krsYrVqFUfHosg,SLsRq9Q9ZlrmUS9KeyK2pmheJ4wbtW602UwX0o0E~w0,AQACAAE/";

	private static long index(String uri) throws MalformedURLException {
		return WoTMessageList.getIndexFromSSK(new FreenetURI(uri));
	}

	@Test public void testIndexOfMessageList() throws MalformedURLException {
		assertEquals(0, index(KEY + "Freetalk|MessageList-0"));
		assertEquals(1234, index(KEY + "Freetalk|MessageList-1234"));
		assertEquals(Integer.MAX_VALUE, index(KEY + "Freetalk|MessageList-" + Integer.MAX_VALUE));
	}

	/** The URI was written by a replier: Anything else than the SSK of a message list is ignored. */
	@Test public void testInvalidURIs() throws MalformedURLException {
		assertEquals(-1, WoTMessageList.getIndexFromSSK(null));
		assertEquals(-1, index(KEY + "Freetalk|MessageList-"));
		assertEquals(-1, index(KEY + "Freetalk|MessageList--5"));
		assertEquals(-1, index(KEY + "Freetalk|MessageList-+5"));
		assertEquals(-1, index(KEY + "Freetalk|MessageList-5a"));
		assertEquals(-1, index(KEY + "Freetalk|MessageList-" + (Integer.MAX_VALUE + 1L))); // fred would overflow
		assertEquals(-1, index(KEY + "Freetalk|MessageList-999999999999999999"));
		assertEquals(-1, index(KEY + "Freetalk|MessageList-9999999999999999999")); // Too large for a long
		assertEquals(-1, index(KEY + "Freetalk|Other-5"));
		assertEquals(-1, index(KEY + "WoT-5"));
		assertEquals(-1, index("USK@SZmdqGtog7v1wN3buILoMpucyD6V5krsYrVqFUfHosg,SLsRq9Q9ZlrmUS9KeyK2pmheJ4wbtW602UwX0o0E~w0,AQACAAE/"
			+ "Freetalk|MessageList/5"));
		assertEquals(-1, index("KSK@Freetalk|MessageList-5"));
	}

}
