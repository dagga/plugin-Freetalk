/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import plugins.Freetalk.Freetalk;
import freenet.support.SimpleFieldSet;

/**
 * The own identities which WoT listed in its last reply to {@code GetOwnIdentities}, see
 * {@link WoTIdentityManager#getWoTOwnIdentities()}: also the ones which Freetalk does not import, because they do not have the
 * Freetalk context or because WoT does not know their nickname yet, for example while it restores them from the network. The log-in
 * page shows them, so the user does not create a new identity instead of using an existing one. Immutable.
 */
public final class WoTOwnIdentities {

	/** An own identity of WoT. */
	public static final class Entry {
		public final String id;
		/** Null if WoT does not know it yet, for example while it restores the identity from the network: Freetalk ignores it then. */
		public final String nickname;
		public final String requestURI;
		public final boolean hasFreetalkContext;

		Entry(final String id, final String nickname, final String requestURI, final boolean hasFreetalkContext) {
			this.id = id;
			this.nickname = nickname;
			this.requestURI = requestURI;
			this.hasFreetalkContext = hasFreetalkContext;
		}

		@Override public String toString() {
			return (nickname != null ? nickname : "(no nickname)") + "@" + id;
		}
	}

	private final List<Entry> mEntries;

	private WoTOwnIdentities(final List<Entry> entries) {
		mEntries = Collections.unmodifiableList(entries);
	}

	/**
	 * Parses the reply of WoT to {@code GetOwnIdentities}: Identity<i>N</i>, Nickname<i>N</i>, RequestURI<i>N</i> and
	 * Contexts<i>N</i>.Context<i>M</i> for N from 0 until an Identity<i>N</i> is missing.
	 */
	public static WoTOwnIdentities parse(final SimpleFieldSet reply) {
		final ArrayList<Entry> entries = new ArrayList<Entry>();
		for(int idx = 0; ; ++idx) {
			final String id = reply.get("Identity" + idx);
			if(id == null || id.equals(""))
				break;
			String nickname = reply.get("Nickname" + idx);
			if(nickname != null && nickname.length() == 0)
				nickname = null;
			entries.add(new Entry(id, nickname, reply.get("RequestURI" + idx), hasFreetalkContext(reply, idx)));
		}
		return new WoTOwnIdentities(entries);
	}

	/** @return True if the reply to {@code GetOwnIdentities} lists the Freetalk context for the own identity with the given index. */
	static boolean hasFreetalkContext(final SimpleFieldSet ownIdentities, final int index) {
		for(int i = 0; ; ++i) {
			final String context = ownIdentities.get("Contexts" + index + ".Context" + i);
			if(context == null)
				return false;
			if(context.equals(Freetalk.WOT_CONTEXT))
				return true;
		}
	}

	/** @return The own identities in the order of the reply of WoT. */
	public List<Entry> getEntries() {
		return mEntries;
	}

	/** @return The own identity with the given ID, null if WoT did not list it. */
	public Entry get(final String id) {
		for(final Entry entry : mEntries) {
			if(entry.id.equals(id))
				return entry;
		}
		return null;
	}
}
