/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.List;

import plugins.Freetalk.Identity;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.MessageList;
import plugins.Freetalk.exceptions.InvalidParameterException;
import plugins.Freetalk.exceptions.NoSuchIdentityException;
import freenet.keys.FreenetURI;

/**
 * 
 * @author xor (xor@freenetproject.org)
 */
//@IndexedField // I can't think of any query which would need to get all WoTMessageList objects.
public final class WoTMessageList extends MessageList {

	/** Only for the database, which sets the fields. */
	private WoTMessageList() { }

	public WoTMessageList(Freetalk myFreetalk, Identity myAuthor, FreenetURI myURI, List<MessageReference> newMessages) throws InvalidParameterException,
			NoSuchIdentityException {
		super(myFreetalk, myAuthor, myURI, newMessages);
		// TODO Auto-generated constructor stub
	}

	public WoTMessageList(Freetalk myFreetalk, Identity myAuthor, FreenetURI myURI) {
		super(myFreetalk, myAuthor, myURI);
	}

	@Override public void databaseIntegrityTest() throws Exception {
		super.databaseIntegrityTest();
		
		if(!(getAuthor() instanceof WoTIdentity))
			throw new IllegalStateException("mAuthor == " + getAuthor());
	}

	@Override public WoTIdentity getAuthor() {
		checkedActivate(1);
		final WoTIdentity author = (WoTIdentity)mAuthor;
		author.initializeTransient(mFreetalk);
		return author;
	}

	@Override public FreenetURI getURI() {
		return assembleURI(getAuthor().getRequestURI(), getIndex()).sskForUSK();
	}

	@Override protected FreenetURI generateURI(FreenetURI baseURI, long index) {
		return assembleURI(baseURI, index);
	}
	
	/**
	 * Get the USK URI of a message list with the given identity and index.
	 * @param identity
	 * @param index
	 * @return
	 */
	public static FreenetURI generateURI(WoTIdentity identity, long index) {
		return assembleURI(identity.getRequestURI(), index);
	}
	
	/** The document name of the SSK of a message list without its index, see {@link #getIndexFromSSK(FreenetURI)}. */
	private static final String SSK_DOCUMENT_NAME_PREFIX = Freetalk.PLUGIN_TITLE + "|" + "MessageList-";

	/**
	 * Gets the index of the message list of the given SSK, SSK@&lt;author&gt;/Freetalk|MessageList-&lt;index&gt;, as found in the
	 * {@link WoTMessageURI} of the parent message or of the thread of a reply. That URI was written by the replier: Anything else than
	 * the SSK of a message list, or an index above {@link Integer#MAX_VALUE}, gives -1: fred adds small numbers to the editions of a
	 * USK, a huge index would overflow there.
	 */
	public static long getIndexFromSSK(FreenetURI uri) {
		if(uri == null || !uri.isSSK())
			return -1;
		final String documentName = uri.getDocName();
		if(documentName == null || !documentName.startsWith(SSK_DOCUMENT_NAME_PREFIX))
			return -1;
		final String index = documentName.substring(SSK_DOCUMENT_NAME_PREFIX.length());
		if(index.isEmpty() || index.length() > 10) // Integer.MAX_VALUE has 10 digits
			return -1;
		for(int i = 0; i < index.length(); i++) {
			if(index.charAt(i) < '0' || index.charAt(i) > '9')
				return -1;
		}
		final long result = Long.parseLong(index);
		return result <= Integer.MAX_VALUE ? result : -1;
	}

	public static FreenetURI assembleURI(FreenetURI baseURI, long index) {
		baseURI = baseURI.setKeyType("USK");
		baseURI = baseURI.setDocName(Freetalk.PLUGIN_TITLE + "|" + "MessageList");
		baseURI = baseURI.setSuggestedEdition(index);
		baseURI = baseURI.setMetaString(null);
		return baseURI;
	}

}
