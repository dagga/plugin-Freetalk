/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import freenet.keys.FreenetURI;

/** The name of an attached file, as the user interfaces show it. The author of the message chose it, so it can contain anything. */
public final class AttachmentName {

	/** In characters. Longer names are cut in the middle. */
	public static final int MAX_LENGTH = 100;

	private AttachmentName() { }

	/**
	 * The last part of the address. Not {@link FreenetURI#getPreferredFilename()}: It replaces the characters which the file system does not
	 * support, on Windows with an older Java all Hebrew ones, for example.
	 *
	 * @return Null if the address does not contain a name.
	 */
	public static String get(FreenetURI uri) {
		final List<String> parts = getParts(uri);
		for(int i = parts.size() - 1; i >= 0; --i) {
			final String name = clean(parts.get(i));
			if(name != null)
				return name;
		}
		return null;
	}

	/** @return The parts of the address after the key. */
	private static List<String> getParts(FreenetURI uri) {
		final List<String> parts = new ArrayList<String>();
		if(uri.getDocName() != null)
			parts.add(uri.getDocName());
		if(uri.getAllMetaStrings() != null)
			parts.addAll(Arrays.asList(uri.getAllMetaStrings()));
		return parts;
	}

	/**
	 * Removes the characters which are not visible: Those which change the direction of the text can show "photo[RLO]gnp.exe" as
	 * "photoexe.png". Cuts a long name in the middle, because the end tells what the file is.
	 *
	 * @return Null if nothing remains.
	 */
	public static String clean(String name) {
		final int[] characters = name.codePoints().filter(c -> {
			switch(Character.getType(c)) {
				case Character.CONTROL:
				case Character.FORMAT:
				case Character.SURROGATE:
				case Character.LINE_SEPARATOR:
				case Character.PARAGRAPH_SEPARATOR:
				case Character.UNASSIGNED:
					return false;
				default:
					return true;
			}
		}).toArray();

		final String result;
		if(characters.length > MAX_LENGTH) {
			final int end = MAX_LENGTH / 3;
			final int start = MAX_LENGTH - end - 1;
			result = new String(characters, 0, start) + "\u2026" + new String(characters, characters.length - end, end);
		} else
			result = new String(characters, 0, characters.length);
		return result.trim().isEmpty() ? null : result.trim();
	}
}
