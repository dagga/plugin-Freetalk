package plugins.Freetalk;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import plugins.Freetalk.Quoting.TextElement;
import plugins.Freetalk.Quoting.TextElementType;
import freenet.keys.FreenetURI;
import freenet.support.HTMLEntities;
import freenet.support.URLEncoder;

/**
 * Parses the text of a message, written in a safe subset of Markdown, into a tree of {@link TextElement}s, which
 * {@code ThreadPage.elementsToHTML()} renders.
 *
 * <h3>Supported syntax</h3>
 * <ul>
 * <li>{@code *emphasis*} and {@code _emphasis_}: {@link TextElementType#Italic}. An {@code _} inside a word, as in
 * {@code snake_case}, is text.</li>
 * <li>{@code **strong**} and {@code __strong__}: {@link TextElementType#Bold}.</li>
 * <li>{@code ~~strikethrough~~} (GFM): {@link TextElementType#Strikethrough}. A single {@code ~}, or three, is text.</li>
 * <li>{@code `code`}: {@link TextElementType#InlineCode}. Fenced blocks (lines of three or more {@code `} or
 * {@code ~}) and indented blocks (four spaces or a tab, after a blank line): {@link TextElementType#Code}. The content
 * of code is not parsed.</li>
 * <li>Lines which start with {@code >}: {@link TextElementType#Quote}, nested with {@code >>} or {@code > >}. A line
 * without {@code >} ends the quote: unlike CommonMark there are no "lazy" continuation lines, as in the quotes of
 * e-mail and NNTP.</li>
 * <li>{@code [text](URI)}: {@link TextElementType#Link}, {@code ![alt](URI)}: {@link TextElementType#Image},
 * {@code <URI>}, Freenet keys written as text ({@code CHK@}, {@code SSK@}, {@code USK@}, {@code KSK@}) and, as
 * in GFM, web addresses written as text ({@code http://}, {@code https://}, {@code www.}): {@link TextElementType#Link}.
 * E-mail addresses are text: there are no {@code mailto:} links. The URI is in the attribute {@value #URI}, the alternative text of an image in
 * {@value #ALT}, the text of a link in the children of the element. Only Freenet keys and {@code http(s)} URIs make
 * links: any other URI, such as {@code javascript:}, leaves the whole construct as text. A title,
 * {@code [text](URI "title")}, is in the attribute {@value #TITLE}. An image may be the text of a link:
 * {@code [![alt](image)](URI)}.</li>
 * <li>References: {@code [text][label]}, {@code [label][]} and {@code [label]}, and {@code ![alt][label]} for an image,
 * with the definition {@code [label]: URI "title"} on its own line, anywhere in the text, which is not shown. Labels are
 * compared without case. A definition whose URI may not be linked is no definition, and stays text.</li>
 * <li>A backslash before an ASCII punctuation character makes it text: {@code \*} is a {@code *}. A backslash at the end
 * of a line, which CommonMark makes a line break, is removed: every line break is kept anyway.</li>
 * <li>HTML entities, named ({@code &amp;copy;}, those of HTML 4) or numeric ({@code &amp;#169;},
 * {@code &amp;#xA9;}), are decoded into the character, which stays text.</li>
 * <li>Headings: a line which starts with 1 to 6 {@code #} and a space, or a line of text followed by a line of at least
 * three {@code =} (level 1) or {@code -} (level 2): {@link TextElementType#Heading}, with its level in
 * {@value #LEVEL}. A closing sequence of {@code #} is removed. Unlike CommonMark, an underline of one or two
 * characters is text, so that the "--" of a signature does not make a heading of the line before it.</li>
 * <li>A line of three or more {@code -}, {@code *} or {@code _}, maybe separated by spaces:
 * {@link TextElementType#Rule}.</li>
 * <li>Lists: lines which start with {@code *}, {@code -} or {@code +} and a space, or with a number of up to 9 digits
 * and {@code .} or {@code )}: {@link TextElementType#List} of {@link TextElementType#ListItem}s. A list is ordered if
 * it has the attribute {@value #START}, the number of its first item: the next items are numbered from it, whatever
 * their number in the text, as in CommonMark. A line indented as far as the text after the marker continues the item,
 * a nested list included. A line which is less indented and is not an item of the same kind ends the list: as in
 * quotes there are no "lazy" continuation lines. A list only interrupts a paragraph if its first item is not empty and
 * is a bullet or starts at 1, so that "In
1986. we" stays text. An item which starts with {@code [ ]} or
 * {@code [x]} is a task: the attribute {@value #CHECKED} is "false" or "true".</li>
 * <li>Tables (GFM): a line with {@code |} between its cells, then a line of cells of {@code -} with a {@code |}, maybe
 * with {@code :} for the alignment ({@code :---} left, {@code :---:} center, {@code ---:} right), then the rows up to a
 * blank line or another block: {@link TextElementType#Table} of {@link TextElementType#TableRow}s of
 * {@link TextElementType#TableCell}s. The first row has the attribute {@value #HEADER}, a cell which is aligned the
 * attribute {@value #ALIGN}. A {@code |} in a cell is written {@code \|}. At most {@link #MAX_COLUMNS} columns.</li>
 * <li>Footnotes (GFM): {@code [^label]}, a {@link TextElementType#FootnoteReference}, and its definition
 * {@code [^label]: text} on its own line, anywhere in the text, continued by the lines indented by 4 spaces. The
 * footnotes which are referenced are numbered in the order of their first reference, and their definitions are moved
 * into a {@link TextElementType#Footnotes} at the end of the tree. A reference to a footnote which is not defined is
 * text, a definition which is not referenced is not shown.</li>
 * </ul>
 * Everything else is text, and stays as typed. Each line break of the
 * text is kept: the renderer shows it. Raw HTML is never interpreted: it is text, which the renderer escapes.
 *
 * <h3>Quotes of messages</h3>
 * The quote of a message carries the Freetalk address of its author and the ID of the message. They are written on the
 * first line of the quote, which stays readable as text in other clients:
 * <pre>
 * &gt; **nick@identityID.freetalk** wrote (message messageID):
 * &gt; quoted text
 * </pre>
 * The parser removes this line from the quote and sets the attributes {@value #AUTHOR} and {@value #MESSAGE} of the
 * {@link TextElementType#Quote} from it. {@code > **name** wrote:} only sets {@value #AUTHOR}. {@link #quoteHeader(String,
 * String)} writes the line, {@link Quoting#getFullQuote(Message)} the whole quote.
 *
 * <h3>Malicious input</h3>
 * The parser never throws on any text: what it does not recognise stays text. Nesting, of quotes and of inline
 * elements together, is limited to {@link #MAX_DEPTH} levels, deeper markup stays text. Its running time grows
 * linearly with the length of the text, apart from link destinations, whose length is limited to
 * {@link #MAX_URI_LENGTH}. It uses no regular expression which could backtrack exponentially.
 */
public final class MarkdownParser {

	/** Attribute of {@link TextElementType#Link} and {@link TextElementType#Image}: the URI. */
	public static final String URI = "uri";

	/** Attribute of {@link TextElementType#Link} and {@link TextElementType#Image}: the title, if any. */
	public static final String TITLE = "title";

	/** Attribute of {@link TextElementType#Image}: the alternative text. */
	public static final String ALT = "alt";

	/** Attribute of {@link TextElementType#Heading}: its level, from "1" ({@code #}) to "6" ({@code ######}). */
	public static final String LEVEL = "level";

	/** Attribute of an ordered {@link TextElementType#List}: the number of its first item. A bullet list has none. */
	public static final String START = "start";

	/** Attribute of a {@link TextElementType#ListItem} which is a task: "true" if it is done, else "false". */
	public static final String CHECKED = "checked";

	/** Attribute of the first {@link TextElementType#TableRow} of a table: "true". */
	public static final String HEADER = "header";

	/** Attribute of a {@link TextElementType#TableCell} which is aligned: "left", "center" or "right". */
	public static final String ALIGN = "align";

	/** Maximal number of columns of a table: a table with more is text. */
	public static final int MAX_COLUMNS = 64;

	/** Attribute of {@link TextElementType#FootnoteReference} and {@link TextElementType#Footnote}: the number of the footnote. */
	public static final String NUMBER = "number";

	/** Attribute of {@link TextElementType#FootnoteReference}: "1" for the first reference to its footnote, "2" for the second... */
	public static final String REFERENCE = "reference";

	/** Attribute of {@link TextElementType#Quote}: the Freetalk address, or name, of the author of the quoted text. */
	public static final String AUTHOR = "author";

	/** Attribute of {@link TextElementType#Quote}: the ID of the quoted message. */
	public static final String MESSAGE = "message";

	/** Maximal nesting of quotes and inline elements. Deeper markup is shown as text. */
	public static final int MAX_DEPTH = 32;

	/** Maximal length of the URI of a link: a longer one is not a link. */
	public static final int MAX_URI_LENGTH = 2048;

	/** The first line of a quote of a message, without its "&gt;": see {@link #quoteHeader(String, String)}. */
	private static final Pattern QUOTE_HEADER = Pattern.compile("\\*\\*(.+)\\*\\* wrote(?: \\(message (\\S+)\\))?:\\s*");

	/** The start of a fenced code block: up to 3 spaces, then 3 or more backticks or tildes, then the "info string". */
	private static final Pattern FENCE = Pattern.compile(" {0,3}(`{3,}|~{3,})(.*)");

	/** A Freenet key written as text: the characters of keys which Freetalk always linked. */
	private static final Pattern KEY = Pattern.compile("(CH|SS|US|KS)K@[%,~" + Pattern.quote(URLEncoder.getSafeURLCharacters()) + "]+");

	private MarkdownParser() {
	}

	/**
	 * @return The tree of the text: a {@link TextElementType#PlainText} element without content, whose children are the
	 *     elements of the text.
	 */
	public static TextElement parse(String text) {
		final TextElement root = new TextElement(TextElementType.PlainText);
		if(text == null || text.isEmpty())
			return root;

		final String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
		final List<String> lines = Arrays.asList(normalized.split("\n", -1));
		// The definitions of references may come after the references: a first pass collects them.
		final Context context = new Context();
		parseBlocks(lines, 0, context);
		context.collecting = false;
		root.mChildren.addAll(parseBlocks(lines, 0, context));
		final TextElement footnotes = context.footnotes();
		if(footnotes != null)
			root.mChildren.add(footnotes);
		return root;
	}

	/**
	 * @param messageID May be null, then only the author is written.
	 * @return The first line of a quote of a message by the given author, without the "&gt; " which starts each line of
	 *     the quote: {@code **authorAddress** wrote (message messageID):}.
	 */
	public static String quoteHeader(String authorAddress, String messageID) {
		final StringBuilder header = new StringBuilder();
		header.append("**").append(authorAddress).append("** wrote");
		if(messageID != null)
			header.append(" (message ").append(messageID).append(')');
		return header.append(':').toString();
	}

	/**
	 * @return True if the URI may be linked: a Freenet key, with or without "freenet:" prefix, or an http or https URI.
	 */
	public static boolean isLinkable(String uri) {
		if(uri == null || uri.isEmpty() || uri.length() > MAX_URI_LENGTH)
			return false;
		for(int i = 0; i < uri.length(); ++i) {
			if(Character.isWhitespace(uri.charAt(i)) || Character.isISOControl(uri.charAt(i)))
				return false;
		}

		final String lower = uri.toLowerCase();
		if(lower.startsWith("http://") || lower.startsWith("https://")) {
			try {
				final URI parsed = new URI(uri);
				return parsed.getHost() != null;
			} catch(URISyntaxException e) {
				return false;
			}
		}

		try {
			new FreenetURI(uri);
			return true;
		} catch(MalformedURLException e) {
			return false;
		} catch(RuntimeException e) {
			return false;
		}
	}

	/** What the parser knows about the whole text: the definitions of references. */
	private static final class Context {

		/** The definitions of references, by normalised label: the URI and the title, which may be null. */
		final HashMap<String, String[]> references = new HashMap<String, String[]>();

		/** True during the first pass, which only collects definitions: then inline elements are not parsed. */
		boolean collecting = true;

		List<TextElement> parseInline(String text, int depth) {
			if(collecting)
				return Collections.emptyList();
			return new InlineParser(text, this).parse(depth);
		}

		/** @return The URI and the title of the reference, which may be null, or null if it is not defined. */
		String[] reference(String label) {
			return references.get(normalizeLabel(label));
		}

		/** The lines of the definitions of footnotes, by normalised label. */
		final HashMap<String, List<String>> footnotes = new HashMap<String, List<String>>();

		/** The labels of the footnotes which are referenced, in the order of their first reference: the footnote i has number i + 1. */
		final List<String> footnoteOrder = new ArrayList<String>();

		/** For each footnote which is referenced, by normalised label: its number, and the number of references to it. */
		final HashMap<String, int[]> footnoteReferences = new HashMap<String, int[]>();

		/**
		 * @return The reference to the footnote, with its number and the number of the reference, or null if the footnote is not defined.
		 */
		TextElement footnoteReference(String label) {
			final String normalized = normalizeLabel(label);
			if(!footnotes.containsKey(normalized))
				return null;
			int[] numbers = footnoteReferences.get(normalized);
			if(numbers == null) {
				if(footnoteOrder.size() >= MAX_FOOTNOTES)
					return null;
				footnoteOrder.add(normalized);
				footnoteReferences.put(normalized, numbers = new int[] { footnoteOrder.size(), 0 });
			}
			++numbers[1];
			final TextElement reference = new TextElement(TextElementType.FootnoteReference);
			reference.mAttributes.put(NUMBER, Integer.toString(numbers[0]));
			reference.mAttributes.put(REFERENCE, Integer.toString(numbers[1]));
			return reference;
		}

		/**
		 * @return The footnotes which are referenced, in the order of their numbers, or null if there is none. The references in a footnote
		 *     may add footnotes after it.
		 */
		TextElement footnotes() {
			if(footnoteOrder.isEmpty())
				return null;
			final TextElement result = new TextElement(TextElementType.Footnotes);
			for(int i = 0; i < footnoteOrder.size(); ++i) {
				final TextElement footnote = new TextElement(TextElementType.Footnote);
				footnote.mAttributes.put(NUMBER, Integer.toString(i + 1));
				footnote.mChildren.addAll(parseBlocks(footnotes.get(footnoteOrder.get(i)), 1, this));
				result.mChildren.add(footnote);
			}
			return result;
		}
	}

	/** Maximal number of footnotes of a text. */
	private static final int MAX_FOOTNOTES = 1000;

	/**
	 * Parses the definition of a footnote, {@code [^label]: text}, at line i: the text goes on in the lines which are indented by 4
	 * spaces, also after blank lines. The first definition of a label counts.
	 * @return The index of the line after the definition, or -1 if there is none at line i.
	 */
	private static int parseFootnoteDefinition(List<String> lines, int i, Context context) {
		final String line = lines.get(i);
		final int start = indentation(line);
		if(start < 0 || !line.startsWith("[^", start))
			return -1;
		final int close = line.indexOf("]:", start);
		if(close < 0)
			return -1;
		final String label = line.substring(start + 2, close);
		if(label.isEmpty() || label.length() > MAX_LABEL_LENGTH || hasBlankOrBracket(label))
			return -1;

		final List<String> content = new ArrayList<String>();
		content.add(line.substring(close + 2).trim());
		int j = i + 1;
		while(j < lines.size()) {
			final String next = expandIndentation(lines.get(j));
			if(next.startsWith("    ")) {
				content.add(next.substring(4));
				++j;
			} else if(isBlank(next)) {
				int k = j;
				while(k < lines.size() && isBlank(lines.get(k)))
					++k;
				if(k >= lines.size() || !expandIndentation(lines.get(k)).startsWith("    "))
					break;
				for(; j < k; ++j)
					content.add("");
			} else
				break;
		}

		if(context.collecting) {
			final String normalized = normalizeLabel(label);
			if(!context.footnotes.containsKey(normalized))
				context.footnotes.put(normalized, content);
		}
		return j;
	}

	private static boolean hasBlankOrBracket(String label) {
		for(int i = 0; i < label.length(); ++i) {
			if(Character.isWhitespace(label.charAt(i)) || label.charAt(i) == '[' || label.charAt(i) == ']')
				return true;
		}
		return false;
	}

	/** Maximal length of the label of a reference, as in CommonMark. */
	private static final int MAX_LABEL_LENGTH = 999;

	/** @return The label, in lower case and with its blanks collapsed, as CommonMark compares labels. */
	private static String normalizeLabel(String label) {
		final StringBuilder normalized = new StringBuilder(label.length());
		boolean blank = false;
		for(int i = 0; i < label.length(); ++i) {
			final char c = label.charAt(i);
			if(Character.isWhitespace(c))
				blank = normalized.length() > 0;
			else {
				if(blank)
					normalized.append(' ');
				blank = false;
				normalized.append(c);
			}
		}
		return normalized.toString().toLowerCase(Locale.ROOT);
	}

	/**
	 * Parses the definition of a reference, {@code [label]: URI "title"}, on one line. The URI must be one which may be linked: else the
	 * line is no definition, and stays text. The first definition of a label counts.
	 * @return True if the line is a definition. It is added to the context in the first pass.
	 */
	private static boolean parseDefinition(String line, Context context) {
		final int start = indentation(line);
		if(start < 0 || start >= line.length() || line.charAt(start) != '[')
			return false;
		int i = start + 1;
		while(i < line.length() && line.charAt(i) != ']' && line.charAt(i) != '[') {
			if(line.charAt(i) == '\\' && i + 1 < line.length())
				++i;
			++i;
		}
		if(i >= line.length() || line.charAt(i) != ']' || i + 1 >= line.length() || line.charAt(i + 1) != ':')
			return false;
		final String label = line.substring(start + 1, i);
		// "[^label]:" defines a footnote.
		if(isBlank(label) || label.length() > MAX_LABEL_LENGTH || label.charAt(0) == '^')
			return false;

		i += 2;
		while(i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t'))
			++i;
		final StringBuilder uri = new StringBuilder();
		if(i < line.length() && line.charAt(i) == '<') {
			final int close = line.indexOf('>', i);
			if(close < 0)
				return false;
			uri.append(line, i + 1, close);
			i = close + 1;
		} else {
			while(i < line.length() && line.charAt(i) != ' ' && line.charAt(i) != '\t')
				uri.append(line.charAt(i++));
		}
		if(!isLinkable(uri.toString()))
			return false;

		final int afterURI = i;
		while(i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t'))
			++i;
		String title = null;
		if(i < line.length()) {
			if(i == afterURI)
				return false;
			final char open = line.charAt(i);
			final char close = open == '(' ? ')' : open;
			final String rest = line.trim();
			if((open != '"' && open != '\'' && open != '(') || rest.length() < 2 || rest.charAt(rest.length() - 1) != close
					|| line.lastIndexOf(close) <= i)
				return false;
			title = unescapeTitle(line.substring(i + 1, line.lastIndexOf(close)));
		}

		if(context.collecting) {
			final String normalized = normalizeLabel(label);
			if(!context.references.containsKey(normalized))
				context.references.put(normalized, new String[] { uri.toString(), title });
		}
		return true;
	}

	/** @return The title with the backslash of each escaped punctuation character removed and its entities decoded. */
	private static String unescapeTitle(String title) {
		return new InlineParser(title, null).unescape(0, title.length());
	}

	// Blocks: quotes, code blocks and lines of text.

	private static List<TextElement> parseBlocks(List<String> lines, int depth, Context context) {
		final List<TextElement> result = new ArrayList<TextElement>();
		final List<String> textLines = new ArrayList<String>();
		int i = 0;

		while(i < lines.size()) {
			final String line = lines.get(i);

			if(depth < MAX_DEPTH && quoteMarkerEnd(line) >= 0) {
				final List<String> quoted = new ArrayList<String>();
				for(; i < lines.size() && quoteMarkerEnd(lines.get(i)) >= 0; ++i) {
					final String quotedLine = lines.get(i);
					int start = quoteMarkerEnd(quotedLine);
					if(start < quotedLine.length() && quotedLine.charAt(start) == ' ')
						++start;
					quoted.add(quotedLine.substring(start));
				}
				flushText(result, textLines, depth, true, context);
				result.add(parseQuote(quoted, depth + 1, context));
				continue;
			}

			final Matcher fence = FENCE.matcher(line);
			if(fence.matches() && !(fence.group(1).charAt(0) == '`' && fence.group(2).indexOf('`') >= 0)) {
				final String marker = fence.group(1);
				final StringBuilder code = new StringBuilder();
				int j = i + 1;
				for(; j < lines.size(); ++j) {
					final String trimmed = lines.get(j).trim();
					if(trimmed.length() >= marker.length() && isRepeated(trimmed, marker.charAt(0)))
						break;
					if(j > i + 1)
						code.append('\n');
					code.append(lines.get(j));
				}
				flushText(result, textLines, depth, true, context);
				result.add(codeBlock(code.toString()));
				i = Math.min(j + 1, lines.size());
				continue;
			}

			if(isIndentedCode(line) && (textLines.isEmpty() || isBlank(textLines.get(textLines.size() - 1)))) {
				int last = i;
				for(int j = i; j < lines.size() && (isIndentedCode(lines.get(j)) || isBlank(lines.get(j))); ++j) {
					if(!isBlank(lines.get(j)))
						last = j;
				}
				final StringBuilder code = new StringBuilder();
				for(int j = i; j <= last; ++j) {
					if(j > i)
						code.append('\n');
					code.append(removeIndentation(lines.get(j)));
				}
				flushText(result, textLines, depth, true, context);
				result.add(codeBlock(code.toString()));
				i = last + 1;
				continue;
			}

			final int level = atxHeadingLevel(line);
			if(level > 0) {
				flushText(result, textLines, depth, true, context);
				result.add(heading(level, atxHeadingContent(line, level), depth, context));
				++i;
				continue;
			}

			final int underline = setextUnderlineLevel(line);
			if(underline > 0 && !textLines.isEmpty() && !isBlank(textLines.get(textLines.size() - 1))) {
				// The heading is the paragraph before the underline: the lines after the last blank line.
				int start = textLines.size();
				while(start > 0 && !isBlank(textLines.get(start - 1)))
					--start;
				final StringBuilder content = new StringBuilder();
				for(int j = start; j < textLines.size(); ++j) {
					if(j > start)
						content.append('\n');
					content.append(textLines.get(j).trim());
				}
				textLines.subList(start, textLines.size()).clear();
				flushText(result, textLines, depth, true, context);
				result.add(heading(underline, content.toString(), depth, context));
				++i;
				continue;
			}

			if(isRule(line)) {
				flushText(result, textLines, depth, true, context);
				result.add(new TextElement(TextElementType.Rule));
				++i;
				continue;
			}

			int afterDefinition = -1;
			if(!endsWithParagraph(textLines)) {
				afterDefinition = parseFootnoteDefinition(lines, i, context);
				if(afterDefinition < 0 && parseDefinition(line, context))
					afterDefinition = i + 1;
			}
			if(afterDefinition >= 0) {
				// Not shown: with the blank lines after it, if a blank line or nothing is before it.
				i = afterDefinition;
				while(i < lines.size() && isBlank(lines.get(i)) && (textLines.isEmpty() || isBlank(textLines.get(textLines.size() - 1))))
					++i;
				// At the end, the blank lines before it end nothing.
				if(i == lines.size()) {
					while(!textLines.isEmpty() && isBlank(textLines.get(textLines.size() - 1)))
						textLines.remove(textLines.size() - 1);
				}
				continue;
			}

			final ListMarker marker = depth < MAX_DEPTH ? ListMarker.parse(expandIndentation(line)) : null;
			if(marker != null && (!endsWithParagraph(textLines) || marker.canInterruptParagraph())) {
				flushText(result, textLines, depth, true, context);
				i = parseList(lines, i, marker, depth, result, context);
				continue;
			}

			if(i + 1 < lines.size()) {
				final String[] alignments = tableAlignments(line, lines.get(i + 1));
				if(alignments != null) {
					flushText(result, textLines, depth, true, context);
					i = parseTable(lines, i, alignments, depth, result, context);
					continue;
				}
			}

			textLines.add(line);
			++i;
		}

		flushText(result, textLines, depth, false, context);
		return result;
	}

	private static TextElement parseQuote(List<String> lines, int depth, Context context) {
		final TextElement quote = new TextElement(TextElementType.Quote);
		List<String> content = lines;

		final Matcher header = QUOTE_HEADER.matcher(lines.get(0));
		if(header.matches()) {
			quote.mAttributes.put(AUTHOR, header.group(1));
			if(header.group(2) != null)
				quote.mAttributes.put(MESSAGE, header.group(2));
			content = lines.subList(1, lines.size());
		}

		quote.mChildren.addAll(parseBlocks(content, depth, context));
		return quote;
	}

	/**
	 * Adds the lines of text which were collected before a block, or at the end, and clears them.
	 * @param beforeBlock True if a block follows: the blank lines at the end are removed, the margins of the block
	 *     separate it from the text. The blank lines at the start are removed if a block comes before.
	 */
	private static void flushText(List<TextElement> result, List<String> lines, int depth, boolean beforeBlock, Context context) {
		int start = 0;
		int end = lines.size();
		if(!result.isEmpty()) {
			while(start < end && isBlank(lines.get(start)))
				++start;
		}
		if(beforeBlock) {
			while(end > start && isBlank(lines.get(end - 1)))
				--end;
		}

		if(start < end) {
			final StringBuilder text = new StringBuilder();
			for(int i = start; i < end; ++i) {
				if(i > start)
					text.append('\n');
				text.append(lines.get(i));
			}
			result.addAll(context.parseInline(text.toString(), depth));
		}
		lines.clear();
	}

	/**
	 * Parses the list whose first item starts at line i, and adds it to the result.
	 * @return The index of the first line after the list.
	 */
	private static int parseList(List<String> lines, int i, ListMarker first, int depth, List<TextElement> result, Context context) {
		final TextElement list = new TextElement(TextElementType.List);
		if(first.start >= 0)
			list.mAttributes.put(START, Long.toString(first.start));

		ListMarker item = first;
		List<String> itemLines = new ArrayList<String>();
		itemLines.add(first.content);
		int j = i + 1;
		while(j < lines.size()) {
			final String line = expandIndentation(lines.get(j));
			if(isBlank(line)) {
				// Blank lines belong to the list if it goes on after them.
				int next = j;
				while(next < lines.size() && isBlank(lines.get(next)))
					++next;
				if(next >= lines.size() || continuesList(expandIndentation(lines.get(next)), item, first) == null)
					break;
				for(; j < next; ++j)
					itemLines.add("");
				continue;
			}

			final ListMarker next = continuesList(line, item, first);
			if(next == null)
				break;
			if(next == item)
				itemLines.add(line.substring(item.contentOffset));
			else {
				list.mChildren.add(listItem(itemLines, depth, context));
				item = next;
				itemLines = new ArrayList<String>();
				itemLines.add(next.content);
			}
			++j;
		}
		list.mChildren.add(listItem(itemLines, depth, context));
		result.add(list);
		return j;
	}

	/**
	 * @param line A line which is not blank, after the given item of the list which starts with the given first item.
	 * @return The given item if the line continues it, the marker of the next item if the line starts it, or null if the line
	 *     ends the list.
	 */
	private static ListMarker continuesList(String line, ListMarker item, ListMarker first) {
		int indentation = 0;
		while(indentation < line.length() && line.charAt(indentation) == ' ')
			++indentation;
		if(indentation >= item.contentOffset)
			return item;
		if(isRule(line))
			return null;
		final ListMarker next = ListMarker.parse(line);
		return next != null && next.isSameKind(first) ? next : null;
	}

	private static TextElement listItem(List<String> lines, int depth, Context context) {
		final TextElement item = new TextElement(TextElementType.ListItem);
		int end = lines.size();
		while(end > 0 && isBlank(lines.get(end - 1)))
			--end;
		final List<String> content = new ArrayList<String>(lines.subList(0, end));
		if(!content.isEmpty()) {
			final String first = content.get(0);
			if(first.length() >= 3 && first.charAt(0) == '[' && first.charAt(2) == ']' && "xX ".indexOf(first.charAt(1)) >= 0
					&& (first.length() == 3 || first.charAt(3) == ' ' || first.charAt(3) == '\t')) {
				item.mAttributes.put(CHECKED, Boolean.toString(first.charAt(1) != ' '));
				content.set(0, first.substring(Math.min(4, first.length())));
			}
		}
		item.mChildren.addAll(parseBlocks(content, depth + 1, context));
		return item;
	}

	/**
	 * @return The alignments of the columns of the table whose header is the given line and whose delimiter row is the next line, null
	 *     for a column which is not aligned; or null if these lines do not start a table.
	 */
	private static String[] tableAlignments(String header, String delimiters) {
		if(header.indexOf('|') < 0 || delimiters.indexOf('|') < 0 || indentation(header) < 0 || indentation(delimiters) < 0)
			return null;
		final List<String> delimiterCells = tableCells(delimiters);
		if(delimiterCells == null || delimiterCells.size() > MAX_COLUMNS)
			return null;
		final String[] alignments = new String[delimiterCells.size()];
		for(int i = 0; i < alignments.length; ++i) {
			final String cell = delimiterCells.get(i).trim();
			final boolean left = cell.startsWith(":");
			final boolean right = cell.endsWith(":") && cell.length() > 1;
			final String dashes = cell.substring(left ? 1 : 0, cell.length() - (right ? 1 : 0));
			if(dashes.isEmpty() || !isRepeated(dashes, '-'))
				return null;
			alignments[i] = left && right ? "center" : left ? "left" : right ? "right" : null;
		}
		final List<String> headerCells = tableCells(header);
		return headerCells != null && headerCells.size() == alignments.length ? alignments : null;
	}

	/**
	 * @return The cells of a row of a table: the parts of the line between the "|" which are not escaped, without the "|" at its start and
	 *     at its end. Null if there are more than {@link #MAX_COLUMNS} cells.
	 */
	private static List<String> tableCells(String line) {
		String row = line.trim();
		if(row.startsWith("|"))
			row = row.substring(1);
		final List<String> cells = new ArrayList<String>();
		int start = 0;
		for(int i = 0; i < row.length(); ++i) {
			if(row.charAt(i) == '\\')
				++i;
			else if(row.charAt(i) == '|') {
				cells.add(row.substring(start, i));
				start = i + 1;
				if(cells.size() > MAX_COLUMNS)
					return null;
			}
		}
		// A "|" at the end closes the last cell.
		if(start < row.length() || cells.isEmpty())
			cells.add(row.substring(start));
		return cells;
	}

	/**
	 * Parses the table whose header is at line i, and adds it to the result.
	 * @return The index of the first line after the table.
	 */
	private static int parseTable(List<String> lines, int i, String[] alignments, int depth, List<TextElement> result, Context context) {
		final TextElement table = new TextElement(TextElementType.Table);
		table.mChildren.add(tableRow(tableCells(lines.get(i)), alignments, true, depth, context));
		int j = i + 2;
		for(; j < lines.size(); ++j) {
			final String line = lines.get(j);
			if(isBlank(line) || quoteMarkerEnd(line) >= 0 || FENCE.matcher(line).matches() || atxHeadingLevel(line) > 0 || isRule(line)
					|| isIndentedCode(line) || ListMarker.parse(expandIndentation(line)) != null)
				break;
			final List<String> cells = tableCells(line);
			table.mChildren.add(tableRow(cells != null ? cells : Collections.singletonList(line), alignments, false, depth, context));
		}
		result.add(table);
		return j;
	}

	/** @return A row of the table, with as many cells as it has columns: the missing ones are empty, the others are left out. */
	private static TextElement tableRow(List<String> cells, String[] alignments, boolean header, int depth, Context context) {
		final TextElement row = new TextElement(TextElementType.TableRow);
		if(header)
			row.mAttributes.put(HEADER, "true");
		for(int i = 0; i < alignments.length; ++i) {
			final TextElement cell = new TextElement(TextElementType.TableCell);
			if(alignments[i] != null)
				cell.mAttributes.put(ALIGN, alignments[i]);
			if(i < cells.size() && !isBlank(cells.get(i)))
				cell.mChildren.addAll(context.parseInline(cells.get(i).trim(), depth + 1));
			row.mChildren.add(cell);
		}
		return row;
	}

	/** @return True if the last line is the line of a paragraph, which is not blank. */
	private static boolean endsWithParagraph(List<String> textLines) {
		return !textLines.isEmpty() && !isBlank(textLines.get(textLines.size() - 1));
	}

	/** @return The line with each tab of its indentation replaced by the spaces up to the next multiple of 4 columns. */
	private static String expandIndentation(String line) {
		if(line.indexOf('\t') < 0)
			return line;
		final StringBuilder expanded = new StringBuilder(line.length() + 8);
		int i = 0;
		for(; i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t'); ++i) {
			if(line.charAt(i) == ' ')
				expanded.append(' ');
			else {
				do
					expanded.append(' ');
				while(expanded.length() % 4 != 0);
			}
		}
		return expanded.append(line, i, line.length()).toString();
	}

	/** The marker at the start of the first line of an item of a list: "* ", "- ", "+ ", "1. " or "1) ". */
	private static final class ListMarker {

		/** The bullet character, or the "." or ")" after the number. */
		final char kind;

		/** The number of an item of an ordered list, else -1. */
		final long start;

		/** The column of the text of the item: the lines which continue the item are indented as far. */
		final int contentOffset;

		/** The text of the item on the line of the marker. */
		final String content;

		private ListMarker(char kind, long start, int contentOffset, String content) {
			this.kind = kind;
			this.start = start;
			this.contentOffset = contentOffset;
			this.content = content;
		}

		/** @param line A line whose indentation has no tab, see {@link MarkdownParser#expandIndentation(String)}. */
		static ListMarker parse(String line) {
			final int indentation = indentation(line);
			if(indentation < 0 || indentation >= line.length())
				return null;
			int i = indentation;
			final char c = line.charAt(i);
			final char kind;
			long start = -1;
			if(c == '*' || c == '-' || c == '+') {
				kind = c;
				++i;
			} else {
				while(i < line.length() && i - indentation < 9 && line.charAt(i) >= '0' && line.charAt(i) <= '9')
					++i;
				if(i == indentation || i >= line.length() || (line.charAt(i) != '.' && line.charAt(i) != ')'))
					return null;
				start = Long.parseLong(line.substring(indentation, i));
				kind = line.charAt(i);
				++i;
			}
			if(i < line.length() && line.charAt(i) != ' ' && line.charAt(i) != '\t')
				return null;

			int text = i;
			while(text < line.length() && line.charAt(text) == ' ')
				++text;
			// After a tab, or more than 4 spaces (the item starts with indented code), the text starts after one blank.
			if(text >= line.length() || line.charAt(i) == '\t' || text - i > 4)
				return new ListMarker(kind, start, i + 1, line.substring(Math.min(i + 1, line.length())));
			return new ListMarker(kind, start, text, line.substring(text));
		}

		/** @return True if this item continues the list which starts with the other one: the same bullet, or "." or ")". */
		boolean isSameKind(ListMarker other) {
			return kind == other.kind;
		}

		/** As in CommonMark: so that "In\n1986. we" stays a paragraph, only an item which is not empty, and is a bullet or "1", can. */
		boolean canInterruptParagraph() {
			return !isBlank(content) && (start < 0 || start == 1);
		}
	}

	private static TextElement heading(int level, String content, int depth, Context context) {
		final TextElement heading = new TextElement(TextElementType.Heading);
		heading.mAttributes.put(LEVEL, Integer.toString(level));
		if(!content.isEmpty())
			heading.mChildren.addAll(context.parseInline(content, depth));
		return heading;
	}

	/** @return The number of spaces at the start of the line, if it is at most 3, else -1. */
	private static int indentation(String line) {
		int i = 0;
		while(i < line.length() && line.charAt(i) == ' ')
			++i;
		return i <= 3 ? i : -1;
	}

	/** @return The level of the heading which the line is, as "## Heading", or 0 if it is none. */
	private static int atxHeadingLevel(String line) {
		final int start = indentation(line);
		if(start < 0)
			return 0;
		int i = start;
		while(i < line.length() && line.charAt(i) == '#')
			++i;
		final int level = i - start;
		if(level < 1 || level > 6)
			return 0;
		return i == line.length() || line.charAt(i) == ' ' || line.charAt(i) == '\t' ? level : 0;
	}

	/** @return The text of a heading "## Heading ##": without the "#" around it, and without the spaces around it. */
	private static String atxHeadingContent(String line, int level) {
		String content = line.substring(line.indexOf('#') + level).trim();
		int end = content.length();
		while(end > 0 && content.charAt(end - 1) == '#')
			--end;
		// The closing "#" must follow a space: in "# C#" it is part of the text.
		if(end == 0 || content.charAt(end - 1) == ' ' || content.charAt(end - 1) == '\t')
			content = content.substring(0, end).trim();
		return content;
	}

	/** @return 1 if the line underlines a heading with "===", 2 with "---", else 0. At least 3 characters are needed. */
	private static int setextUnderlineLevel(String line) {
		final int start = indentation(line);
		if(start < 0)
			return 0;
		final String underline = line.trim();
		if(underline.length() < 3)
			return 0;
		final char c = underline.charAt(0);
		if((c != '=' && c != '-') || !isRepeated(underline, c))
			return 0;
		return c == '=' ? 1 : 2;
	}

	/** @return True if the line is a horizontal rule: three or more "-", "*" or "_", maybe separated by spaces. */
	private static boolean isRule(String line) {
		if(indentation(line) < 0)
			return false;
		final String rule = line.trim();
		if(rule.isEmpty())
			return false;
		final char c = rule.charAt(0);
		if(c != '-' && c != '*' && c != '_')
			return false;
		int count = 0;
		for(int i = 0; i < rule.length(); ++i) {
			final char d = rule.charAt(i);
			if(d == c)
				++count;
			else if(d != ' ' && d != '\t')
				return false;
		}
		return count >= 3;
	}

	private static TextElement codeBlock(String code) {
		final TextElement block = new TextElement(TextElementType.Code);
		block.mChildren.add(text(code));
		return block;
	}

	private static TextElement text(String content) {
		final TextElement text = new TextElement(TextElementType.PlainText);
		text.mContent = content;
		return text;
	}

	/** @return The index after the "&gt;" which starts a quoted line, after up to 3 spaces, or -1. */
	private static int quoteMarkerEnd(String line) {
		int i = 0;
		while(i < 3 && i < line.length() && line.charAt(i) == ' ')
			++i;
		return i < line.length() && line.charAt(i) == '>' ? i + 1 : -1;
	}

	private static boolean isIndentedCode(String line) {
		return (line.startsWith("    ") || line.startsWith("\t")) && !isBlank(line);
	}

	private static String removeIndentation(String line) {
		if(line.startsWith("\t"))
			return line.substring(1);
		return line.startsWith("    ") ? line.substring(4) : line.trim();
	}

	private static boolean isBlank(String line) {
		return line.trim().isEmpty();
	}

	private static boolean isRepeated(String s, char c) {
		for(int i = 0; i < s.length(); ++i) {
			if(s.charAt(i) != c)
				return false;
		}
		return true;
	}

	/**
	 * Parses the inline elements of a text: emphasis, code, links and images. Everything which the parser needs to know
	 * about the text as a whole is computed once, in linear time, by the constructor: which characters are escaped,
	 * where code spans end, which brackets match and where the closing delimiters of emphasis are.
	 */
	private static final class InlineParser {

		private final String s;

		private final int n;

		/** True for a character which is escaped by the backslash before it. */
		private final boolean[] escaped;

		/** For the first backtick of a code span: the index of the first backtick of its closing run, else -1. */
		private final int[] codeSpanClose;

		/** True for a character which is inside a code span, its backticks included. */
		private final boolean[] inCodeSpan;

		/** For a "[": the index of its matching "]", else -1. */
		private final int[] bracketClose;

		/**
		 * For each index i: the index of the first ")" which is not escaped, at or after i, else n. A link whose destination starts at i
		 * needs one before the limit of its length: without it, parseLink() fails at once instead of reading up to the limit, which a
		 * text of many "[a](" would make it do for each of them.
		 */
		private final int[] nextCloseParenthesis;

		/**
		 * How many more characters parseLink() may read for the destinations and titles of links, for all links of the text together. A
		 * link reads at most {@link MarkdownParser#MAX_URI_LENGTH} characters, and a text can make it fail after reading them for each
		 * of its "[", as "[a](" repeated with a ")" every 2000 characters: the budget keeps the time linear in the length of the text.
		 * The links of a normal text read their own characters, far less than the budget. Once it is spent, a link is shown as text.
		 */
		private long linkReadBudget;

		/**
		 * For each kind of closing delimiter of emphasis ("*", "**", "_", "__") and each index i: the start of the first
		 * run of the delimiter character, starting at or after i, which can close that kind, else -1.
		 */
		private final int[][] nextCloser = new int[KINDS][];

		/** For the start of a run of delimiter characters ("*" or "_"): the index after the run. */
		private final int[] runEnd;

		private final Context context;

		InlineParser(String text, Context context) {
			this.context = context;
			s = text;
			n = s.length();
			escaped = new boolean[n];
			codeSpanClose = new int[n];
			inCodeSpan = new boolean[n];
			bracketClose = new int[n];
			runEnd = new int[n];
			Arrays.fill(codeSpanClose, -1);
			Arrays.fill(bracketClose, -1);
			findEscapesAndCodeSpans();
			linkReadBudget = 4L * n + 4L * MAX_URI_LENGTH;
			nextCloseParenthesis = new int[n + 1];
			nextCloseParenthesis[n] = n;
			for(int i = n - 1; i >= 0; --i)
				nextCloseParenthesis[i] = s.charAt(i) == ')' && !escaped[i] ? i : nextCloseParenthesis[i + 1];
			matchBrackets();
			findClosers();
		}

		private void findEscapesAndCodeSpans() {
			// The starts of the runs of backticks, by length of the run, to find the closing run of a code span quickly.
			final HashMap<Integer, List<Integer>> runsByLength = new HashMap<Integer, List<Integer>>();
			for(int i = 0; i < n; ) {
				final int end = backtickRunEnd(i, n);
				if(end > i) {
					List<Integer> runs = runsByLength.get(end - i);
					if(runs == null)
						runsByLength.put(end - i, runs = new ArrayList<Integer>());
					runs.add(i);
					i = end;
				} else
					++i;
			}

			// Backslash escapes, except inside code spans, where a backslash is text.
			for(int i = 0; i < n; ) {
				final char c = s.charAt(i);
				if(c == '\\' && i + 1 < n && isEscapable(s.charAt(i + 1))) {
					escaped[i + 1] = true;
					i += 2;
				} else if(c == '`') {
					// After an escaped backtick, the run is shorter than the one which was indexed: it is counted from i.
					final int length = backtickRunEnd(i, n) - i;
					final int close = nextRun(runsByLength.get(length), i);
					if(close >= 0) {
						codeSpanClose[i] = close;
						Arrays.fill(inCodeSpan, i, close + length, true);
						i = close + length;
					} else
						i += length;
				} else
					++i;
			}
		}

		/** @return The end of the run of backticks which starts at i, bounded by end: i if there is no backtick at i. */
		private int backtickRunEnd(int i, int end) {
			int j = i;
			while(j < end && s.charAt(j) == '`')
				++j;
			return j;
		}

		/** @return The first start in the sorted list which is greater than i, else -1. */
		private static int nextRun(List<Integer> starts, int i) {
			if(starts == null)
				return -1;
			int index = Collections.binarySearch(starts, i + 1);
			if(index < 0)
				index = -index - 1;
			return index < starts.size() ? starts.get(index) : -1;
		}

		private void matchBrackets() {
			final int[] open = new int[n];
			int top = 0;
			for(int i = 0; i < n; ++i) {
				if(escaped[i] || inCodeSpan[i])
					continue;
				final char c = s.charAt(i);
				if(c == '[')
					open[top++] = i;
				else if(c == ']' && top > 0)
					bracketClose[open[--top]] = i;
			}
		}

		/** Number of kinds of closing delimiters, see {@link #kind(char, int)}. */
		private static final int KINDS = 5;

		/** Kind of closing delimiter: 0 = "*", 1 = "**", 2 = "_", 3 = "__", 4 = "~~". */
		private static int kind(char c, int length) {
			if(c == '~')
				return 4;
			return (c == '*' ? 0 : 2) + (length == 2 ? 1 : 0);
		}

		private void findClosers() {
			for(int k = 0; k < KINDS; ++k) {
				nextCloser[k] = new int[n + 1];
				nextCloser[k][n] = -1;
			}
			// Runs from the end, so that each index gets the first closer after it.
			int i = n;
			final int[] next = { -1, -1, -1, -1, -1 };
			while(i > 0) {
				final int end = i;
				final char c = s.charAt(end - 1);
				int start = end - 1;
				if(isDelimiter(start)) {
					while(start > 0 && s.charAt(start - 1) == c && isDelimiter(start - 1))
						--start;
					runEnd[start] = end;
					final int length = end - start;
					// An index inside the run gets the closers after the run: the run starts before it.
					for(int j = end - 1; j > start; --j) {
						for(int k = 0; k < KINDS; ++k)
							nextCloser[k][j] = next[k];
					}
					// Right-flanking: not after a blank. An "_" closer must not be followed by a letter or digit.
					final boolean canClose = start > 0 && !Character.isWhitespace(s.charAt(start - 1))
						&& (c != '_' || end >= n || !Character.isLetterOrDigit(s.charAt(end)));
					if(canClose && c == '~') {
						// Only a run of exactly 2 is strikethrough.
						if(length == 2)
							next[kind(c, 2)] = start;
					} else if(canClose) {
						// A run of exactly 2 only closes strong emphasis: "*a **b** c*" is emphasis around strong.
						if(length != 2)
							next[kind(c, 1)] = start;
						if(length >= 2)
							next[kind(c, 2)] = start;
					}
				}
				for(int k = 0; k < KINDS; ++k)
					nextCloser[k][start] = next[k];
				i = start;
			}
		}

		private boolean isDelimiter(int i) {
			final char c = s.charAt(i);
			return (c == '*' || c == '_' || c == '~') && !escaped[i] && !inCodeSpan[i];
		}

		List<TextElement> parse(int depth) {
			return parse(0, n, depth, false);
		}

		/** Parses s[start, end). */
		private List<TextElement> parse(int start, int end, int depth, boolean inLink) {
			final List<TextElement> result = new ArrayList<TextElement>();
			final StringBuilder text = new StringBuilder();
			if(depth >= MAX_DEPTH) {
				result.add(text(s.substring(start, end)));
				return result;
			}

			int i = start;
			while(i < end) {
				final char c = s.charAt(i);

				if(c == '\\' && i + 1 < end && escaped[i + 1]) {
					text.append(s.charAt(i + 1));
					i += 2;
					continue;
				}

				// A line break, which the line break after it shows.
				if(c == '\\' && i + 1 < end && s.charAt(i + 1) == '\n' && !inCodeSpan[i]) {
					++i;
					continue;
				}

				if(c == '&' && !inCodeSpan[i]) {
					final int after = decodeEntity(text, i, end);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				if(c == '`') {
					final int runEnd = backtickRunEnd(i, end);
					final int close = codeSpanClose[i];
					if(close >= 0 && close + (runEnd - i) <= end) {
						flush(result, text);
						final TextElement code = new TextElement(TextElementType.InlineCode);
						code.mChildren.add(text(codeSpanContent(s.substring(runEnd, close))));
						result.add(code);
						i = close + (runEnd - i);
					} else {
						text.append(s, i, runEnd);
						i = runEnd;
					}
					continue;
				}

				// An image may be in the text of a link, as [![alt](image)](target).
				if(c == '!' && i + 1 < end && s.charAt(i + 1) == '[' && !escaped[i + 1] && !inCodeSpan[i + 1]) {
					int after = parseLink(result, text, i + 1, end, depth, true);
					if(after < 0)
						after = parseReference(result, text, i + 1, end, depth, true);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				if(!inLink && c == '[' && i + 1 < end && s.charAt(i + 1) == '^' && context != null && !context.footnotes.isEmpty()) {
					final int close = bracketClose[i];
					if(close > i + 2 && close < end && close - i - 2 <= MAX_LABEL_LENGTH) {
						final TextElement reference = context.footnoteReference(s.substring(i + 2, close));
						if(reference != null) {
							flush(result, text);
							result.add(reference);
							i = close + 1;
							continue;
						}
					}
				}

				if(!inLink && c == '[' && !escaped[i] && !inCodeSpan[i]) {
					int after = parseLink(result, text, i, end, depth, false);
					if(after < 0)
						after = parseReference(result, text, i, end, depth, false);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				if(!inLink && c == '<') {
					final int after = parseAutolink(result, text, i, end);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				if((c == '*' || c == '_' || c == '~') && !escaped[i] && !inCodeSpan[i]) {
					i = parseEmphasis(result, text, i, end, depth, inLink);
					continue;
				}

				if(!inLink && (c == 'h' || c == 'H' || c == 'w' || c == 'W')) {
					final int after = parseWebAddress(result, text, i, end);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				if(!inLink && (c == 'C' || c == 'S' || c == 'U' || c == 'K')) {
					final int after = parseKey(result, text, i, end);
					if(after >= 0) {
						i = after;
						continue;
					}
				}

				text.append(c);
				++i;
			}

			flush(result, text);
			return result;
		}

		/** @return The index after the emphasis, or after the delimiters if they are text. */
		private int parseEmphasis(List<TextElement> result, StringBuilder text, int i, int end, int depth, boolean inLink) {
			final char c = s.charAt(i);
			int run = i;
			while(run < end && s.charAt(run) == c && isDelimiter(run))
				++run;
			final int length = run - i;

			// Left-flanking: followed by a non-blank. An "_" opener must not follow a letter or digit.
			final boolean canOpen = run < end && !Character.isWhitespace(s.charAt(run))
				&& (c != '_' || i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)));

			if(canOpen && c == '~') {
				final int closerStart = length == 2 ? nextCloser[kind(c, 2)][run] : -1;
				if(closerStart > run && closerStart + 2 <= end) {
					flush(result, text);
					final TextElement element = new TextElement(TextElementType.Strikethrough);
					element.mChildren.addAll(parse(run, closerStart, depth + 1, inLink));
					result.add(element);
					return closerStart + 2;
				}
			} else if(canOpen) {
				for(int delimiter = Math.min(length, 2); delimiter >= 1; --delimiter) {
					final int closerStart = nextCloser[kind(c, delimiter)][i + delimiter];
					if(closerStart < 0 || closerStart >= end)
						continue;
					// The outer element takes the end of the closing run, an inner one the rest.
					final int closer = Math.min(runEnd[closerStart], end) - delimiter;
					if(closer < closerStart || closer <= i + delimiter)
						continue;

					flush(result, text);
					final TextElement element = new TextElement(delimiter == 2 ? TextElementType.Bold : TextElementType.Italic);
					element.mChildren.addAll(parse(i + delimiter, closer, depth + 1, inLink));
					result.add(element);
					return closer + delimiter;
				}
			}

			text.append(s, i, run);
			return run;
		}

		/**
		 * Parses {@code [text](URI)}, or {@code ![alt](URI)} if image is true, starting at the "[".
		 * @return The index after the link, or -1 if there is no link there.
		 */
		private int parseLink(List<TextElement> result, StringBuilder text, int open, int end, int depth, boolean image) {
			final int close = bracketClose[open];
			if(close < 0 || close + 1 >= end || s.charAt(close + 1) != '(')
				return -1;

			// Destination: <...> or text without blanks, with balanced parentheses. Then an optional title.
			final int destinationOpen = close + 2;
			int i = destinationOpen;
			final int limit = Math.min(end, i + MAX_URI_LENGTH + 2);
			// The link ends with a ")" before the limit: without one, it is not a link.
			if(nextCloseParenthesis[i] >= limit || linkReadBudget <= 0)
				return -1;
			try {
				while(i < limit && s.charAt(i) == ' ')
					++i;
				// The destination is s[destinationStart, destinationEnd), it is unescaped only once the link is complete.
				final int destinationStart;
				final int destinationEnd;
				if(i < limit && s.charAt(i) == '<') {
					destinationStart = ++i;
					while(i < limit && s.charAt(i) != '>' && s.charAt(i) != '\n' && s.charAt(i) != '<')
						i = nextUnescaped(i);
					if(i >= limit || s.charAt(i) != '>')
						return -1;
					destinationEnd = i++;
				} else {
					destinationStart = i;
					int parentheses = 0;
					while(i < limit && !Character.isWhitespace(s.charAt(i))) {
						final char c = s.charAt(i);
						if(c == '(' && !escaped[i])
							++parentheses;
						else if(c == ')' && !escaped[i] && parentheses-- == 0)
							break;
						i = nextUnescaped(i);
					}
					destinationEnd = Math.min(i, limit);
				}
				final int afterDestination = i;
				while(i < limit && Character.isWhitespace(s.charAt(i)))
					++i;
				String title = null;
				if(i > afterDestination && i < limit && (s.charAt(i) == '"' || s.charAt(i) == '\'' || s.charAt(i) == '(')) {
					final char quote = s.charAt(i) == '(' ? ')' : s.charAt(i);
					final int titleStart = i + 1;
					for(++i; i < limit && !(s.charAt(i) == quote && !escaped[i]); ++i) { }
					if(i >= limit)
						return -1;
					title = unescape(titleStart, i);
					++i;
					while(i < limit && Character.isWhitespace(s.charAt(i)))
						++i;
				}
				if(i >= limit || s.charAt(i) != ')')
					return -1;

				final StringBuilder destination = new StringBuilder(destinationEnd - destinationStart);
				for(int d = destinationStart; d < destinationEnd; )
					d = appendUnescaped(destination, d);
				final String uri = destination.toString();
				if(!isLinkable(uri))
					return -1;

				addLink(result, text, open, close, uri, title, depth, image);
				return i + 1;
			} finally {
				linkReadBudget -= Math.min(i, n) - destinationOpen;
			}
		}

		/**
		 * Parses a reference to a link, {@code [text][label]}, {@code [label][]} or {@code [label]}, or to an image if image is true,
		 * starting at the "[". The label must be defined, with a URI which may be linked: see {@link MarkdownParser#parseDefinition(String,
		 * Context)}.
		 * @return The index after the reference, or -1 if there is none there.
		 */
		private int parseReference(List<TextElement> result, StringBuilder text, int open, int end, int depth, boolean image) {
			if(context == null || context.references.isEmpty())
				return -1;
			final int close = bracketClose[open];
			if(close < 0 || close >= end)
				return -1;
			int labelStart = open + 1;
			int labelEnd = close;
			int after = close + 1;
			if(close + 1 < end && s.charAt(close + 1) == '[' && bracketClose[close + 1] >= 0 && bracketClose[close + 1] < end) {
				if(bracketClose[close + 1] > close + 2) {
					labelStart = close + 2;
					labelEnd = bracketClose[close + 1];
				}
				after = bracketClose[close + 1] + 1;
			}
			if(labelEnd - labelStart > MAX_LABEL_LENGTH || s.charAt(labelStart) == '^')
				return -1;
			final String[] reference = context.reference(s.substring(labelStart, labelEnd));
			if(reference == null || !isLinkable(reference[0]))
				return -1;

			addLink(result, text, open, close, reference[0], reference[1], depth, image);
			return after;
		}

		/** Adds the link, or image, whose text is s[open + 1, close). */
		private void addLink(List<TextElement> result, StringBuilder text, int open, int close, String uri, String title, int depth,
				boolean image) {
			flush(result, text);
			final TextElement link = new TextElement(image ? TextElementType.Image : TextElementType.Link);
			link.mAttributes.put(URI, uri);
			if(title != null && !title.isEmpty())
				link.mAttributes.put(TITLE, title);
			if(image) {
				link.mAttributes.put(ALT, unescape(open + 1, close));
			} else
				link.mChildren.addAll(parse(open + 1, close, depth + 1, true));
			result.add(link);
		}

		/** @return s[start, end) with the backslash of each escaped character removed and its entities decoded. */
		private String unescape(int start, int end) {
			final StringBuilder unescaped = new StringBuilder(end - start);
			for(int i = start; i < end; ) {
				final int after = s.charAt(i) == '&' ? decodeEntity(unescaped, i, end) : -1;
				i = after >= 0 ? after : appendUnescaped(unescaped, i);
			}
			return unescaped.toString();
		}

		/** Parses {@code <URI>}. @return The index after the "&gt;", or -1 if it is not a link which may be shown. */
		private int parseAutolink(List<TextElement> result, StringBuilder text, int open, int end) {
			final int limit = Math.min(end, open + 1 + MAX_URI_LENGTH + 1);
			int i = open + 1;
			while(i < limit && s.charAt(i) != '>' && s.charAt(i) != '<' && !Character.isWhitespace(s.charAt(i)))
				++i;
			if(i >= limit || s.charAt(i) != '>')
				return -1;
			final String uri = s.substring(open + 1, i);
			if(!isLinkable(uri))
				return -1;

			flush(result, text);
			result.add(link(uri));
			return i + 1;
		}

		/** Parses a Freenet key written as text. @return The index after it, or -1 if there is none at i. */
		private int parseKey(List<TextElement> result, StringBuilder text, int i, int end) {
			if(i + 4 >= end || s.charAt(i + 1) != (s.charAt(i) == 'C' ? 'H' : 'S') || s.charAt(i + 2) != 'K' || s.charAt(i + 3) != '@')
				return -1;
			if(i > 0 && Character.isLetterOrDigit(s.charAt(i - 1)))
				return -1;
			final Matcher key = KEY.matcher(s);
			key.region(i, end);
			if(!key.lookingAt())
				return -1;
			int keyEnd = key.end();
			// A dot or comma at the end ends the sentence, it is not part of the key.
			while(keyEnd > i + 4 && (s.charAt(keyEnd - 1) == '.' || s.charAt(keyEnd - 1) == ','))
				--keyEnd;

			flush(result, text);
			result.add(link(s.substring(i, keyEnd)));
			return keyEnd;
		}

		/**
		 * Parses a web address written as text, as the extended autolinks of GFM: "http://", "https://" or "www.", after a blank, "(",
		 * or a delimiter of emphasis, then a domain with a dot, then anything up to a blank or a "&lt;". The punctuation at the end,
		 * and a ")" which does not close a "(" of the address, are not part of it.
		 * @return The index after it, or -1 if there is none at i.
		 */
		private int parseWebAddress(List<TextElement> result, StringBuilder text, int i, int end) {
			if(i > 0 && !Character.isWhitespace(s.charAt(i - 1)) && "(*_~".indexOf(s.charAt(i - 1)) < 0)
				return -1;
			final boolean www = regionMatchesIgnoreCase(i, end, "www.");
			final int domainStart;
			if(www)
				domainStart = i + 4;
			else if(regionMatchesIgnoreCase(i, end, "http://"))
				domainStart = i + 7;
			else if(regionMatchesIgnoreCase(i, end, "https://"))
				domainStart = i + 8;
			else
				return -1;

			final int limit = Math.min(end, i + MAX_URI_LENGTH);
			int domainEnd = domainStart;
			while(domainEnd < limit && (Character.isLetterOrDigit(s.charAt(domainEnd)) || "-_.".indexOf(s.charAt(domainEnd)) >= 0))
				++domainEnd;
			int addressEnd = domainEnd;
			// The dots at the end of the domain may end the sentence.
			while(domainEnd > domainStart && s.charAt(domainEnd - 1) == '.')
				--domainEnd;
			if(domainEnd == domainStart || s.charAt(domainStart) == '.' || s.substring(domainStart, domainEnd).indexOf('.') < 0)
				return -1;

			while(addressEnd < limit && !Character.isWhitespace(s.charAt(addressEnd)) && s.charAt(addressEnd) != '<'
					&& !inCodeSpan[addressEnd])
				++addressEnd;
			if(addressEnd < end && addressEnd == limit)
				return -1; // Too long
			// Without the punctuation at the end, which ends the sentence, nor an unbalanced ")".
			int open = count(i, addressEnd, '(');
			int close = count(i, addressEnd, ')');
			while(addressEnd > domainEnd) {
				final char last = s.charAt(addressEnd - 1);
				if("?!.,:*_~'\"".indexOf(last) >= 0)
					--addressEnd;
				else if(last == ')' && close > open) {
					--addressEnd;
					--close;
				} else
					break;
			}
			final String address = s.substring(i, addressEnd);
			final String uri = www ? "http://" + address : address;
			if(!isLinkable(uri))
				return -1;

			flush(result, text);
			final TextElement link = link(uri);
			if(www)
				link.mChildren.add(text(address));
			result.add(link);
			return addressEnd;
		}

		private boolean regionMatchesIgnoreCase(int i, int end, String prefix) {
			return end - i >= prefix.length() && s.regionMatches(true, i, prefix, 0, prefix.length());
		}

		private int count(int start, int end, char c) {
			int count = 0;
			for(int i = start; i < end; ++i) {
				if(s.charAt(i) == c)
					++count;
			}
			return count;
		}

		/**
		 * Decodes the HTML entity at i, "&amp;name;", "&amp;#123;" or "&amp;#x7B;", and appends its character. A numeric entity of no
		 * valid character, or of a control character, is U+FFFD, as in CommonMark.
		 * @return The index after the entity, or -1 if there is none at i: the "&amp;" is text.
		 */
		private int decodeEntity(StringBuilder to, int i, int end) {
			int j = i + 1;
			if(j < end && s.charAt(j) == '#') {
				++j;
				final boolean hex = j < end && (s.charAt(j) == 'x' || s.charAt(j) == 'X');
				if(hex)
					++j;
				final int digits = j;
				while(j < end && j - digits < (hex ? 6 : 7) && Character.digit(s.charAt(j), hex ? 16 : 10) >= 0 && s.charAt(j) < 128)
					++j;
				if(j == digits || j >= end || s.charAt(j) != ';')
					return -1;
				final int codePoint = Integer.parseInt(s.substring(digits, j), hex ? 16 : 10);
				if(codePoint == 0 || codePoint > Character.MAX_CODE_POINT || (codePoint >= 0xD800 && codePoint <= 0xDFFF)
						|| Character.isISOControl(codePoint))
					to.append('\uFFFD');
				else
					to.appendCodePoint(codePoint);
				return j + 1;
			}

			while(j < end && j - i <= 32 && ((s.charAt(j) >= 'a' && s.charAt(j) <= 'z') || (s.charAt(j) >= 'A' && s.charAt(j) <= 'Z')
					|| (j > i + 1 && s.charAt(j) >= '0' && s.charAt(j) <= '9')))
				++j;
			if(j == i + 1 || j >= end || s.charAt(j) != ';')
				return -1;
			final Character character = HTMLEntities.decodeMap.get(s.substring(i + 1, j));
			if(character == null)
				return -1;
			to.append(character.charValue());
			return j + 1;
		}

		/** Appends the character at i, or the one which it escapes. @return The index of the next character. */
		/** @return The index after the character at i, and after the character which it escapes if it is a backslash which escapes one. */
		private int nextUnescaped(int i) {
			return s.charAt(i) == '\\' && i + 1 < n && escaped[i + 1] ? i + 2 : i + 1;
		}

		private int appendUnescaped(StringBuilder to, int i) {
			if(s.charAt(i) == '\\' && i + 1 < n && escaped[i + 1]) {
				to.append(s.charAt(i + 1));
				return i + 2;
			}
			to.append(s.charAt(i));
			return i + 1;
		}

		private static TextElement link(String uri) {
			final TextElement link = new TextElement(TextElementType.Link);
			link.mAttributes.put(URI, uri);
			return link;
		}

		/** As CommonMark: one space at both ends is removed, so that "`` `a` ``" is "`a`". */
		private static String codeSpanContent(String content) {
			if(content.length() >= 2 && content.charAt(0) == ' ' && content.charAt(content.length() - 1) == ' '
					&& !isBlank(content))
				return content.substring(1, content.length() - 1);
			return content;
		}

		private static void flush(List<TextElement> result, StringBuilder text) {
			if(text.length() > 0) {
				result.add(text(text.toString()));
				text.setLength(0);
			}
		}

		private static boolean isEscapable(char c) {
			return c < 128 && "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".indexOf(c) >= 0;
		}
	}
}
