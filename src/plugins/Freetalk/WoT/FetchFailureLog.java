/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import freenet.client.FetchException;
import freenet.keys.FreenetURI;
import freenet.support.Logger;

/**
 * Logs a failed fetch of a message list or a message which is neither "data not found" nor cancelled. Such a fetch is not marked as
 * failed in the database, so a later search of the fetcher starts it again.
 */
final class FetchFailureLog {

	private FetchFailureLog() {}

	/**
	 * A failure which can be retried, such as "Route not found" while the node has almost no peers, is logged at NORMAL level
	 * without stack trace. Any other failure, see {@link FetchException#isFatal()}, is logged as an error.
	 *
	 * @param what For example "MessageList" or "message".
	 */
	static void log(Object source, String what, FreenetURI uri, FetchException e) {
		if(e.isFatal())
			Logger.error(source, "Downloading " + what + " " + uri + " failed.", e);
		else
			Logger.normal(source, "Downloading " + what + " " + uri + " failed, it will be fetched again later: " + e.getMessage());
	}
}
