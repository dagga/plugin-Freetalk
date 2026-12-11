/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.Date;

/**
 * For the tests of other packages: Runs the checks of the wanted-state of the messages of a {@link SubscribedBoard} at a given time,
 * as the main loop of the {@link MessageManager} does at the current time, see {@link MessageManager#recheckWantedMessages()} and
 * {@link MessageManager#recheckUnwantedMessages()}. A time in the future makes all checks due.
 */
public final class SubscribedBoardChecks {

	private SubscribedBoardChecks() {}

	/** @see SubscribedBoard#validateAllWantedMessages(Date) */
	public static void validateAllWantedMessages(final MessageManager messageManager, final SubscribedBoard board, final Date now) {
		synchronized(messageManager) {
			board.validateAllWantedMessages(now);
		}
	}

	/** @see SubscribedBoard#retryAllUnwantedMessages(Date) */
	public static void retryAllUnwantedMessages(final MessageManager messageManager, final SubscribedBoard board, final Date now) {
		synchronized(messageManager) {
			board.retryAllUnwantedMessages(now);
		}
	}
}
