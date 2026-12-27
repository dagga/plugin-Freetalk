/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/** Tests {@link MarkdownReport}. */
public final class MarkdownReportTest {

	@Test public void testReport() {
		final MarkdownReport report = new MarkdownReport();
		report.addParagraph("Freetalk 1.0");
		report.addHeading("Boards");
		report.addNumber("Number of boards:", 12);
		report.addNumber("Number of messages:", 345);
		report.addTable("Top", "Name", "Messages", Arrays.asList(new Charts.Bar("eng.test", null, 7), new Charts.Bar("a|b_c", "/link", 3)));
		report.addTable("Empty", "Name", "Messages", Collections.<Charts.Bar>emptyList());
		report.addNumber("Number of fetches:", 0);

		assertEquals("Freetalk 1.0\n\n## Boards\n\n- Number of boards: 12\n- Number of messages: 345\n\n**Top**\n\n"
			+ "| Name | Messages |\n|---|---:|\n| eng.test | 7 |\n| a\\|b\\_c | 3 |\n\n- Number of fetches: 0\n", report.toString());
	}

	@Test public void testEscape() {
		assertEquals("\\*x\\* \\[a\\](b) \\<b\\> \\\\ \\`c\\`  d", MarkdownReport.escape("*x* [a](b) <b> \\ `c`\r\nd".replace("\r\n", "\n ")));
		assertEquals("Prénom@key.freetalk", MarkdownReport.escape("Prénom@key.freetalk"));
	}

}
