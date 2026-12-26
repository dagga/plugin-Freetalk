/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import org.junit.Test;

import freenet.support.HTMLNode;
import plugins.Freetalk.Board;

/**
 * Tests that the form controls of the identity creation wizard, the new board page and the introduction puzzles have a label, which a
 * screen reader reads with them.
 */
public final class AccessibleIdentityFormsTest {

	/** The keys and the nickname of the identity creation wizard. */
	@Test public void testLabelledTextInput() {
		final HTMLNode p = new HTMLNode("p");
		final HTMLNode input = WebPageImpl.addLabelledTextInput(p, "Nickname: ", "Nickname", "50", "Alice");
		final List<HTMLNode> children = p.getChildren();
		assertEquals(2, children.size());
		final HTMLNode label = children.get(0);
		assertEquals("label", label.getFirstTag());
		assertEquals("Nickname", label.getAttribute("for"));
		assertTrue(label.generate(), label.generate().contains("Nickname: "));
		assertEquals(input, children.get(1));
		assertEquals("text", input.getAttribute("type"));
		assertEquals("Nickname", input.getAttribute("name"));
		assertEquals("Nickname", input.getAttribute("id"));
		assertEquals("50", input.getAttribute("size"));
		assertEquals("Alice", input.getAttribute("value"));
	}

	/** The checkboxes of the identity creation wizard. */
	@Test public void testCheckboxInLabel() {
		final HTMLNode p = new HTMLNode("p");
		final HTMLNode label = WebPageImpl.addLabelledInput(p, "checkbox", "PublishTrustList", "true", false, "Publish the trust list");
		final HTMLNode checkbox = label.getChildren().get(0);
		assertEquals("checkbox", checkbox.getAttribute("type"));
		assertFalse(checkbox.getAttributes().containsKey("checked"));
		assertTrue(label.generate(), label.generate().contains("Publish the trust list"));
	}

	private static HTMLNode languages(String defaultLanguage, boolean allLanguages) {
		return NewBoardPage.getLanguageComboBox(defaultLanguage, new HashSet<String>(Arrays.asList("eng", "deu")), allLanguages,
			new LanguageNames(Locale.ENGLISH, "Multiple languages"), NewReplyPageTest.english());
	}

	private static List<String> values(HTMLNode group) {
		final List<String> result = new ArrayList<String>();
		for(HTMLNode option : group.getChildren())
			result.add(option.getAttribute("value"));
		return result;
	}

	/** The new board page labels the list of languages by its ID. */
	@Test public void testLanguageComboBoxHasID() {
		final HTMLNode select = languages("mul", false);
		assertEquals("select", select.getFirstTag());
		assertEquals("BoardLanguage", select.getAttribute("name"));
		assertEquals("BoardLanguage", select.getAttribute("id"));
	}

	/** The languages which boards use are the first ones, and no language is offered twice. */
	@Test public void testUsedLanguagesFirst() {
		final List<HTMLNode> groups = languages("mul", false).getChildren();
		assertEquals(Arrays.asList("eng", "deu", "mul"), values(groups.get(0)));
		assertEquals("selected", groups.get(0).getChildren().get(2).getAttribute("selected"));

		final List<String> others = values(groups.get(1));
		assertTrue("" + others.size(), others.size() > 140 && others.size() < 200);
		// Not all of them have a code of two letters: Chinese and Arabic have it only as a group of languages
		assertTrue("" + others, others.containsAll(Arrays.asList("als", "arb", "azj", "cmn", "ekk", "fra", "khk", "kmr", "lvs", "pbu", "pes",
			"plt", "swh", "uzn", "ydd", "zsm")));
		assertFalse(others.contains("eng"));
	}

	/** Languages without a code of two letters are offered on request, and if the user has chosen one before. */
	@Test public void testAllLanguages() {
		assertFalse(values(languages("mul", false).getChildren().get(1)).contains("tlh"));
		assertTrue(values(languages("tlh", false).getChildren().get(1)).contains("tlh"));

		final List<HTMLNode> all = languages("mul", true).getChildren();
		assertEquals(Board.getAllowedLanguages().size(), all.get(0).getChildren().size() + all.get(1).getChildren().size());
	}

	/** A puzzle: Its image, with an alternative text, is in the label of the field of its solution. */
	@Test public void testPuzzle() {
		final HTMLNode form = new HTMLNode("form");
		final HTMLNode cell = IntroduceIdentityPage.addPuzzle(form, 0, "puzzle-id", "Puzzle 1");
		assertEquals("puzzle", cell.getAttribute("class"));

		final HTMLNode hidden = cell.getChildren().get(0);
		assertEquals("hidden", hidden.getAttribute("type"));
		assertEquals("PuzzleID0", hidden.getAttribute("name"));
		assertEquals("puzzle-id", hidden.getAttribute("value"));

		final HTMLNode label = cell.getChildren().get(1);
		assertEquals("label", label.getFirstTag());
		final HTMLNode image = label.getChildren().get(0);
		assertEquals("img", image.getFirstTag());
		assertEquals("Puzzle 1", image.getAttribute("alt"));
		final HTMLNode solution = label.getChildren().get(2);
		assertEquals("text", solution.getAttribute("type"));
		assertEquals("Solutionpuzzle-id", solution.getAttribute("name"));
	}
}
