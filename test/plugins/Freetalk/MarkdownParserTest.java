package plugins.Freetalk;

import static org.junit.Assert.*;

import java.util.Arrays;

import org.junit.Test;

import plugins.Freetalk.Quoting.TextElement;
import plugins.Freetalk.Quoting.TextElementType;

/** Tests class {@link MarkdownParser}. */
public final class MarkdownParserTest {

	private static final String CHK = "CHK@G0YgoqKgX9vxuSDb4Ilgw4u5fcT0Drqe5ppRT1o7rKU,DG~3Y5~WaW0o93yEeOz5fs3KQZoGxjr09Q6nFR1cRak,AAMC--8/image.png";

	private static final String USK = "USK@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk,FjCiOUGSl6ipOE9glNai9WCp1vPM8k181Gjw62HhYSo,AQACAAE/site/3/";

	/**
	 * A compact form of the tree: text in quotes, B(…) bold, I(…) italic, C(…) code block, c(…) inline code, L&lt;uri&gt;(…) link,
	 * L&lt;uri&gt; link without text,
	 * M&lt;uri|alt&gt; image, Q{author|message}(…) quote, H1(…) to H6(…) heading, R rule.
	 */
	private static String dump(TextElement element) {
		final StringBuilder result = new StringBuilder();
		switch(element.mType) {
			case PlainText:
				result.append('"').append(element.mContent).append('"');
				break;
			case Bold: result.append('B'); break;
			case Italic: result.append('I'); break;
			case Code: result.append('C'); break;
			case InlineCode: result.append('c'); break;
			case Link: result.append("L<").append(element.mAttributes.get(MarkdownParser.URI)).append('>'); break;
			case Image:
				result.append("M<").append(element.mAttributes.get(MarkdownParser.URI)).append('|')
					.append(element.mAttributes.get(MarkdownParser.ALT)).append('>');
				break;
			case Heading: result.append('H').append(element.mAttributes.get(MarkdownParser.LEVEL)); break;
			case Rule: result.append('R'); break;
			case Quote:
				result.append('Q');
				if(!element.mAttributes.isEmpty()) {
					result.append('{').append(element.mAttributes.get(MarkdownParser.AUTHOR)).append('|')
						.append(element.mAttributes.get(MarkdownParser.MESSAGE)).append('}');
				}
				break;
		}
		final boolean autolink = element.mType == TextElementType.Link && element.mChildren.isEmpty();
		if(element.mType != TextElementType.PlainText && element.mType != TextElementType.Image && element.mType != TextElementType.Rule
				&& !autolink) {
			result.append('(');
			boolean first = true;
			for(TextElement child : element.mChildren) {
				if(!first)
					result.append(' ');
				result.append(dump(child));
				first = false;
			}
			result.append(')');
		}
		return result.toString();
	}

	/** @return The dump of the children of the root. */
	private static String parse(String text) {
		final TextElement root = MarkdownParser.parse(text);
		assertEquals(TextElementType.PlainText, root.mType);
		assertEquals("", root.mContent);
		final StringBuilder dump = new StringBuilder();
		for(TextElement child : root.mChildren)
			dump.append(dump.length() > 0 ? " " : "").append(dump(child));
		return dump.toString();
	}

	@Test public void testPlainText() {
		assertEquals("", parse(""));
		assertEquals("", parse(null));
		assertEquals("\"Hello world\"", parse("Hello world"));
		// Line breaks and lists stay as typed.
		assertEquals("\"Title\n- one\n- two\n1. three\n\nEnd\"", parse("Title\n- one\n- two\n1. three\n\nEnd"));
		assertEquals("\"a\nb\"", parse("a\r\nb"));
	}

	@Test public void testEmphasis() {
		assertEquals("\"a \" I(\"b\") \" c\"", parse("a *b* c"));
		assertEquals("\"a \" I(\"b\") \" c\"", parse("a _b_ c"));
		assertEquals("\"a \" B(\"b\") \" c\"", parse("a **b** c"));
		assertEquals("\"a \" B(\"b\") \" c\"", parse("a __b__ c"));
		assertEquals("B(I(\"a\"))", parse("***a***"));
		assertEquals("I(\"a \" B(\"b\") \" c\")", parse("*a **b** c*"));
		assertEquals("B(\"a \" I(\"b\") \" c\")", parse("**a *b* c**"));
		assertEquals("\"a\" B(\"b\") \"c\"", parse("a**b**c"));
		// Emphasis may span lines of the same paragraph.
		assertEquals("I(\"a\nb\")", parse("*a\nb*"));
	}

	@Test public void testDelimitersWhichAreText() {
		assertEquals("\"snake_case_name\"", parse("snake_case_name"));
		assertEquals("\"2 * 3 * 4\"", parse("2 * 3 * 4"));
		assertEquals("\"* item\"", parse("* item"));
		assertEquals("\"*a\"", parse("*a"));
		assertEquals("\"a*\"", parse("a*"));
		assertEquals("\"**\"", parse("**"));
		assertEquals("\"a ****\"", parse("a ****"));
		assertEquals("\"a ** b\"", parse("a ** b"));
		assertEquals("\"*a **\"", parse("*a **"));
	}

	@Test public void testEscapes() {
		assertEquals("\"*a*\"", parse("\\*a\\*"));
		assertEquals("\"[a](\" L<CHK@x> \")\"", parse("\\[a](CHK@x)"));
		assertEquals("\"`a`\"", parse("\\`a\\`"));
		assertEquals("\"> a\"", parse("\\> a"));
		assertEquals("\"\\\\a\"", parse("\\\\\\a")); // A backslash which is escaped, then one before a letter which stays.
	}

	@Test public void testInlineCode() {
		assertEquals("\"a \" c(\"*b*\") \" c\"", parse("a `*b*` c"));
		assertEquals("c(\"a ` b\")", parse("`` a ` b ``"));
		assertEquals("c(\"<b>\")", parse("`<b>`"));
		assertEquals("c(\"\\\\\")", parse("`\\\\`"));
		// An escaped backtick is text, the rest of its run may start code.
		assertEquals("\"`\" c(\"a\")", parse("\\``a`"));
		// Unbalanced backticks are text.
		assertEquals("\"``a`\"", parse("``a`"));
		// Emphasis does not close inside code.
		assertEquals("\"*a \" c(\"b*\") \" c\"", parse("*a `b*` c"));
		// A Freenet key in code is not a link.
		assertEquals("c(\"" + CHK + "\")", parse("`" + CHK + "`"));
	}

	@Test public void testCodeBlocks() {
		assertEquals("\"Before\" C(\"x = *1*;\n\n<b>y</b>\") \"After\"", parse("Before\n```java\nx = *1*;\n\n<b>y</b>\n```\nAfter"));
		assertEquals("C(\"a\")", parse("~~~\na\n~~~"));
		// Not closed: the code block goes to the end.
		assertEquals("C(\"a\n> b\")", parse("```\na\n> b"));
		// Indented, after a blank line.
		assertEquals("\"Text\" C(\"code *x*\n\n\tmore\") \"Text\"", parse("Text\n\n    code *x*\n\n    \tmore\n\nText"));
		// An indented line continues a paragraph, as the second line of a list item.
		assertEquals("\"- item\n    continued\"", parse("- item\n    continued"));
	}

	@Test public void testQuotes() {
		assertEquals("\"Before\" Q(\"a\nb\") \"After\"", parse("Before\n> a\n> b\nAfter"));
		assertEquals("Q(\"a\" Q(\"b\" Q(\"c\")) \"d\")", parse("> a\n>> b\n> > > c\n> d"));
		assertEquals("Q(B(\"a\"))", parse(">**a**"));
		assertEquals("Q(C(\"code\"))", parse(">     code"));
		// Blank lines around a quote are left to its margins.
		assertEquals("\"a\" Q(\"b\") \"c\"", parse("a\n\n> b\n\nc"));
		// A line without ">" ends the quote.
		assertEquals("Q(\"a\") \"b\"", parse("> a\nb"));
	}

	@Test public void testHeadings() {
		assertEquals("H1(\"Title\") \"Text\"", parse("# Title\nText"));
		assertEquals("H1(\"1\") H2(\"2\") H3(\"3\") H4(\"4\") H5(\"5\") H6(\"6\") \"####### 7\"",
			parse("# 1\n## 2\n### 3\n#### 4\n##### 5\n###### 6\n####### 7"));
		assertEquals("\"Before\" H2(\"a \" B(\"b\") \" \" c(\"#c\")) \"After\"", parse("Before\n\n   ##   a **b** `#c`  ##  \n\nAfter"));
		// The closing sequence must follow a space, and may be escaped.
		assertEquals("H1(\"C#\")", parse("# C#"));
		assertEquals("H1(\"a #\")", parse("# a \\#"));
		assertEquals("H1() H2()", parse("#\n## ##"));
		// Not a heading: no space after "#", indented by 4 spaces (code), escaped.
		assertEquals("\"#hashtag\"", parse("#hashtag"));
		assertEquals("C(\"# code\")", parse("    # code"));
		assertEquals("\"# text\"", parse("\\# text"));
		// In a quote.
		assertEquals("Q(H1(\"a\") \"b\")", parse("> # a\n> b"));
		// Underlined headings: the paragraph before the underline, at least 3 characters.
		assertEquals("\"a\" H1(\"b\nc\") \"d\"", parse("a\n\nb\n  c\n===\nd"));
		assertEquals("H2(I(\"Title\"))", parse("*Title*\n---"));
		assertEquals("\"Regards\n--\nBob\"", parse("Regards\n--\nBob"));
		assertEquals("\"a\n=\"", parse("a\n="));
		assertEquals("\"===\"", parse("==="));
	}

	/** Raw HTML in a heading is text. */
	@Test public void testHeadingWithHTML() {
		assertEquals("H1(\"<script>alert(1)</script>\")", parse("# <script>alert(1)</script>"));
		assertEquals("H3(\"[x](javascript:alert(1))\")", parse("### [x](javascript:alert(1))"));
	}

	@Test public void testRules() {
		assertEquals("R R R R", parse("---\n***\n___\n - - - "));
		assertEquals("\"- * -\"", parse("- * -"));
		assertEquals("\"a\" R \"b\"", parse("a\n\n* * *\n\nb"));
		assertEquals("R", parse("   ------   "));
		assertEquals("\"--\" C(\"---\")", parse("--\n\n    ---"));
		// After a paragraph, "---" underlines a heading; "***" and "- - -" are rules.
		assertEquals("\"a\" R", parse("a\n***"));
		assertEquals("\"a\" R", parse("a\n- - -"));
		assertEquals("Q(R)", parse("> ---"));
	}

	@Test public void testQuoteHeader() {
		assertEquals("**a@B.freetalk** wrote (message m@B):", MarkdownParser.quoteHeader("a@B.freetalk", "m@B"));
		assertEquals("**a@B.freetalk** wrote:", MarkdownParser.quoteHeader("a@B.freetalk", null));

		assertEquals("Q{a@B.freetalk|m@B}(\"quoted\")", parse("> **a@B.freetalk** wrote (message m@B):\n> quoted"));
		assertEquals("Q{Bob|null}(\"quoted\")", parse("> **Bob** wrote:\n> quoted"));
		assertEquals("Q{a**b|null}()", parse("> **a**b** wrote:"));
		// Only on the first line of a quote.
		assertEquals("Q(\"x\n\" B(\"Bob\") \" wrote:\")", parse("> x\n> **Bob** wrote:"));
		assertEquals("B(\"Bob\") \" wrote:\"", parse("**Bob** wrote:"));
	}

	@Test public void testLinks() {
		assertEquals("\"See \" L<" + USK + ">(\"my \" I(\"site\")) \".\"", parse("See [my *site*](" + USK + ")."));
		assertEquals("L<http://example.org/a_(b)>(\"x\")", parse("[x](http://example.org/a_(b))"));
		assertEquals("L<https://example.org/>(\"x\")", parse("[x](<https://example.org/> \"Title\")"));
		assertEquals("L<freenet:" + USK + ">(\"x\")", parse("[x](freenet:" + USK + ")"));
		assertEquals("L<KSK@a>(\"x\")", parse("[x](KSK@a)"));
		// No link inside a link.
		assertEquals("L<KSK@a>(\"[b](KSK@c) CHK@d\")", parse("[[b](KSK@c) CHK@d](KSK@a)"));
	}

	@Test public void testAutolinks() {
		assertEquals("\"a \" L<" + CHK + "> \" b\"", parse("a " + CHK + " b"));
		assertEquals("L<" + USK + "> \".\"", parse(USK + "."));
		assertEquals("\"(\" L<" + CHK + "> \"),\"", parse("(" + CHK + "),"));
		assertEquals("L<http://example.org/>", parse("<http://example.org/>"));
		assertEquals("L<" + CHK + ">", parse("<" + CHK + ">"));
		assertEquals("B(L<KSK@a>)", parse("**KSK@a**"));
		// Part of a word: not a key.
		assertEquals("\"XCHK@a\"", parse("XCHK@a"));
		// A bare http URI is text, as in CommonMark.
		assertEquals("\"http://example.org/\"", parse("http://example.org/"));
	}

	@Test public void testImages() {
		assertEquals("M<" + CHK + "|A *cat*>", parse("![A *cat*](" + CHK + ")"));
		assertEquals("\"a \" M<KSK@b|>", parse("a ![](KSK@b)"));
		assertEquals("M<http://example.org/i.png|x>", parse("![x](http://example.org/i.png)"));
	}

	/** Links which may not be shown stay text, whole. */
	@Test public void testBadLinks() {
		for(String uri : Arrays.asList("javascript:alert(1)", "JaVaScRiPt:alert(1)", "data:text/html,<script>x</script>",
				"vbscript:x", "file:///etc/passwd", "/relative", "ftp://example.org/", "http://", "mailto:a@b.c",
				"javascript:CHK@x/y", "XYZ@abc/def", "")) {
			final String text = "[x](" + uri + ")";
			final String dump = parse(text);
			assertFalse(text + " => " + dump, dump.contains("L<" + uri));
			assertFalse(text + " => " + dump, dump.startsWith("L<"));
			assertFalse(dump, parse("![x](" + uri + ")").startsWith("M<"));
			assertFalse(dump, parse("<" + uri + ">").startsWith("L<"));
		}
		assertEquals("\"[x](javascript:alert(1))\"", parse("[x](javascript:alert(1))"));
		assertEquals("\"[x](http://a b)\"", parse("[x](http://a b)"));
		assertEquals("\"[x]\"", parse("[x]"));
		assertEquals("\"[x] (\" L<KSK@a> \")\"", parse("[x] (KSK@a)"));
		assertEquals("\"<javascript:alert(1)>\"", parse("<javascript:alert(1)>"));
	}

	/** Raw HTML is text. */
	@Test public void testRawHTML() {
		assertEquals("\"<script>alert(1)</script>\"", parse("<script>alert(1)</script>"));
		assertEquals("\"<a href=\"javascript:x\">y</a>\"", parse("<a href=\"javascript:x\">y</a>"));
		assertEquals("\"<img src=x onerror=alert(1)>\"", parse("<img src=x onerror=alert(1)>"));
		assertEquals("Q(\"<b>\")", parse("> <b>"));
	}

	/** BBCode, which Freetalk used before, is text. */
	@Test public void testBBCodeIsText() {
		assertEquals("\"[quote author=\"x\"]a[/quote] [b]b[/b] [img]\" L<KSK@a> \"[/img]\"",
			parse("[quote author=\"x\"]a[/quote] [b]b[/b] [img]KSK@a[/img]"));
	}

	/** Deep nesting is cut at {@link MarkdownParser#MAX_DEPTH}: the rest is text. */
	@Test(timeout = 10000) public void testDeepNesting() {
		final StringBuilder quotes = new StringBuilder();
		for(int i = 0; i < 10000; ++i)
			quotes.append('>');
		quotes.append(" deep");
		int depth = 0;
		TextElement element = MarkdownParser.parse(quotes.toString());
		while(!element.mChildren.isEmpty() && element.mChildren.get(0).mType == TextElementType.Quote) {
			element = element.mChildren.get(0);
			++depth;
		}
		assertEquals(MarkdownParser.MAX_DEPTH, depth);
		assertTrue(element.getContentText().endsWith(">>> deep"));

		final StringBuilder emphasis = new StringBuilder();
		for(int i = 0; i < 10000; ++i)
			emphasis.append(i % 2 == 0 ? "*a " : "_a ");
		for(int i = 9999; i >= 0; --i)
			emphasis.append(i % 2 == 0 ? "a* " : "a_ ");
		assertTrue(maxDepth(MarkdownParser.parse(emphasis.toString())) <= MarkdownParser.MAX_DEPTH + 1);

		final StringBuilder links = new StringBuilder();
		for(int i = 0; i < 10000; ++i)
			links.append('[');
		links.append("x");
		for(int i = 0; i < 10000; ++i)
			links.append("](KSK@a)");
		assertTrue(maxDepth(MarkdownParser.parse(links.toString())) <= MarkdownParser.MAX_DEPTH + 1);
	}

	private static int maxDepth(TextElement element) {
		int max = 0;
		for(TextElement child : element.mChildren)
			max = Math.max(max, maxDepth(child));
		return max + 1;
	}

	/** Large texts made of markers which do not match are parsed quickly. */
	@Test(timeout = 20000) public void testPathologicalInput() {
		final int size = Message.MAX_MESSAGE_TEXT_LENGTH * 2;
		for(String unit : Arrays.asList("*", "_", "**", "*a", "a*", "_a", "a_", "`", "``a", "[", "]", "[a](", "[a](b", "![", "<",
				"<a", ">", "\\", "CHK@", "*a **b ", "[]((((", "``` ", "~", "\n> ", "\n    ", "\n```\n", "a\n", "\n#", "\n# #", "a\n---\n",
				"\n===", "\n***", "\n- -")) {
			final StringBuilder text = new StringBuilder(size + 10);
			while(text.length() < size)
				text.append(unit);
			final long start = System.nanoTime();
			final TextElement root = MarkdownParser.parse(text.toString());
			final long millis = (System.nanoTime() - start) / 1000000;
			assertNotNull(root);
			assertTrue("\"" + unit + "\" took " + millis + " ms", millis < 2000);
		}
	}

	/** The content of the tree, without the markup, is the content of the text, for text without markup. */
	@Test public void testNothingIsLost() {
		final String text = "Line 1\n\n  Line 3 with  spaces  \n\tTab\n";
		assertEquals(text, MarkdownParser.parse(text).getContentText());
	}

	@Test public void testIsLinkable() {
		assertTrue(MarkdownParser.isLinkable(CHK));
		assertTrue(MarkdownParser.isLinkable(USK));
		assertTrue(MarkdownParser.isLinkable("KSK@a"));
		assertTrue(MarkdownParser.isLinkable("http://example.org/"));
		assertTrue(MarkdownParser.isLinkable("HTTPS://example.org/a?b=c&d#e"));
		assertFalse(MarkdownParser.isLinkable(null));
		assertFalse(MarkdownParser.isLinkable("javascript:alert(1)"));
		assertFalse(MarkdownParser.isLinkable("http://exa mple.org/"));
		assertFalse(MarkdownParser.isLinkable("KSK@a\nb"));
		final StringBuilder longURI = new StringBuilder("http://example.org/");
		while(longURI.length() <= MarkdownParser.MAX_URI_LENGTH)
			longURI.append('a');
		assertFalse(MarkdownParser.isLinkable(longURI.toString()));
	}
}
