/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import freenet.support.HTMLNode;

/**
 * The small picture of an identity: a symmetric pattern in one colour, computed from the ID, so the same author always looks the same.
 *
 * It is drawn in the page, see {@link Icon}. The one of WoT is an image which would have to be loaded for each author, and is made for a
 * larger size. It does not prove who somebody is: Somebody can generate keys until the picture is similar. The name which is shown beside
 * it contains a part of the ID if it is not unique.
 */
final class Avatar {

	/** The number of columns and rows. The columns on the right mirror those on the left. */
	private static final int SIZE = 5;

	/** freetalk.css has a class for each. */
	static final int COLOUR_COUNT = 12;

	private Avatar() { }

	static void addTo(HTMLNode parent, String identityID) {
		final byte[] hash = hash(identityID);
		// Nothing for screen readers: The name is beside it
		parent.addChild("svg", new String[] { "class", "viewBox", "aria-hidden", "focusable" },
			new String[] { "avatar avatar-" + (hash[0] & 0xFF) % COLOUR_COUNT, "0 0 " + SIZE + " " + SIZE, "true", "false" })
			.addChild("path", "d", getPath((hash[1] & 0xFF) << 8 | (hash[2] & 0xFF)));
	}

	/** @param pattern One bit for each cell of the left half and the middle, 15 in total. */
	static String getPath(int pattern) {
		pattern &= 0x7FFF;
		// Nearly empty ones would all look alike
		if(Integer.bitCount(pattern) < 5)
			pattern ^= 0x7FFF;

		final StringBuilder path = new StringBuilder();
		for(int y = 0; y < SIZE; ++y) {
			for(int x = 0; x < SIZE; ++x) {
				if((pattern >> (y * 3 + Math.min(x, SIZE - 1 - x)) & 1) != 0)
					path.append('M').append(x).append(' ').append(y).append("h1v1h-1z");
			}
		}
		return path.toString();
	}

	private static byte[] hash(String identityID) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(identityID.getBytes(StandardCharsets.UTF_8));
		} catch(NoSuchAlgorithmException e) {
			throw new RuntimeException(e); // Each Java has it
		}
	}
}
