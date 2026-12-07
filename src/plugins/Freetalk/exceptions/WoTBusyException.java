/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.exceptions;

/**
 * Thrown instead of sending a message to WoT while WoT has not replied to a previous one: WoT is busy, usually computing scores under
 * its global lock, and the message would only wait there too. A subclass of {@link WoTDisconnectedException}: The callers handle it
 * the same way, they try again later.
 */
public final class WoTBusyException extends WoTDisconnectedException {

	private static final long serialVersionUID = 1L;

	public WoTBusyException() {
		super("The web of trust plugin is busy: it did not reply to a previous request yet.");
	}

}
