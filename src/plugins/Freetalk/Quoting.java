package plugins.Freetalk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * The text of messages: its tree of {@link TextElement}s, which {@link MarkdownParser} parses from the Markdown in
 * which messages are written, and the quotes of messages.
 */
public class Quoting {

	public static enum TextElementType {
		PlainText,
		Quote,
		Bold,
		Italic,
		/** Struck-through text: {@code ~~text~~}. */
		Strikethrough,
		/** A block of code: shown as a block, in a monospaced font. */
		Code,
		/** Code within a line of text. */
		InlineCode,
		Link,
		Image,
		/** A heading, whose level is in the attribute {@link MarkdownParser#LEVEL}. */
		Heading,
		/** A horizontal rule, without children. */
		Rule,
		/** A list, whose children are {@link #ListItem}s. Ordered if it has the attribute {@link MarkdownParser#START}. */
		List,
		/** An item of a list, whose children are blocks. A task if it has the attribute {@link MarkdownParser#CHECKED}. */
		ListItem,
		/** A table, whose children are {@link #TableRow}s, the first one its header. */
		Table,
		/** A row of a table, whose children are {@link #TableCell}s. The header if it has the attribute {@link MarkdownParser#HEADER}. */
		TableRow,
		/** A cell of a table, whose children are inline elements. Aligned if it has the attribute {@link MarkdownParser#ALIGN}. */
		TableCell,
		/** A reference to a footnote, without children: see {@link MarkdownParser#NUMBER} and {@link MarkdownParser#REFERENCE}. */
		FootnoteReference,
		/** The footnotes of the text, at its end: their children are {@link #Footnote}s. */
		Footnotes,
		/** A footnote, whose children are blocks, numbered by {@link MarkdownParser#NUMBER}. */
		Footnote;
	}

	public final static class TextElement {
		public final TextElementType mType;
		public final HashMap<String, String> mAttributes;
		public String mContent;

		public final List<TextElement> mChildren;

		public TextElement(TextElementType myType, HashMap<String, String> attributes) {
			mType = myType;
			mAttributes = attributes;
			mContent = "";
			mChildren = new ArrayList<TextElement>();
		}

		public TextElement(TextElementType myType) {
			this(myType, new HashMap<String,String>(2));
		}

		public String getContentText() {
			// own content + that of our children
			final StringBuilder result = new StringBuilder();
			result.append(mContent);

			for(final TextElement t : mChildren)
				result.append(t.getContentText());

			return result.toString();
		}
	}

	/**
	 * @return The text of the message as a quote for a reply, ending with a blank line: see
	 *     {@link #getFullQuote(String, String, String)}.
	 */
	public static String getFullQuote(Message message) {
		return getFullQuote(message.getAuthor().getFreetalkAddress(), message.getID(), message.getText());
	}

	/**
	 * @return The text as a Markdown quote: the header of {@link MarkdownParser#quoteHeader(String, String)}, then the
	 *     lines of the text, each with "&gt; " in front, then a blank line, so that the reply does not continue the quote
	 *     in Markdown renderers which have "lazy" continuation lines.
	 */
	public static String getFullQuote(String authorAddress, String messageID, String text) {
		final StringBuilder quote = new StringBuilder();
		quote.append("> ").append(MarkdownParser.quoteHeader(authorAddress, messageID)).append('\n');

		final String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
		int end = lines.length;
		while(end > 0 && lines[end - 1].trim().isEmpty())
			--end;
		for(int i = 0; i < end; ++i) {
			quote.append(lines[i].isEmpty() ? ">" : "> " + lines[i]).append('\n');
		}

		return quote.append('\n').toString();
	}

	/** @see MarkdownParser#parse(String) */
	public static final TextElement parseText(String text) {
		return MarkdownParser.parse(text);
	}

	public static final TextElement parseText(Message message) {
		return parseText(message.getText());
	}
}
