/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;

import junit.framework.TestCase;
import plugins.Freetalk.SearchText.Problem;

public class SearchTextTest extends TestCase {

	private static void assertMatches(String input, String... texts) {
		for(String text : texts)
			assertTrue(input + " should find: " + text, new SearchText(input).matches(text));
	}

	private static void assertDoesNotMatch(String input, String... texts) {
		for(String text : texts)
			assertFalse(input + " should not find: " + text, new SearchText(input).matches(text));
	}

	private static void assertParsed(String expected, String input, Problem... problems) {
		final SearchText text = new SearchText(input);
		assertEquals(input, expected, text.toString());
		final EnumSet<Problem> expectedProblems = EnumSet.noneOf(Problem.class);
		expectedProblems.addAll(Arrays.asList(problems));
		assertEquals(input, expectedProblems, text.getProblems());
	}

	public void testAllWords() {
		assertParsed("\"ONE\" \"TWO\" \"THREE\"", "one two three");
		assertMatches("one two three", "one two three", "three, then two, then one", "threetwoone");
		assertDoesNotMatch("one two three", "one two", "", "three");
	}

	public void testPhraseAndExcludedWord() {
		assertParsed("\"ONE TWO\" -\"THREE\"", "\"one two\" -three");
		assertMatches("\"one two\" -three", "one two", "zero one two four");
		assertDoesNotMatch("\"one two\" -three", "one two three", "two one", "one, two", "three");
	}

	public void testOrAndNot() {
		assertParsed("\"ONE\" OR \"TWO\" -\"THREE\"", "one OR two NOT three");
		assertMatches("one OR two NOT three", "one", "one three", "two", "one two three");
		assertDoesNotMatch("one OR two NOT three", "two three", "three", "four");
	}

	public void testOperatorsWithinQuotes() {
		assertParsed("\"ONE OR TWO OR THREE\"", "\"one or two or three\"");
		assertMatches("\"one or two or three\"", "say one or two or three");
		assertDoesNotMatch("\"one or two or three\"", "one", "two", "one two three");
		assertParsed("\"-A AND NOT +B\"", "\"-a and not +b\"");
	}

	public void testAndWithExcludedPhrase() {
		assertParsed("\"ONE\" -\"TWO THREE\"", "one AND -\"two three\"");
		assertMatches("one AND -\"two three\"", "one", "one two", "one three two");
		assertDoesNotMatch("one AND -\"two three\"", "one two three", "two");
	}

	public void testSeveralGroups() {
		assertParsed("\"A\" \"B\" OR \"C\" OR -\"D\" \"E\"", "a b OR c OR NOT d e");
		assertMatches("a b OR c OR NOT d e", "ab", "c", "e");
		assertDoesNotMatch("a b OR c OR NOT d e", "a", "b", "d e");
	}

	public void testSignsAndWordsAreTheSame() {
		assertParsed("\"ONE\" \"TWO\" -\"THREE\"", "one +two -three");
		assertParsed("\"ONE\" \"TWO\" -\"THREE\"", "one AND two NOT three");
		assertParsed("\"ONE TWO\"", "+\"one two\"");
	}

	public void testOperatorsInUpperAndLowerCase() {
		assertParsed("\"A\" \"B\" -\"C\" OR \"D\"", "a and b not c or d");
		assertParsed("\"A\" \"B\" -\"C\" OR \"D\"", "a And b Not c Or d");
		assertParsed("\"ORANGE\" \"SAND\" \"NOTE\"", "orange sand note"); // Only whole words are operators
	}

	public void testPartsOfWords() {
		assertMatches("net", "Freenet");
		assertDoesNotMatch("-net", "Freenet");
	}

	/** The last operator before a word is the one which counts. It has no effect on the next group. */
	public void testOperatorsBeforeOperators() {
		assertParsed("\"A\" -\"B\"", "a and not b");
		assertParsed("\"A\" \"B\"", "a not and b");
		assertParsed("-\"A\"", "not not a");
		assertParsed("-\"A\"", "not -a");
		assertParsed("\"A\"", "not +a");
		assertParsed("\"A\" OR \"B\"", "a not or b");
		assertParsed("-\"A\" \"B\"", "not a b");
	}

	public void testCaseIsIgnored() {
		assertMatches("freenet", "FREENET", "FreeNet");
		assertMatches("FREENET", "freenet");
		assertMatches("\u00E9cole", "\u00C9COLE", "\u00C9cole", "\u00E9cole");
		assertMatches("\u00C9COLE", "une \u00E9cole");
		assertMatches("\u043F\u0440\u0438\u0432\u0435\u0442", "\u041F\u0420\u0418\u0412\u0415\u0422"); // Russian
		assertMatches("\u041F\u0420\u0418\u0412\u0415\u0422", "\u041F\u0440\u0438\u0432\u0435\u0442");
		assertMatches("\u03BF\u03B4\u03CC\u03C2", "\u039F\u0394\u038C\u03A3"); // Greek, with the sigma which is only at the end of words
		assertMatches("\u039F\u0394\u038C\u03A3", "\u03BF\u03B4\u03CC\u03C2", "\u03BF\u03B4\u03CC\u03C3\u03B1");
		assertMatches("stra\u00DFe", "STRASSE", "STRA\u1E9EE", "Stra\u00DFe");
		assertDoesNotMatch("ecole", "\u00E9cole"); // An accent is not the case of a letter
	}

	/** Java uses other rules for the letter i if the computer is Turkish. */
	public void testCaseDoesNotDependOnTheLocale() {
		final Locale locale = Locale.getDefault();
		try {
			Locale.setDefault(new Locale("tr", "TR"));
			assertMatches("information", "INFORMATION");
			assertMatches("INFORMATION", "information");
			assertMatches("\u0130stanbul", "istanbul", "\u0130STANBUL", "ISTANBUL");
			assertMatches("istanbul", "\u0130STANBUL");
			assertParsed("\"A\" -\"B\"", "a NOT b");
		} finally {
			Locale.setDefault(locale);
		}
	}

	/** Some programs store an accent as a separate character. */
	public void testAccentAsSeparateCharacter() {
		assertMatches("\u00E9cole", "E\u0301COLE");
		assertMatches("e\u0301cole", "\u00C9COLE");
	}

	/** Newsreaders break the lines. */
	public void testPhraseOnTwoLines() {
		assertMatches("\"one two\"", "one\ntwo", "one  two", "one \r\n two", "one\u00A0two");
		assertMatches("\"one   two\"", "one two");
		assertDoesNotMatch("\"one two\"", "onetwo", "one\n> two");
	}

	public void testWildcardsAreNormalCharacters() {
		assertMatches("100%", "It is 100% safe");
		assertDoesNotMatch("100%", "It costs 1000 Euro", "100");
		assertMatches("file_name", "my_file_name.txt");
		assertDoesNotMatch("file_name", "filename", "file-name");
		assertMatches("%", "%");
		assertDoesNotMatch("%", "text", "");
		assertDoesNotMatch("_", "text", "");
		assertMatches("-%", "text");
	}

	public void testOtherSpecialCharactersAreNormalOnes() {
		for(String text : new String[] { "*", "?", ".*", "[a", "(", ")", "\\", "\\E", "$1", "'", "''; DROP TABLE", "<b>", "&amp;", "\u0000", "\uD83D\uDE00" }) {
			final String quoted = '"' + text + '"';
			assertMatches(quoted, "a " + text + " b");
			assertDoesNotMatch(quoted, "text");
			assertEquals(EnumSet.noneOf(Problem.class), new SearchText(quoted).getProblems());
		}
		assertMatches("C++", "I like C++");
		assertDoesNotMatch("C++", "I like C");
		assertMatches("e-mail", "my E-Mail");
	}

	public void testNothingEntered() {
		for(String input : new String[] { "", " ", " \t\r\n ", "\u00A0\u3000" }) {
			assertParsed("", input);
			assertTrue(new SearchText(input).isEmpty());
			assertMatches(input, "text", "");
		}
	}

	public void testNoWords() {
		for(String input : new String[] { "-", "+", " - ", "- +", "--", "-+-", "\"\"", "-\"\"", "\" \"", "OR", "and", "not", "OR OR", "AND OR NOT",
				"\"\" OR -\"\"", "NOT -", "- OR +" }) {
			assertParsed("", input, Problem.NoWords);
			assertFalse(new SearchText(input).isEmpty());
			assertDoesNotMatch(input, "text", "-", "+", "", "or");
		}
		assertParsed("", "\"", Problem.NoWords, Problem.UnclosedQuote);
		assertParsed("", "-\"", Problem.NoWords, Problem.UnclosedQuote);
	}

	public void testEmptyGroupsAreIgnored() {
		assertParsed("\"ONE\"", "one OR");
		assertParsed("\"ONE\"", "OR one");
		assertParsed("\"ONE\" OR \"TWO\"", "one OR OR two");
		assertParsed("\"ONE\" OR \"TWO\"", "one OR \"\" OR - OR two");
		assertDoesNotMatch("one OR", "two");
	}

	public void testSignWithoutWord() {
		assertParsed("\"ONE\" \"TWO\"", "one - two"); // A dash in a sentence
		assertParsed("\"ONE\" \"TWO\"", "one + two");
		assertParsed("\"ONE\"", "one -");
		assertParsed("\"ONE\"", "one NOT");
		assertParsed("\"ONE\" \"TWO\"", "one -\"\" two");
		assertParsed("\"-\"", "\"-\""); // This is how to search for it
	}

	public void testUnclosedQuote() {
		assertParsed("\"ONE\" \"TWO THREE\"", "one \"two three", Problem.UnclosedQuote);
		assertParsed("\"ONE\" -\"TWO OR THREE\"", "one -\"two or three", Problem.UnclosedQuote);
		assertParsed("\"ONE\"", "one \"", Problem.UnclosedQuote);
	}

	public void testQuotesAtUnusualPlaces() {
		assertParsed("\"ONE TWO\" \"THREE\"", "\"one two\"three");
		assertParsed("\"ONE\" \"TWO\"", "\"one\"\"two\"");
		assertParsed("\"5\"\"", "5\""); // Only starts a phrase at the start of a word
	}

	public void testVeryLongInput() {
		final StringBuilder input = new StringBuilder();
		while(input.length() < 1000000)
			input.append("word ");
		final SearchText text = new SearchText(input.toString());
		assertEquals(EnumSet.of(Problem.TooLong), text.getProblems());
		assertTrue(text.matches("a word"));
		assertFalse(text.matches("text"));

		final char[] quotes = new char[1000000];
		Arrays.fill(quotes, '"');
		assertParsed("", new String(quotes), Problem.TooLong, Problem.NoWords);

		final char[] word = new char[SearchText.MAX_LENGTH];
		Arrays.fill(word, 'a');
		assertParsed('"' + new String(word).toUpperCase(Locale.ROOT) + '"', new String(word));
		assertEquals(EnumSet.of(Problem.TooLong), new SearchText('"' + new String(word) + '"').getProblems()); // Not "unclosed"
	}

	/** The end must not be between the two halves of a character. */
	public void testLongInputWithSurrogates() {
		final StringBuilder input = new StringBuilder("a");
		while(input.length() <= SearchText.MAX_LENGTH)
			input.append("\uD83D\uDE00");
		assertMatches(input.toString(), input.substring(0, SearchText.MAX_LENGTH - 1) + "!");
	}

}
