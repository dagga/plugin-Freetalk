/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.File;

import freenet.l10n.BaseL10n;
import freenet.l10n.BaseL10n.LANGUAGE;
import freenet.l10n.PluginL10n;
import freenet.pluginmanager.FredPluginBaseL10n;
import junit.framework.TestCase;

/** Tests the text of the {@link DatabaseReplacedAlert}. */
public final class DatabaseReplacedAlertTest extends TestCase {

	private static final File COPY = new File("copies", "Freetalk-20261228-100000.mv.db");
	private static final File DAMAGED = new File("Freetalk.damaged-1.mv.db");

	private BaseL10n mL10n;

	@Override protected void setUp() throws Exception {
		super.setUp();
		mL10n = new PluginL10n((FredPluginBaseL10n)new Freetalk(), LANGUAGE.ENGLISH).getBase();
	}

	public void testText() {
		String text = DatabaseReplacedAlert.getText(mL10n, COPY, DAMAGED, false);
		assertTrue(text, text.contains("uses the copy of 2026-12-28 10:00 UTC."));
		assertTrue(text, text.contains("is now " + DAMAGED.getAbsolutePath() + "."));

		text = DatabaseReplacedAlert.getText(mL10n, null, null, false);
		assertTrue(text, text.contains("with an empty one."));
		assertFalse(text, text.contains("private keys"));

		text = DatabaseReplacedAlert.getText(mL10n, null, null, true);
		assertTrue(text, text.contains("The newest changes are missing."));
		assertFalse(text, text.contains("${") || text.contains("DatabaseReplacedAlert"));
	}

}
