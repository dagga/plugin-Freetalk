/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;
import freenet.support.Logger;
import freenet.support.Logger.LogLevel;
import freenet.support.LoggerHook;

/**
 * Tests the logging of {@link Freetalk#handleWotConnected()} and {@link Freetalk#handleWotDisconnected()}: While WoT is not loaded,
 * the identity manager calls handleWotDisconnected() at every attempt to connect, every few seconds, which must log it once only.
 */
public final class WoTConnectionLogTest extends TestCase {

	/** Collects the messages which {@link Freetalk} logs. */
	private static final class MessageCollector extends LoggerHook {
		final List<String> messages = new ArrayList<String>();

		MessageCollector() {
			super(LogLevel.NORMAL);
		}

		@Override public synchronized void log(Object o, Class<?> source, String message,
				Throwable e, LogLevel priority) {
			if(o instanceof Freetalk)
				messages.add(message);
		}
	}

	public void testDisconnectionIsLoggedOnce() {
		final Freetalk freetalk = new Freetalk();
		final MessageCollector collector = new MessageCollector();
		Logger.globalAddHook(collector);
		try {
			freetalk.handleWotDisconnected(); // WoT is not loaded when Freetalk starts
			freetalk.handleWotDisconnected();
			assertFalse(freetalk.wotConnected());

			freetalk.handleWotConnected();
			assertTrue(freetalk.wotConnected());

			freetalk.handleWotDisconnected(); // WoT was unloaded
			freetalk.handleWotDisconnected();
			freetalk.handleWotDisconnected();
			assertFalse(freetalk.wotConnected());
		} finally {
			Logger.globalRemoveHook(collector);
			Logger.destroyChainIfEmpty();
		}

		assertEquals(Arrays.asList(
				"Disconnected from WoT plugin",
				"Connected to WoT plugin.",
				"Disconnected from WoT plugin"),
			collector.messages);
	}
}
