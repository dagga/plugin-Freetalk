/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.text.Collator;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import plugins.Freetalk.Board;
import freenet.l10n.BaseL10n;
import freenet.l10n.ISO639_3.LanguageCode;

/** The names of the languages of the boards, in the language of the web interface. */
final class LanguageNames {

	/**
	 * In ISO 639-3 the code of Arabic, Chinese and others stands for a group of languages, which the name of a board cannot have. Their
	 * most common language can be used, but it has no code of two letters: These are the codes of the groups.
	 */
	private static final Map<String, String> CODES_OF_GROUPS;
	static {
		final String[] codes = { "als", "sq", "arb", "ar", "azj", "az", "cmn", "zh", "ekk", "et", "khk", "mn", "kmr", "ku", "lvs", "lv",
			"pbu", "ps", "pes", "fa", "plt", "mg", "swh", "sw", "uzn", "uz", "ydd", "yi", "zsm", "ms" };
		final Map<String, String> map = new HashMap<String, String>();
		for(int i = 0; i < codes.length; i += 2)
			map.put(codes[i], codes[i + 1]);
		CODES_OF_GROUPS = Collections.unmodifiableMap(map);
	}

	private final Locale mLocale;
	private final String mMultilingual;

	LanguageNames(BaseL10n l10n) {
		// The short code may be "nb-no" or "pt-PT"
		this(Locale.forLanguageTag(l10n.getSelectedLanguage().shortCode), l10n.getString("Common.MultipleLanguages"));
	}

	LanguageNames(Locale locale, String multilingual) {
		mLocale = locale;
		mMultilingual = multilingual;
	}

	Locale getLocale() {
		return mLocale;
	}

	/** @return The languages with a code of two letters by their name, sorted. Not "multiple languages". */
	SortedMap<String, String> getCommonLanguages() {
		final SortedMap<String, String> result = new TreeMap<String, String>(Collator.getInstance(mLocale));
		for(LanguageCode language : Board.getAllowedLanguages().values()) {
			if(getShortCode(language) != null)
				result.put(get(language) + " (" + language.id + ")", language.id);
		}
		return result;
	}

	/** @return The language of the web interface as the first part of the name of a board, for example "fra". "eng" if there is none. */
	String getInterfaceLanguage() {
		for(LanguageCode language : Board.getAllowedLanguages().values()) {
			if(mLocale.getLanguage().equals(getShortCode(language)))
				return language.id;
		}
		return "eng";
	}

	/** @return The code in ISO 639-1, for example "fr", or null for the thousands of languages without one. */
	static String getShortCode(LanguageCode language) {
		if(language.part1 != null && language.part1.length() == 2)
			return language.part1;
		return CODES_OF_GROUPS.get(language.id);
	}

	/** @return For example "French". The English name of ISO 639-3 if Java does not know the language. */
	String get(LanguageCode language) {
		if(language.id.equals("mul"))
			return mMultilingual;

		// Java knows the languages which have a code of two letters, for others it returns the code.
		final String code = getShortCode(language);
		if(code != null) {
			final String name = Locale.forLanguageTag(code).getDisplayLanguage(mLocale);
			if(!name.isEmpty() && !name.equals(code))
				return name.substring(0, 1).toUpperCase(mLocale) + name.substring(1);
		}
		return language.referenceName;
	}

}
