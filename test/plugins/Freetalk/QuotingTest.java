package plugins.Freetalk;

import static org.junit.Assert.*;

import org.junit.Test;

import plugins.Freetalk.Quoting.TextElement;
import plugins.Freetalk.Quoting.TextElementType;

/** Tests class {@link Quoting}. */
public final class QuotingTest {

	/** A quote typed by hand, without "message" attribute and without line break after the tag. */
	@Test public void testQuoteWithOnlyAuthor() {
		final TextElement root = Quoting.parseText("[quote author=\"x\"]quoted[/quote]after");

		assertEquals(2, root.mChildren.size());

		final TextElement quote = root.mChildren.get(0);
		assertEquals(TextElementType.Quote, quote.mType);
		assertEquals("x", quote.mAttributes.get("author"));
		assertEquals("quoted", quote.getContentText());

		final TextElement after = root.mChildren.get(1);
		assertEquals(TextElementType.PlainText, after.mType);
		assertEquals("after", after.getContentText());
	}

	/** The form which {@link Quoting#getFullQuote(Message)} produces. */
	@Test public void testQuoteWithAuthorAndMessage() {
		final TextElement root = Quoting.parseText(
			"[quote author=\"a@b.freetalk\" message=\"m\"]\nquoted\n[/quote]\nafter");

		final TextElement quote = root.mChildren.get(0);
		assertEquals(TextElementType.Quote, quote.mType);
		assertEquals("a@b.freetalk", quote.mAttributes.get("author"));
		assertEquals("m", quote.mAttributes.get("message"));
		assertEquals("quoted\n", quote.getContentText());
		assertEquals("\nafter", root.mChildren.get(1).getContentText());
	}

	/** A quoted value may contain ']'. */
	@Test public void testQuotedAttributeWithBracket() {
		final TextElement root = Quoting.parseText("[quote author=\"x]y\"]quoted[/quote]");
		
		final TextElement quote = root.mChildren.get(0);
		assertEquals("x]y", quote.mAttributes.get("author"));
		assertEquals("quoted", quote.getContentText());
	}

	/** Attributes without quotes must still work. */
	@Test public void testUnquotedAttribute() {
		final TextElement root = Quoting.parseText("[url uri=USK@x/y/1]link[/url]after");

		final TextElement link = root.mChildren.get(0);
		assertEquals(TextElementType.Link, link.mType);
		assertEquals("USK@x/y/1", link.mAttributes.get("uri"));
		assertEquals("after", root.mChildren.get(1).getContentText());
	}
}
