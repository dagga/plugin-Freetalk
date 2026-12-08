/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.List;

import junit.framework.TestCase;
import freenet.client.FetchException;
import freenet.client.FetchException.FetchExceptionMode;
import freenet.keys.FreenetURI;
import freenet.support.Logger;
import freenet.support.Logger.LogLevel;
import freenet.support.LoggerHook;

/**
 * Tests {@link FetchFailureLog}: a fetch which failed because of the network, e.g. while the node has almost no peers, is not an
 * error. Seen on a node after a loss of its internet connection: 10 old message lists failed with "Route not found" in the same
 * second, each logged as an error with its stack trace.
 */
public final class FetchFailureLogTest extends TestCase {

	private static final class Entry {
		final String message;
		final Throwable exception;
		final LogLevel level;

		Entry(String message, Throwable exception, LogLevel level) {
			this.message = message;
			this.exception = exception;
			this.level = level;
		}
	}

	/** Collects what is logged on behalf of {@link #mSource}. */
	private final class Collector extends LoggerHook {
		final List<Entry> entries = new ArrayList<Entry>();

		Collector() {
			super(LogLevel.NORMAL);
		}

		@Override public synchronized void log(Object o, Class<?> source, String message, Throwable e, LogLevel priority) {
			if(o == mSource)
				entries.add(new Entry(message, e, priority));
		}
	}

	private final Object mSource = new Object();

	private FreenetURI mURI;

	@Override protected void setUp() throws MalformedURLException {
		mURI = new FreenetURI("SSK@YEnUNnztmty7ClB28Gz0BiKgTlRFbt2z8CTSVmcVDoM,QKcHaeMzjBCaGqWRAa2a7w2GZL9pPuCDpds5oKvv4oo,"
			+ "AQACAAE/Freetalk|MessageList-0");
	}

	private Entry log(FetchExceptionMode mode) {
		final Collector collector = new Collector();
		Logger.globalAddHook(collector);
		try {
			FetchFailureLog.log(mSource, "MessageList", mURI, new FetchException(mode));
		} finally {
			Logger.globalRemoveHook(collector);
			Logger.destroyChainIfEmpty();
		}
		assertEquals(1, collector.entries.size());
		return collector.entries.get(0);
	}

	public void testRetryableFailuresAreNotErrors() {
		for(FetchExceptionMode mode : new FetchExceptionMode[] { FetchExceptionMode.ROUTE_NOT_FOUND,
				FetchExceptionMode.REJECTED_OVERLOAD, FetchExceptionMode.TRANSFER_FAILED }) {
			final Entry entry = log(mode);
			assertEquals(mode.name(), LogLevel.NORMAL, entry.level);
			assertNull(mode.name(), entry.exception);
			assertTrue(entry.message, entry.message.startsWith("Downloading MessageList " + mURI + " failed, it will be fetched again later: "));
		}
	}

	public void testFatalFailuresAreErrors() {
		for(FetchExceptionMode mode : new FetchExceptionMode[] { FetchExceptionMode.INTERNAL_ERROR,
				FetchExceptionMode.TOO_BIG, FetchExceptionMode.INVALID_METADATA }) {
			final Entry entry = log(mode);
			assertEquals(mode.name(), LogLevel.ERROR, entry.level);
			assertNotNull(mode.name(), entry.exception);
			assertEquals("Downloading MessageList " + mURI + " failed.", entry.message);
		}
	}
}
