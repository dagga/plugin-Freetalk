/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.lang.ref.WeakReference;

import freenet.client.FetchException;
import freenet.client.async.USKManager;
import freenet.client.async.USKRetriever;
import freenet.keys.FreenetURI;

/**
 * Tells the {@link WoTNewMessageListFetcher} that an edition hint exists.
 * 
 * Fred cannot cancel the request of {@link USKManager#hintCheck}, and it can take hours. So this only has weak references: Otherwise the
 * request would keep the whole Freetalk in memory after it was unloaded, once for each time it is updated. While a subscription is active
 * the fetcher references its retriever.
 */
final class EditionHintCallback implements USKManager.HintCallback {

	private final WeakReference<WoTNewMessageListFetcher> mFetcher;
	private final WeakReference<USKRetriever> mRetriever;
	private final long mEdition;

	EditionHintCallback(WoTNewMessageListFetcher fetcher, USKRetriever retriever, long edition) {
		mFetcher = new WeakReference<WoTNewMessageListFetcher>(fetcher);
		mRetriever = new WeakReference<USKRetriever>(retriever);
		mEdition = edition;
	}

	@Override public void success(FreenetURI origURI, Object token) {
		final WoTNewMessageListFetcher fetcher = mFetcher.get();
		final USKRetriever retriever = mRetriever.get();
		if(fetcher != null && retriever != null)
			fetcher.onEditionHintExists(retriever, mEdition);
	}

	@Override public void dnf(FreenetURI origURI, Object token, FetchException e) { }

	@Override public void failed(FreenetURI origURI, Object token, FetchException e) { }

}
