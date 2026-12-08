/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.List;

import plugins.Freetalk.DatabaseBasedTest;
import freenet.clients.fcp.FCPPluginMessage;
import freenet.support.Logger;
import freenet.support.Logger.LogLevel;
import freenet.support.LoggerHook;
import freenet.support.SimpleFieldSet;

/**
 * Tests {@link WoTIdentityManager#handlePluginFCPMessage(freenet.clients.fcp.FCPPluginConnection, FCPPluginMessage)} after
 * {@link WoTIdentityManager#terminate()}: The connection to WoT outlives Freetalk, so WoT may still reply to a request which it got
 * before. The reply must be ignored.
 */
public final class WoTIdentityManagerTerminateTest extends DatabaseBasedTest {

	/** Collects the messages which the {@link WoTIdentityManager} logs. */
	private static final class MessageCollector extends LoggerHook {
		final List<String> messages = new ArrayList<String>();

		MessageCollector() {
			super(LogLevel.NORMAL);
		}

		@Override public synchronized void log(Object o, Class<?> source, String message,
				Throwable e, LogLevel priority) {
			if(o instanceof WoTIdentityManager || o instanceof PendingWoTRequests)
				messages.add(priority + ": " + message);
		}
	}

	private static FCPPluginMessage constructReply() {
		final SimpleFieldSet requestParams = new SimpleFieldSet(true);
		requestParams.putOverwrite("Message", "GetOwnIdentities");
		final FCPPluginMessage request = FCPPluginMessage.construct(requestParams, null);
		final SimpleFieldSet replyParams = new SimpleFieldSet(true);
		replyParams.putOverwrite("Message", "OwnIdentities");
		return FCPPluginMessage.constructReplyMessage(request, replyParams, null, true, null, null);
	}

	private List<String> handleAndCollectMessages(final WoTIdentityManager identityManager, final FCPPluginMessage reply) {
		final MessageCollector collector = new MessageCollector();
		Logger.globalAddHook(collector);
		try {
			assertNull(identityManager.handlePluginFCPMessage(null, reply));
		} finally {
			Logger.globalRemoveHook(collector);
			Logger.destroyChainIfEmpty();
		}
		return collector.messages;
	}

	public void testReplyAfterTerminateIsIgnored() {
		final WoTIdentityManager identityManager = mFreetalk.getIdentityManager();

		// Before terminate(), the reply is passed to the pending requests, which do not know its request.
		List<String> messages = handleAndCollectMessages(identityManager, constructReply());
		assertEquals(messages.toString(), 1, messages.size());
		assertTrue(messages.get(0), messages.get(0).startsWith("WARNING: Reply from WoT to an unknown request"));

		identityManager.terminate();

		messages = handleAndCollectMessages(identityManager, constructReply());
		assertEquals(messages.toString(), 1, messages.size());
		assertTrue(messages.get(0),
			messages.get(0).startsWith("NORMAL: Ignoring a reply from WoT which arrived after Freetalk was terminated"));
	}
}
