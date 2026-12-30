/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the user entered to search in the text of the messages. The syntax is the one of FMS:
 * <ul>
 * <li>Words are separated by spaces. All of them must be in the message, in any order. Parts of words are found, too.</li>
 * <li>Quotes at the start and at the end of a phrase: It must be in the message as it is. Operators have no meaning within it.</li>
 * <li>NOT, or - directly before a word or phrase: It must not be in the message.</li>
 * <li>AND, or + directly before a word or phrase: The default, so it changes nothing.</li>
 * <li>OR: Everything on its left or everything on its right matches, up to the next OR.</li>
 * </ul>
 * Operators can be in upper or lower case. All other characters have no special meaning, also not % and _.
 *
 * Any input can be parsed. {@link #getProblems()} tells what the user probably did not intend.
 */
public final class SearchText {

	/** In characters. Limits the time which a search needs, as each word is searched in each message. */
	public static final int MAX_LENGTH = 256;

	public enum Problem {
		/** The input is longer than {@link SearchText#MAX_LENGTH}: The rest was ignored. */
		TooLong,
		/** The last quote has no second one: The phrase ends at the end of the input. */
		UnclosedQuote,
		/** The input consists only of operators and empty quotes: Nothing matches. */
		NoWords
	}

	/** A word or a phrase. */
	private static final class Term {
		/** See {@link SearchText#normalize(String)}. */
		final String mText;
		/** True if it must not be in the message. */
		final boolean mExcluded;

		Term(String text, boolean excluded) {
			mText = normalize(text);
			mExcluded = excluded;
		}

		@Override public String toString() {
			return (mExcluded ? "-\"" : "\"") + mText + '"';
		}
	}

	/** The groups which are separated by OR. None of them is empty. */
	private final List<List<Term>> mGroups = new ArrayList<List<Term>>();

	private final EnumSet<Problem> mProblems = EnumSet.noneOf(Problem.class);

	private final boolean mIsEmpty;

	public SearchText(String input) {
		mIsEmpty = isBlank(input);
		parse(limitLength(input));
		if(mGroups.isEmpty() && !mIsEmpty)
			mProblems.add(Problem.NoWords);
	}

	private String limitLength(String input) {
		if(input.length() <= MAX_LENGTH)
			return input;
		mProblems.add(Problem.TooLong);
		// Do not keep half of a character which consists of two
		return input.substring(0, Character.isHighSurrogate(input.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH);
	}

	private void parse(String input) {
		final int length = input.length();
		List<Term> group = new ArrayList<Term>();
		boolean not = false; // Whether the operator before the next word is NOT
		int position = 0;

		while(true) {
			while(position < length && isSpace(input.charAt(position)))
				++position;
			if(position == length)
				break;

			final char sign = input.charAt(position);
			final boolean hasSign = sign == '-' || sign == '+';
			final int start = hasSign ? position + 1 : position;
			final String text;

			if(start < length && input.charAt(start) == '"') {
				int end = input.indexOf('"', start + 1);
				if(end == -1) {
					end = length;
					if(!mProblems.contains(Problem.TooLong)) // Then the second quote may have been cut off
						mProblems.add(Problem.UnclosedQuote);
				}
				text = input.substring(start + 1, end);
				position = Math.min(end + 1, length);
			} else {
				int end = start;
				while(end < length && !isSpace(input.charAt(end)))
					++end;
				text = input.substring(start, end);
				position = end;

				if(hasSign && isOnlySigns(text))
					continue; // For example "one - two": a dash and not an operator, it has no word
				if(!hasSign && text.equalsIgnoreCase("OR")) {
					addGroup(group);
					group = new ArrayList<Term>();
					not = false;
					continue;
				}
				if(!hasSign && (text.equalsIgnoreCase("AND") || text.equalsIgnoreCase("NOT"))) {
					not = text.equalsIgnoreCase("NOT");
					continue;
				}
			}

			if(!isBlank(text))
				group.add(new Term(text, hasSign ? sign == '-' : not));
			not = false;
		}
		addGroup(group);
	}

	/** An OR which has nothing on one of its sides is ignored. */
	private void addGroup(List<Term> group) {
		if(!group.isEmpty())
			mGroups.add(group);
	}

	private static boolean isOnlySigns(String text) {
		for(int i = 0; i < text.length(); ++i) {
			if(text.charAt(i) != '-' && text.charAt(i) != '+')
				return false;
		}
		return true;
	}

	/** Also true for the characters which {@link Character#isWhitespace(char)} excludes, for example the non-breaking space. */
	private static boolean isSpace(char c) {
		return Character.isWhitespace(c) || Character.isSpaceChar(c);
	}

	private static boolean isBlank(String text) {
		for(int i = 0; i < text.length(); ++i) {
			if(!isSpace(text.charAt(i)))
				return false;
		}
		return true;
	}

	/** @return True if the user entered nothing: Then each text matches. */
	public boolean isEmpty() {
		return mIsEmpty;
	}

	/** @return What the user should be told. Can contain more than one, or none. */
	public Set<Problem> getProblems() {
		return Collections.unmodifiableSet(mProblems);
	}

	public boolean matches(String text) {
		if(mIsEmpty)
			return true;
		final String normalized = normalize(text);
		for(List<Term> group : mGroups) {
			if(matches(group, normalized))
				return true;
		}
		return false;
	}

	private static boolean matches(List<Term> group, String normalized) {
		for(Term term : group) {
			if(normalized.contains(term.mText) == term.mExcluded)
				return false;
		}
		return true;
	}

	/**
	 * Two texts which only differ in the following become equal:
	 * <ul>
	 * <li>The case of letters, not only of ASCII ones and independent of the language of the computer.</li>
	 * <li>Whether an accent is a part of the letter or a separate character. It looks the same.</li>
	 * <li>Spaces and line breaks: Some newsreaders break the lines of a message, so a phrase can be on two lines.</li>
	 * </ul>
	 */
	static String normalize(String text) {
		// Upper case last: There are two lower case letters for the Greek sigma, but one upper case letter. Lower case first: There is an upper
		// case sharp s which toUpperCase() does not change to SS.
		final String upperCase = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT)
			.replace("I\u0307", "I"); // The Turkish I with a dot, whose lower case is the normal i

		final StringBuilder result = new StringBuilder(upperCase.length());
		boolean wasSpace = false;
		for(int i = 0; i < upperCase.length(); ++i) {
			final char c = upperCase.charAt(i);
			final boolean isSpace = isSpace(c);
			if(!isSpace)
				result.append(c);
			else if(!wasSpace)
				result.append(' ');
			wasSpace = isSpace;
		}
		return result.toString();
	}

	/** Only for debugging and unit tests: The groups, after {@link #normalize(String)}. */
	@Override public String toString() {
		final StringBuilder result = new StringBuilder();
		for(List<Term> group : mGroups) {
			if(result.length() > 0)
				result.append(" OR ");
			for(int i = 0; i < group.size(); ++i)
				result.append(i > 0 ? " " : "").append(group.get(i));
		}
		return result.toString();
	}

}
