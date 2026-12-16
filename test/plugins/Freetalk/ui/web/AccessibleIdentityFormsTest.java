/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

import freenet.support.HTMLNode;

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

	/** The new board page and the language filter of the boards list label the list of languages by its ID. */
	@Test public void testLanguageComboBoxHasID() {
		final HTMLNode select = NewBoardPage.getLanguageComboBox("mul");
		assertEquals("select", select.getFirstTag());
		assertEquals("BoardLanguage", select.getAttribute("name"));
		assertEquals("BoardLanguage", select.getAttribute("id"));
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
