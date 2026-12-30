/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import freenet.keys.FreenetURI;

/**
 * Makes the addresses of the links to, and of the pictures from, the Freenet keys which strangers write in their messages. Everything on a
 * page which comes from a message and leads to a key must use it.
 */
final class KeyLink {

	private KeyLink() { }

	/**
	 * A browser removes "/a/.." from an address before it sends the request, also if it is written as "/a/%2e%2e". So
	 * "/KSK@a/../../config/" is not a file in Freenet but another page of the node, and a picture with such an address opens this page
	 * without a click. {@link FreenetURI} accepts such keys and does not change them.
	 *
	 * @return The address of the key in FProxy, null if it would lead out of the key. Then the key must be shown as text only.
	 */
	static String getAddress(FreenetURI uri) {
		// Always starts with "/KSK@" or another type of key. FreenetURI encodes "?" and "#", so there are no parameters.
		final String address = "/" + uri.toString();
		// This looks at the final text, as the browser does, not at the parts of the key: It does not matter how fred splits and encodes them.
		for(String part : address.split("/")) {
			final String name = part.replace("%2e", ".").replace("%2E", ".");
			if(name.equals(".") || name.equals(".."))
				return null;
		}
		return address;
	}
}
