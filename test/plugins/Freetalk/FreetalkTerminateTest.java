/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.ArrayList;
import java.util.List;

import freenet.support.Logger;
import freenet.support.Logger.LogLevel;
import freenet.support.LoggerHook;

/**
 * Tests {@link Freetalk#terminate()} of a Freetalk whose startup did not finish, as when
 * {@link Freetalk#runPlugin(freenet.pluginmanager.PluginRespirator)} fails because the database
 * format is newer than the Freetalk: It must not log errors for the parts which were not created.
 */
public final class FreetalkTerminateTest extends DatabaseBasedTest {

	/** Collects the messages logged with {@link LogLevel#ERROR}. */
	private static final class ErrorCollector extends LoggerHook {
		final List<String> errors = new ArrayList<String>();

		ErrorCollector() {
			super(LogLevel.ERROR);
		}

		@Override public synchronized void log(Object o, Class<?> source, String message,
				Throwable e, LogLevel priority) {
			if(priority == LogLevel.ERROR)
				errors.add(message + (e != null ? ": " + e : ""));
		}
	}

	private List<String> terminateAndCollectErrors(final Freetalk freetalk) {
		final ErrorCollector collector = new ErrorCollector();
		Logger.globalAddHook(collector);
		try {
			freetalk.terminate();
		} finally {
			Logger.globalRemoveHook(collector);
			Logger.destroyChainIfEmpty();
		}
		return collector.errors;
	}

	/**
	 * The database and the identity, message and task managers exist, but neither the transfers nor
	 * the user interfaces: Like after the check of the database format version failed.
	 */
	public void testTerminateWithoutTransfersAndUserInterfaces() {
		assertEquals(new ArrayList<String>(), terminateAndCollectErrors(mFreetalk));
		assertTrue(db.ext().isClosed());
	}

	/** Nothing exists, not even the database: Like after opening the database failed. */
	public void testTerminateWithoutDatabase() {
		assertEquals(new ArrayList<String>(), terminateAndCollectErrors(new Freetalk()));
	}
}
