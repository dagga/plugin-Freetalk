/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;

import freenet.l10n.BaseL10n;
import freenet.node.useralerts.SimpleUserAlert;
import freenet.node.useralerts.UserAlert;

/** Tells the user on the pages of the node that {@link DatabaseOpener} had to replace the database, and what this means. */
final class DatabaseReplacedAlert {

	private static final String PREFIX = "DatabaseReplacedAlert.";

	private DatabaseReplacedAlert() { }

	static UserAlert create(BaseL10n l10n, DatabaseOpener opener) {
		final String title = l10n.getString(PREFIX + "Title");
		return new SimpleUserAlert(true, title, getText(l10n, opener.getUsedCopy(), opener.getDamagedFile(), opener.hasOldContent()), title,
			UserAlert.ERROR);
	}

	/**
	 * @param usedCopy Null if there was none.
	 * @param damagedFile Null if the database was missing, or if it has old content.
	 */
	static String getText(BaseL10n l10n, File usedCopy, File damagedFile, boolean hasOldContent) {
		final StringBuilder result = new StringBuilder();
		if(hasOldContent)
			result.append(l10n.getString(PREFIX + "OldContent"));
		else if(usedCopy != null) {
			final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT);
			format.setTimeZone(TimeZone.getTimeZone("UTC"));
			result.append(l10n.getString(PREFIX + "Copy", "date", format.format(DatabaseCopies.getDate(usedCopy))));
		} else
			result.append(l10n.getString(PREFIX + "NoCopy"));

		result.append(' ').append(l10n.getString(PREFIX + "Restore"));
		if(damagedFile != null) {
			// The user directory of the node may be relative, for example "."
			result.append(' ').append(l10n.getString(PREFIX + "DamagedFile", "file", damagedFile.toPath().toAbsolutePath().normalize().toString()));
		}
		return result.toString();
	}

}
