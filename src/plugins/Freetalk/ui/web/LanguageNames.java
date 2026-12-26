/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.util.Locale;

import freenet.l10n.BaseL10n;
import freenet.l10n.ISO639_3.LanguageCode;

/** The names of the languages of the boards, in the language of the web interface. */
final class LanguageNames {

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

	/** @return For example "French". The English name of ISO 639-3 if Java does not know the language. */
	String get(LanguageCode language) {
		if(language.id.equals("mul"))
			return mMultilingual;

		// Java knows the languages which have a code of two letters, for others it returns the code.
		if(language.part1 != null && language.part1.length() == 2) {
			final String name = Locale.forLanguageTag(language.part1).getDisplayLanguage(mLocale);
			if(!name.isEmpty() && !name.equals(language.part1))
				return name.substring(0, 1).toUpperCase(mLocale) + name.substring(1);
		}
		return language.referenceName;
	}

}
