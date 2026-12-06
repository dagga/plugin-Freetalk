/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.exceptions;

/**
 * Thrown by the reads of the identity manager which must not wait for WoT, because their callers may hold locks of Freetalk, if
 * the value is neither in the last poll of WoT nor in the cache. The identity manager then fetches it in the background: try again
 * later.
 */
public final class NotFetchedFromWoTYetException extends Exception {

	private static final long serialVersionUID = 1L;

	public NotFetchedFromWoTYetException(String what) {
		super("Not fetched from WoT yet: " + what);
	}

}
