package plugins.Freetalk;

import static org.junit.Assert.*;

import org.junit.Test;

import plugins.Freetalk.Quoting.TextElement;
import plugins.Freetalk.Quoting.TextElementType;

/** Tests class {@link Quoting}. */
public final class QuotingTest {

	private static final String AUTHOR = "nick@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk.freetalk";

	private static final String MESSAGE_ID = "2a3a8e7e-9e53-4978-a8fd-17b2d92d949c@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk";

	/** The form of {@link Quoting#getFullQuote(Message)}. */
	@Test public void testGetFullQuote() {
		assertEquals(
			"> **" + AUTHOR + "** wrote (message " + MESSAGE_ID + "):\n" +
			"> First line\n" +
			">\n" +
			"> Third line\n" +
			"\n",
			Quoting.getFullQuote(AUTHOR, MESSAGE_ID, "First line\r\n\nThird line\n\n"));
	}

	/** The quote is parsed back with its author and message ID, and the reply after it is not quoted. */
	@Test public void testGetFullQuoteIsParsed() {
		final TextElement root = Quoting.parseText(Quoting.getFullQuote(AUTHOR, MESSAGE_ID, "Quoted *text*") + "Reply");

		assertEquals(2, root.mChildren.size());
		final TextElement quote = root.mChildren.get(0);
		assertEquals(TextElementType.Quote, quote.mType);
		assertEquals(AUTHOR, quote.mAttributes.get(MarkdownParser.AUTHOR));
		assertEquals(MESSAGE_ID, quote.mAttributes.get(MarkdownParser.MESSAGE));
		assertEquals("Quoted text", quote.getContentText());
		assertEquals(TextElementType.Italic, quote.mChildren.get(1).mType);

		assertEquals(TextElementType.PlainText, root.mChildren.get(1).mType);
		assertEquals("Reply", root.mChildren.get(1).getContentText());
	}

	/** Quoting a reply which quotes another message nests the quotes, each with its author. */
	@Test public void testQuoteOfAQuote() {
		final String reply = Quoting.getFullQuote("a@A.freetalk", "m1", "Original") + "Answer";
		final TextElement root = Quoting.parseText(Quoting.getFullQuote("b@B.freetalk", "m2", reply));

		final TextElement outer = root.mChildren.get(0);
		assertEquals("b@B.freetalk", outer.mAttributes.get(MarkdownParser.AUTHOR));
		assertEquals("m2", outer.mAttributes.get(MarkdownParser.MESSAGE));

		final TextElement inner = outer.mChildren.get(0);
		assertEquals(TextElementType.Quote, inner.mType);
		assertEquals("a@A.freetalk", inner.mAttributes.get(MarkdownParser.AUTHOR));
		assertEquals("m1", inner.mAttributes.get(MarkdownParser.MESSAGE));
		assertEquals("Original", inner.getContentText());
		assertEquals("Answer", outer.mChildren.get(1).getContentText());
	}
}
