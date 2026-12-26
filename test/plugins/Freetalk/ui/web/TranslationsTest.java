/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * Compares the files of the translations, l10n/lang_*.l10n, with the English one.
 *
 * A text which is missing in a translation is shown in English, so the translations may be incomplete, except the French one. A
 * placeholder such as ${boardname} which the English text does not have is never replaced: the user would see it.
 */
public final class TranslationsTest {

	private static final File L10N = new File(NoInlineStylesTest.findPages(), "../../l10n");

	private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^}]*\\}");

	/** @return The texts of the given file by their key, in the order of the file. */
	private static Map<String, String> read(String fileName) throws IOException {
		final List<String> lines = Files.readAllLines(new File(L10N, fileName).toPath(), StandardCharsets.UTF_8);
		final int end = lines.indexOf("End");
		assertTrue(fileName + " has no line End", end >= 0);

		final Map<String, String> texts = new LinkedHashMap<>();
		for(String line : lines.subList(0, end)) {
			final int separator = line.indexOf('=');
			if(separator < 0)
				continue;
			final String key = line.substring(0, separator);
			assertNull(fileName + " has the key twice: " + key, texts.put(key, line.substring(separator + 1)));
		}
		assertTrue(fileName, texts.size() > 0);
		return texts;
	}

	private static Set<String> placeholders(String text) {
		final Set<String> placeholders = new TreeSet<>();
		final Matcher matcher = PLACEHOLDER.matcher(text);
		while(matcher.find())
			placeholders.add(matcher.group());
		return placeholders;
	}

	/** The French translation is complete, has no obsolete texts, and its keys are in the order of the English file. */
	@Test public void testFrenchHasTheKeysOfEnglish() throws IOException {
		assertEquals(String.join("\n", read("lang_en.l10n").keySet()), String.join("\n", read("lang_fr.l10n").keySet()));
	}

	@Test public void testFrenchHasThePlaceholdersOfEnglish() throws IOException {
		final Map<String, String> french = read("lang_fr.l10n");
		for(Map.Entry<String, String> english : read("lang_en.l10n").entrySet()) {
			final String text = french.get(english.getKey());
			if(text != null) // Else testFrenchHasTheKeysOfEnglish() fails
				assertEquals(english.getKey(), placeholders(english.getValue()), placeholders(text));
		}
	}

	@Test public void testNoLanguageHasUnknownPlaceholders() throws IOException {
		final String[] files = L10N.list((dir, name) -> name.matches("lang_.*\\.l10n"));
		assertTrue("Translations not found: " + L10N.getAbsolutePath(), files != null && files.length > 1);

		final Map<String, String> english = read("lang_en.l10n");
		final List<String> unknown = new ArrayList<>();
		for(String file : files) {
			for(Map.Entry<String, String> translation : read(file).entrySet()) {
				final Set<String> placeholders = placeholders(translation.getValue());
				placeholders.removeAll(placeholders(english.getOrDefault(translation.getKey(), "")));
				if(!placeholders.isEmpty())
					unknown.add(file + ": " + translation.getKey() + ": " + placeholders);
			}
		}
		assertEquals(Collections.emptyList(), unknown);
	}
}
