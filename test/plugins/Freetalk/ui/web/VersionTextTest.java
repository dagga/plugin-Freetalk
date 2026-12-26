/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Tests the version at the bottom of the pages, {@link WebPageImpl#describeVersion(String, long)}. */
public final class VersionTextTest {

	@Test public void testRelease() {
		assertEquals("Freetalk 0.3 \u00b7 build 26", WebPageImpl.describeVersion("0.3 v0.3", 26));
		assertEquals("Freetalk 0.3 \u00b7 build 26", WebPageImpl.describeVersion("0.3", 26));
	}

	/** Not a release: The revision tells which one it is. */
	@Test public void testTestVersion() {
		assertEquals("Freetalk 0.3 \u00b7 build 26 \u00b7 v0.3-39-g71a94", WebPageImpl.describeVersion("0.3 v0.3-39-g71a94", 26));
	}

}
