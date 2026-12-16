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
	 * A compact form of the tree, with T{title} after a link or image which has a title: text in quotes, B(…) bold, I(…) italic, S(…) strikethrough, C(…) code block, c(…) inline code, L&lt;uri&gt;(…) link,
	 * L&lt;uri&gt; link without text,
	 * M&lt;uri|alt&gt; image, Q{author|message}(…) quote, H1(…) to H6(…) heading, R rule,
	 * U(…) bullet list, O&lt;start&gt;(…) ordered list, li(…) item, li[x](…) and li[ ](…) task,
	 * TB(…) table, th(…) header row, tr(…) row, td(…) cell, td&lt;align&gt;(…) aligned cell,
	 * F&lt;number.reference&gt; reference to a footnote, FN(…) footnotes, fn&lt;number&gt;(…) footnote.
	 */
	private static String dump(TextElement element) {
		final StringBuilder result = new StringBuilder();
		switch(element.mType) {
			case PlainText:
				result.append('"').append(element.mContent).append('"');
				break;
			case Bold: result.append('B'); break;
			case Italic: result.append('I'); break;
			case Strikethrough: result.append('S'); break;
			case Code: result.append('C'); break;
			case InlineCode: result.append('c'); break;
			case Link: result.append("L<").append(element.mAttributes.get(MarkdownParser.URI)).append('>'); break;
			case Image:
				result.append("M<").append(element.mAttributes.get(MarkdownParser.URI)).append('|')
					.append(element.mAttributes.get(MarkdownParser.ALT)).append('>');
				break;
			case Heading: result.append('H').append(element.mAttributes.get(MarkdownParser.LEVEL)); break;
			case Rule: result.append('R'); break;
			case FootnoteReference:
				result.append("F<").append(element.mAttributes.get(MarkdownParser.NUMBER)).append('.')
					.append(element.mAttributes.get(MarkdownParser.REFERENCE)).append('>');
				break;
			case Footnotes: result.append("FN"); break;
			case Footnote: result.append("fn<").append(element.mAttributes.get(MarkdownParser.NUMBER)).append('>'); break;
			case Table: result.append("TB"); break;
			case TableRow: result.append(element.mAttributes.containsKey(MarkdownParser.HEADER) ? "th" : "tr"); break;
			case TableCell:
				result.append("td");
				if(element.mAttributes.containsKey(MarkdownParser.ALIGN))
					result.append('<').append(element.mAttributes.get(MarkdownParser.ALIGN)).append('>');
				break;
			case List:
				result.append(element.mAttributes.containsKey(MarkdownParser.START)
					? "O<" + element.mAttributes.get(MarkdownParser.START) + ">" : "U");
				break;
			case ListItem:
				result.append("li");
				if(element.mAttributes.containsKey(MarkdownParser.CHECKED))
					result.append("true".equals(element.mAttributes.get(MarkdownParser.CHECKED)) ? "[x]" : "[ ]");
				break;
			case Quote:
				result.append('Q');
				if(!element.mAttributes.isEmpty()) {
					result.append('{').append(element.mAttributes.get(MarkdownParser.AUTHOR)).append('|')
						.append(element.mAttributes.get(MarkdownParser.MESSAGE)).append('}');
				}
				break;
		}
		if(element.mAttributes.containsKey(MarkdownParser.TITLE))
			result.append("T{").append(element.mAttributes.get(MarkdownParser.TITLE)).append('}');
		final boolean autolink = element.mType == TextElementType.Link && element.mChildren.isEmpty();
		if(element.mType != TextElementType.PlainText && element.mType != TextElementType.Image && element.mType != TextElementType.Rule
				&& element.mType != TextElementType.FootnoteReference && !autolink) {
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
		// Line breaks stay as typed.
		assertEquals("\"Title\none\n  two\n\nEnd\"", parse("Title\none\n  two\n\nEnd"));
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
		assertEquals("\"*item\"", parse("*item"));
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
		// An indented line continues a paragraph, or a list item.
		assertEquals("\"item\n    continued\"", parse("item\n    continued"));
		assertEquals("U(li(\"item\n  continued\"))", parse("- item\n    continued"));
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
		// Not a rule: the characters differ. These are nested lists.
		assertEquals("U(li(U(li(U(li())))))", parse("- * -"));
		assertEquals("\"a\" R \"b\"", parse("a\n\n* * *\n\nb"));
		assertEquals("R", parse("   ------   "));
		assertEquals("\"--\" C(\"---\")", parse("--\n\n    ---"));
		// After a paragraph, "---" underlines a heading; "***" and "- - -" are rules.
		assertEquals("\"a\" R", parse("a\n***"));
		assertEquals("\"a\" R", parse("a\n- - -"));
		assertEquals("Q(R)", parse("> ---"));
	}

	@Test public void testLists() {
		assertEquals("U(li(\"a\") li(\"b\")) \"c\"", parse("* a\n* b\nc"));
		// Another bullet starts another list.
		assertEquals("U(li(\"a\")) U(li(\"b\")) U(li(\"c\"))", parse("* a\n- b\n+ c"));
		assertEquals("U(li(\"a \" B(\"b\")))", parse("-   a **b**"));
		// Nested by indentation, as far as the text of the item.
		assertEquals("U(li(\"1\") li(\"2\" U(li(\"2.1\") li(\"2.2\" U(li(\"2.2.1\"))))) li(\"3\"))",
			parse("* 1\n* 2\n  * 2.1\n  * 2.2\n    * 2.2.1\n* 3"));
		assertEquals("U(li(\"a\")) U(li(\"b\"))", parse("* a\n - b"));
		assertEquals("U(li(\"a\") li(\"b\"))", parse("* a\n * b"));
		// Ordered: from the number of the first item.
		assertEquals("O<1>(li(\"a\") li(\"b\" O<1>(li(\"b1\") li(\"b2\"))) li(\"c\") li(\"d\"))",
			parse("1. a\n2. b\n   1. b1\n   2. b2\n9. c\n4. d"));
		assertEquals("O<7>(li(\"a\"))", parse("007) a"));
		assertEquals("O<1>(li(\"a\")) O<2>(li(\"b\"))", parse("1. a\n2) b"));
		assertEquals("\"1234567890. a\"", parse("1234567890. a"));
		// Blank lines between items, and in an item.
		assertEquals("U(li(\"a\") li(\"b\n\nc\")) \"d\"", parse("* a\n\n* b\n\n  c\n\nd"));
		// Blocks in items, and items in blocks.
		assertEquals("U(li(\"a\" Q(\"q\") C(\"code\")))", parse("- a\n  > q\n  ```\n  code\n  ```"));
		assertEquals("Q(\"a\" Q(U(li(\"b\") li(B(\"c\")))))", parse("> a\n>\n> > * b\n> > * **c**"));
		assertEquals("U(li(H1(\"t\")))", parse("* # t"));
		assertEquals("U(li(C(\"code\")))", parse("-     code"));
		// A rule is not an item.
		assertEquals("U(li(\"a\")) R", parse("* a\n* * *"));
		// Empty items.
		assertEquals("U(li() li(\"b\"))", parse("-\n- b"));
	}

	@Test public void testListsInParagraphs() {
		assertEquals("\"Items:\" U(li(\"a\"))", parse("Items:\n- a"));
		assertEquals("\"Items:\" O<1>(li(\"a\"))", parse("Items:\n1. a"));
		// Only a bullet or 1, which is not empty, interrupts a paragraph.
		assertEquals("\"In\n1986. we\"", parse("In\n1986. we"));
		assertEquals("\"a\n-\"", parse("a\n-"));
		assertEquals("\"a\" O<1986>(li(\"we\"))", parse("a\n\n1986. we"));
		// Not a list: no space after the marker, or indented code.
		assertEquals("\"-a\n1.a\n+\"", parse("-a\n1.a\n+"));
		assertEquals("C(\"* a\")", parse("    * a"));
		// A line which is not indented ends the list: there are no lazy continuation lines.
		assertEquals("U(li(\"a\")) \"b\"", parse("* a\nb"));
		assertEquals("\"-- \nBob\"", parse("-- \nBob"));
	}

	@Test public void testTaskLists() {
		assertEquals("U(li[x](\"done\") li[ ](\"to do\" U(li[x](\"sub\") li[ ]())) li(\"[y] no\") li(\"[x]no\"))",
			parse("* [x] done\n* [ ] to do\n  * [X] sub\n  * [ ]\n* [y] no\n* [x]no"));
		assertEquals("O<1>(li[x](I(\"a\")))", parse("1. [x] *a*"));
		// HTML in a task is text.
		assertEquals("U(li[ ](\"<input type=checkbox checked>\"))", parse("- [ ] <input type=checkbox checked>"));
	}

	/** HTML and bad links in a list are text. */
	@Test public void testListWithHTML() {
		assertEquals("U(li(\"<script>alert(1)</script>\") li(\"[x](javascript:alert(1))\"))",
			parse("* <script>alert(1)</script>\n* [x](javascript:alert(1))"));
	}

	@Test public void testTables() {
		assertEquals("\"Text\" TB(th(td<left>(\"L\") td<center>(\"C\") td<right>(\"R\") td(\"D\")) "
			+ "tr(td<left>(\"1\") td<center>(B(\"2\")) td<right>(\"$3\") td(c(\"4\"))) tr(td<left>(L<KSK@a>(\"5\")) td<center>(S(\"6\")) "
			+ "td<right>() td())) \"After\"",
			parse("Text\n| L | C | R | D |\n| :--- | :---: | ---: | ----- |\n| 1 | **2** | $3 | `4` |\n|[5](KSK@a)|~~6~~\n\nAfter"));
		// Without the pipes at the ends, escaped pipe, extra cells left out.
		assertEquals("TB(th(td(\"a\") td(\"b\")) tr(td(\"x | y\") td(\"z\")))", parse("a | b\n--|-\nx \\| y | z | w"));
		assertEquals("TB(th(td(\"a\")) tr(td(\"b\")))", parse("| a |\n| - |\n| b |"));
		// A table ends at a blank line or another block; a line without pipe is a row, as in GFM.
		assertEquals("TB(th(td(\"a\") td(\"b\")) tr(td(\"c\") td())) Q(\"q\")", parse("a|b\n-|-\nc\n> q"));
		assertEquals("Q(TB(th(td(\"a\") td(\"b\")) tr(td(\"1\") td(\"2\"))))", parse("> a|b\n> -|-\n> 1|2"));
		assertEquals("TB(th(td(\"a\") td(\"b\"))) U(li(\"c\"))", parse("a|b\n-|-\n* c"));
		assertEquals("U(li(TB(th(td(\"a\") td(\"b\")))))", parse("* a|b\n  -|-"));
		// Not a table: the delimiter row has no pipe or does not match the header, or the header has no pipe.
		assertEquals("H2(\"a\")", parse("a\n---"));
		assertEquals("\"a|b\n-|-|-\"", parse("a|b\n-|-|-"));
		assertEquals("\"a\n-|-\"", parse("a\n-|-"));
		assertEquals("\"a|b\n-|x\"", parse("a|b\n-|x"));
		assertEquals("\"a|b\n:|:\"", parse("a|b\n:|:"));
		assertEquals("C(\"a|b\n-|-\")", parse("    a|b\n    -|-"));
	}

	/** HTML and bad links in a table are text. */
	@Test public void testTableWithHTML() {
		assertEquals("TB(th(td(\"<script>alert(1)</script>\") td(\"[x](javascript:alert(1))\")) tr(td(\"[Link](#)\") td(\"<img src=x>\")))",
			parse("<script>alert(1)</script> | [x](javascript:alert(1))\n---|---\n[Link](#) | <img src=x>"));
	}

	@Test public void testFootnotes() {
		assertEquals("\"A\" F<1.1> \", b\" F<2.1> \", a\" F<1.2> \".\" FN(fn<1>(\"First \" I(\"one\")) fn<2>(\"Long note.\nSecond line.\n\nSecond paragraph.\"))",
			parse("A[^1], b[^Long-note], a[^1].\n\n[^1]: First *one*\n[^long-note]: Long note.\n    Second line.\n\n    Second paragraph."));
		// Defined before, in a quote; a footnote may reference another one, or itself.
		assertEquals("Q(\"q\" F<1.1>) FN(fn<1>(\"x\" F<2.1> F<1.2>) fn<2>(\"y\"))", parse("[^b]: y\n[^a]: x[^b][^a]\n\n> q[^a]"));
		// Undefined, unreferenced, not a definition (in a paragraph, blank in the label), in code: text or not shown.
		assertEquals("\"a[^x] \" c(\"[^1]\")", parse("a[^x] `[^1]`\n\n[^2]: unused"));
		assertEquals("\"a[^1]\n[^1]: b\"", parse("a[^1]\n[^1]: b"));
		assertEquals("\"a[^b c]\n\n[^b c]: d\"", parse("a[^b c]\n\n[^b c]: d"));
		// Not in the text of a link.
		assertEquals("L<KSK@a>(\"[^1]\") FN(fn<1>(\"b\"))", parse("[[^1]](KSK@a)[^1]\n\n[^1]: b").replace("F<1.1> ", ""));
	}

	/** HTML, bad links and images from outside Freenet in a footnote are text, or links which are checked. */
	@Test public void testFootnoteWithHTML() {
		assertEquals("F<1.1> FN(fn<1>(\"<script>alert(1)</script> [x](javascript:alert(1)) \" M<http://example.org/a.png|i>))",
			parse("[^1]\n\n[^1]: <script>alert(1)</script> [x](javascript:alert(1)) ![i](http://example.org/a.png)"));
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
		assertEquals("L<https://example.org/>T{Title}(\"x\")", parse("[x](<https://example.org/> \"Title\")"));
		assertEquals("L<KSK@a>T{a \"b\" & c}(\"x\")", parse("[x](KSK@a 'a \"b\" &amp; c')"));
		assertEquals("L<KSK@a>T{t}(\"x\") \" \" M<KSK@b|y>T{u}", parse("[x](KSK@a (t)) ![y](KSK@b \"u\")"));
		assertEquals("L<freenet:" + USK + ">(\"x\")", parse("[x](freenet:" + USK + ")"));
		assertEquals("L<KSK@a>(\"x\")", parse("[x](KSK@a)"));
		// No link inside a link, but an image.
		assertEquals("L<KSK@a>(\"[b](KSK@c) CHK@d\")", parse("[[b](KSK@c) CHK@d](KSK@a)"));
		assertEquals("L<" + USK + ">T{Open}(M<KSK@i.png|Go *there*>)", parse("[![Go *there*](KSK@i.png)](" + USK + " \"Open\")"));
	}

	@Test public void testReferences() {
		final String definitions = "\n\n[Ref]: KSK@a \"T\"\n[img]: <" + CHK + ">\n[web]: https://example.org/ 'W'\n[ref]: KSK@second";
		assertEquals("L<KSK@a>T{T}(\"x\") \" \" L<KSK@a>T{T}(\"ref\") \" \" L<KSK@a>T{T}(\"REF\") \" \" L<https://example.org/>T{W}(\"web\")",
			parse("[x][ref] [ref][] [REF] [web]" + definitions));
		assertEquals("M<" + CHK + "|a> \" \" M<" + CHK + "|img> \" \" M<" + CHK + "|img>", parse("![a][img] ![img][] ![img]" + definitions));
		assertEquals("L<KSK@a>T{T}(M<" + CHK + "|i>)", parse("[![i][img]][ref]" + definitions));
		// Before the definition, in quotes and lists; the definition is not shown, nor the blank line after it.
		assertEquals("Q(L<KSK@a>(\"a\")) \"b\" U(li(L<KSK@a>(\"c\")))", parse("> [a][r]\n\n[r]: KSK@a\n\nb\n* [c][r]"));
		assertEquals("\"a\n\nb\"", parse("a\n\n[r]: KSK@a\n\nb"));
		// Labels: case and blanks do not matter; unknown labels are text, [^1] is a footnote.
		assertEquals("L<KSK@a>(\"x\") \" [y][nope] [nope]\"", parse("[x][ a   B ] [y][nope] [nope]\n\n[A b]: KSK@a"));
		assertEquals("F<1.1> \" [x]\" F<1.2> FN(fn<1>(L<KSK@a>))", parse("[^1] [x][^1]\n\n[^1]: KSK@a"));
		// Not a definition: in a paragraph, in code, indented by 4, without URI, with text after the title.
		assertEquals("\"a\n[r]: \" L<KSK@a>", parse("a\n[r]: KSK@a"));
		assertEquals("C(\"[r]: KSK@a\")", parse("```\n[r]: KSK@a\n```"));
		assertEquals("\"[r]:\"", parse("[r]:"));
		assertEquals("\"[r]: \" L<KSK@a> \" \"t\" x\"", parse("[r]: KSK@a \"t\" x"));
	}

	/** A definition with a URI which may not be linked is no definition: it stays text, and so do its references. */
	@Test public void testBadReferences() {
		for(String uri : Arrays.asList("javascript:alert(1)", "data:text/html,x", "mailto:a@b.c", "/relative", "#", "ftp://example.org/")) {
			final String dump = parse("[x][r] ![y][r]\n\n[r]: " + uri);
			assertFalse(uri + " => " + dump, dump.contains("L<") || dump.contains("M<"));
			assertTrue(uri + " => " + dump, dump.contains("[r]: "));
		}
		assertEquals("\"[x][r]\n\n[r]: <javascript:alert(1)>\"", parse("[x][r]\n\n[r]: <javascript:alert(1)>"));
		assertEquals("M<http://example.org/a.png|x>", parse("![x][r]\n\n[r]: http://example.org/a.png"));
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
	}

	/** Web addresses written as text, as the extended autolinks of GFM. */
	@Test public void testWebAddresses() {
		assertEquals("L<http://example.org/>", parse("http://example.org/"));
		assertEquals("\"See \" L<https://www.example.com> \".\"", parse("See https://www.example.com."));
		assertEquals("L<http://www.example.com/a?b=c>(\"www.example.com/a?b=c\") \"!\"", parse("www.example.com/a?b=c!"));
		assertEquals("\"(\" L<https://example.org/a_(b)> \")\"", parse("(https://example.org/a_(b))"));
		assertEquals("I(L<https://example.org/>)", parse("*https://example.org/*"));
		assertEquals("L<https://example.org/> \"<b>\"", parse("https://example.org/<b>"));
		assertEquals("c(\"https://example.org/\")", parse("`https://example.org/`"));
		// Not a web address: no dot in the domain, part of a word, another scheme, an e-mail address.
		for(String text : Arrays.asList("http://localhost/", "www.", "www.a", "xhttp://example.org/", "awww.example.org", "https://.org",
				"ftp://example.org/", "test@example.com", "mailto:test@example.com", "javascript://example.org/%0aalert(1)")) {
			assertEquals(text, "\"" + text + "\"", parse(text));
		}
		// In a link, the text is not another link.
		assertEquals("L<KSK@a>(\"www.example.org\")", parse("[www.example.org](KSK@a)"));
	}

	@Test public void testStrikethrough() {
		assertEquals("\"a \" S(\"b \" B(\"c\")) \" d\"", parse("a ~~b **c**~~ d"));
		assertEquals("\"a\" S(\"b\") \"c\"", parse("a~~b~~c"));
		assertEquals("B(S(\"a\"))", parse("**~~a~~**"));
		// Text: one or three tildes, unclosed, after or before a blank, escaped, in code.
		for(String text : Arrays.asList("~a~", "a ~~~b~~~", "~~a", "a~~", "~~ a~~", "~~a ~~", "a ~~~~", "~ ~~ ~")) {
			assertEquals(text, "\"" + text + "\"", parse(text));
		}
		assertEquals("\"~~a~~\"", parse("\\~~a\\~~"));
		assertEquals("c(\"~~a~~\")", parse("`~~a~~`"));
		assertEquals("S(\"<script>\")", parse("~~<script>~~"));
	}

	@Test public void testEntities() {
		assertEquals("\"© & < > © © \u00e9 \u2014 \uD83D\uDE00\"", parse("&copy; &amp; &lt; &gt; &#169; &#xA9; &eacute; &mdash; &#x1F600;"));
		// Decoded into text: never into markup.
		assertEquals("\"<script>*a*\"", parse("&lt;script&gt;&#42;a&#42;"));
		// Unknown, unterminated, out of range, control characters, in code, escaped.
		assertEquals("\"&unknown; &amp &#; &#x; &#12345678; \uFFFD \uFFFD \uFFFD\"", parse("&unknown; &amp &#; &#x; &#12345678; &#0; &#xD800; &#7;"));
		assertEquals("c(\"&amp;\")", parse("`&amp;`"));
		assertEquals("\"&amp;\"", parse("\\&amp;"));
		assertEquals("M<KSK@a|a & b>", parse("![a &amp; b](KSK@a)"));
	}

	/** A backslash at the end of a line, a line break in CommonMark, is removed: the line break is kept anyway. */
	@Test public void testHardLineBreaks() {
		assertEquals("\"a\nb\"", parse("a\\\nb"));
		assertEquals("\"a  \nb\"", parse("a  \nb"));
		assertEquals("\"a\\\"", parse("a\\"));
		assertEquals("c(\"a\\\nb\")", parse("`a\\\nb`"));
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
	@Test(timeout = 10000) public void testHugeTables() {
		final StringBuilder wide = new StringBuilder();
		for(int i = 0; i < 10000; ++i)
			wide.append("|a");
		wide.append('\n');
		for(int i = 0; i < 10000; ++i)
			wide.append("|-");
		// More than MAX_COLUMNS: text.
		assertEquals(TextElementType.PlainText, MarkdownParser.parse(wide.toString()).mChildren.get(0).mType);

		final StringBuilder high = new StringBuilder("a|b|c\n-|-|-\n");
		for(int i = 0; i < 10000; ++i)
			high.append("1|*2*|3\n");
		final TextElement table = MarkdownParser.parse(high.toString()).mChildren.get(0);
		assertEquals(TextElementType.Table, table.mType);
		assertEquals(10001, table.mChildren.size());
	}

	@Test(timeout = 10000) public void testManyFootnotes() {
		final StringBuilder text = new StringBuilder();
		for(int i = 0; i < 3000; ++i)
			text.append("[^").append(i).append("][^").append(i).append("] ");
		text.append("\n\n");
		for(int i = 0; i < 3000; ++i)
			text.append("[^").append(i).append("]: note[^").append(i + 1).append("]\n");
		final TextElement root = MarkdownParser.parse(text.toString());
		final TextElement footnotes = root.mChildren.get(root.mChildren.size() - 1);
		assertEquals(TextElementType.Footnotes, footnotes.mType);
		assertEquals(1000, footnotes.mChildren.size());
		assertEquals("2", root.mChildren.get(1).mAttributes.get(MarkdownParser.REFERENCE));
	}

	@Test(timeout = 10000) public void testManyReferences() {
		final StringBuilder text = new StringBuilder();
		for(int i = 0; i < 5000; ++i)
			text.append("[").append(i).append("] ");
		text.append("\n\n");
		for(int i = 0; i < 5000; ++i)
			text.append("[").append(i).append("]: KSK@").append(i).append('\n');
		final TextElement root = MarkdownParser.parse(text.toString());
		assertEquals(TextElementType.Link, root.mChildren.get(0).mType);
		assertEquals("KSK@4999", root.mChildren.get(2 * 4999).mAttributes.get(MarkdownParser.URI));
		assertEquals(2 * 5000, root.mChildren.size());
	}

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

		final StringBuilder lists = new StringBuilder();
		for(int i = 0; i < 1000; ++i) {
			for(int j = 0; j < i; ++j)
				lists.append("  ");
			lists.append("* a\n");
		}
		assertTrue(maxDepth(MarkdownParser.parse(lists.toString())) <= 2 * MarkdownParser.MAX_DEPTH + 2);
		final StringBuilder markers = new StringBuilder();
		for(int i = 0; i < 10000; ++i)
			markers.append(i % 2 == 0 ? "- " : "1. ");
		assertTrue(maxDepth(MarkdownParser.parse(markers.toString())) <= 2 * MarkdownParser.MAX_DEPTH + 2);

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
				"\n===", "\n***", "\n- -", "~~", "~~a", "a~~", "~~a ", "&", "&#", "&#1", "&a", "&amp", "http://", "www.", "http://a.b",
				"http://a.b)", "www.a.b(", "https://a", " www.a.b.", "[^", "[^a]", "\n[^a]: b\n", "\n[^a]:\n    ", "[^a][^a]\n[^a]:", "|", "\n|", "|\n-|-\n", "a|b\n-|-\n", "\\|", "\n-|-", "[a][b]", "[a][]", "![a][", "\n[a]: KSK@a\n", "\n[a]:", "[[a]]", "\n* ", "* ", "1. ", "\n1. ", "\n- [ ] ", "- a\n  ", "\n  * a", "\n\n- a", "\t- ")) {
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

	/**
	 * A text where each "[a](" reads up to the limit of a destination before failing, because a ")" comes only every 2000 characters:
	 * the time stays linear, the budget of {@link MarkdownParser} stops the reading.
	 */
	@Test(timeout = 20000) public void testLinkDestinationsAreReadInLinearTime() {
		final StringBuilder unit = new StringBuilder();
		for(int i = 0; i < 500; ++i)
			unit.append("[a](");
		unit.append(')');
		final StringBuilder text = new StringBuilder();
		while(text.length() < Message.MAX_MESSAGE_TEXT_LENGTH * 2)
			text.append(unit);
		final long start = System.nanoTime();
		assertNotNull(MarkdownParser.parse(text.toString()));
		final long millis = (System.nanoTime() - start) / 1000000;
		assertTrue("took " + millis + " ms", millis < 2000);
	}

	/** The budget of the reading of links does not limit the links of a normal text, even many of them. */
	@Test public void testManyLinksAreAllLinked() {
		final StringBuilder text = new StringBuilder();
		for(int i = 0; i < 3000; ++i)
			text.append("[x](KSK@a").append(i).append(" \"title\") ");
		assertEquals(3000, countLinks(MarkdownParser.parse(text.toString())));
	}

	private static int countLinks(TextElement element) {
		int count = element.mType == TextElementType.Link ? 1 : 0;
		for(TextElement child : element.mChildren)
			count += countLinks(child);
		return count;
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
