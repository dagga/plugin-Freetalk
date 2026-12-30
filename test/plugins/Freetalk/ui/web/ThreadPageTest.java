package plugins.Freetalk.ui.web;

import static org.junit.Assert.*;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;

import org.junit.Test;

import plugins.Freetalk.OwnIdentity;
import plugins.Freetalk.Quoting;
import freenet.keys.FreenetURI;
import freenet.support.HTMLNode;

/** Tests {@link ThreadPage#getDisplayOrder(List, List)} and the HTML of the text of messages. */
public final class ThreadPageTest {

	private static List<Integer> order(List<String> ids, List<String> parentIDs) {
		return ThreadPage.getDisplayOrder(ids, parentIDs);
	}

	/** Replies in date order which come after their parents keep their order. */
	@Test public void testDateOrderIsKept() {
		assertEquals(Arrays.asList(0, 1, 2),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("thread", "a", null)));
	}

	/** "b" replies to "c" but is dated before it, e.g. because the clock of its author was wrong. */
	@Test public void testReplyDatedBeforeItsParent() {
		assertEquals(Arrays.asList(0, 2, 1),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("thread", "c", "a")));
	}

	/** A chain: "a" replies to "b" which replies to "c", all dated before their parent. */
	@Test public void testChain() {
		assertEquals(Arrays.asList(2, 1, 0),
			order(Arrays.asList("a", "b", "c"), Arrays.asList("b", "c", "thread")));
	}

	/** A parent which is not in the list (not downloaded, or the thread) does not hold back the reply. */
	@Test public void testParentNotInList() {
		assertEquals(Arrays.asList(0, 1),
			order(Arrays.asList("a", "b"), Arrays.asList("missing", null)));
	}

	/** A cycle of parents, which only invalid messages can create: all replies are still shown. */
	@Test public void testCycle() {
		assertEquals(Arrays.asList(0, 1),
			order(Arrays.asList("a", "b"), Arrays.asList("b", "a")));
	}

	/** A long chain in which each reply is dated before its parent, which a stranger can make: it does not overflow the stack. */
	@Test public void testLongChain() {
		final int size = 100000;
		final List<String> ids = new ArrayList<String>(), parentIDs = new ArrayList<String>();
		final List<Integer> expected = new ArrayList<Integer>();
		for(int i = 0; i < size; ++i) {
			ids.add("m" + i);
			parentIDs.add(i < size - 1 ? "m" + (i + 1) : "thread");
			expected.add(size - 1 - i);
		}
		assertEquals(expected, order(ids, parentIDs));

		// The same as a cycle
		parentIDs.set(size - 1, "m0");
		Collections.reverse(expected);
		assertEquals(expected, order(ids, parentIDs));
	}

	/** Renders a message text like the thread page does, in a td as there, for a viewer who does not want images. */
	private static String render(String text) {
		return render(text, null);
	}

	private static String render(String text, OwnIdentity viewer) {
		final HTMLNode td = new HTMLNode("table").addChild("tr").addChild("td");
		final HTMLNode content = ThreadPage.addContentNode(td);
		ThreadPage.elementsToHTML(content, Quoting.parseText(text).mChildren, viewer, null);
		return content.generate();
	}

	/** @return The body of the content node. */
	private static String body(String html) {
		final String start = "<span class=\"content\">";
		assertTrue(html, html.startsWith(start) && html.endsWith("</span>"));
		return html.substring(start.length(), html.length() - "</span>".length());
	}

	/** An own identity which only answers {@link OwnIdentity#wantsImageDisplay()}. */
	static OwnIdentity viewer(final boolean wantsImageDisplay) {
		return (OwnIdentity)Proxy.newProxyInstance(OwnIdentity.class.getClassLoader(), new Class<?>[] { OwnIdentity.class },
			new InvocationHandler() {
				@Override public Object invoke(Object proxy, Method method, Object[] args) {
					if(method.getName().equals("wantsImageDisplay"))
						return wantsImageDisplay;
					throw new UnsupportedOperationException(method.getName());
				}
			});
	}

	/**
	 * The text is shown with "white-space: pre-wrap": the indentation which HTMLNode adds into block elements would show as spaces before
	 * the first line of the message.
	 */
	@Test public void testContentIsNotIndented() {
		assertEquals("<span class=\"content\">First line<br />Second line</span>", render("First line\nSecond line"));

		final String html = render("Before\n> Quoted **text**\n```\nx = 1;\n```\nAfter");
		assertFalse(html, html.contains("\t"));
		assertFalse(html, html.contains("\n"));
		assertTrue(html, html.contains("<span class=\"quote\"><span class=\"author\"><b>Quote</b>:</span>Quoted <b>text</b></span>"));
		assertTrue(html, html.contains("<span class=\"code\">x = 1;</span>"));
	}

	@Test public void testElements() {
		assertEquals("a <i>b</i> <b>c</b> <code>d &lt; e</code>", body(render("a *b* **c** `d < e`")));
		assertEquals("a<br /><br />b", body(render("a\n\nb")));
		assertEquals("<span class=\"code\">x<br />  y</span>", body(render("```\nx\n  y\n```")));
	}

	/** A quote with author: the renderer finds the identity from the Freetalk address, without identity manager it shows the address. */
	@Test public void testQuoteWithAuthor() {
		assertEquals("<span class=\"quote\"><span class=\"author\"><b>Unvalidated quote of </b><b>nick@ID.freetalk</b>:</span>quoted</span>",
			body(render(Quoting.getFullQuote("nick@ID.freetalk", "m@ID", "quoted"))));
		assertEquals("<span class=\"quote\"><span class=\"author\"><b>Quote</b>:</span>a<span class=\"quote\"><span class=\"author\">"
			+ "<b>Quote</b>:</span>b</span></span>", body(render("> a\n>> b")));
	}

	@Test public void testLinks() {
		assertEquals("<a href=\"/KSK@a\">my <i>site</i></a>", body(render("[my *site*](KSK@a)")));
		assertEquals("<a href=\"/KSK@a\"><abbr title=\"KSK@a\">KSK@a</abbr></a>", body(render("KSK@a")));
		assertEquals("<a href=\"/?_CHECKED_HTTP_=http://example.org/?a=1&amp;b=%22\">x</a>",
			body(render("[x](http://example.org/?a=1&b=%22)")));
		assertEquals("<a href=\"/?_CHECKED_HTTP_=https://example.org/\">https://example.org/</a>", body(render("<https://example.org/>")));
	}

	/**
	 * A heading is a span with role "heading", below the title of the message (h2) in the outline of the page: "#" is at level 3. Neither a
	 * heading nor a rule gets the line breaks and indentation which HTMLNode adds after h1 to h6, or into hr.
	 */
	@Test public void testHeadingsAndRules() {
		final String html = body(render("# One\n## Two *2*\n---\n#### Four\n###### Six\nText"));
		assertFalse(html, html.contains("\t") || html.contains("\n"));
		assertTrue(html, html.startsWith("<span "));
		for(final String[] heading : new String[][] { { "1", "3", "One" }, { "2", "4", "Two <i>2</i>" }, { "4", "6", "Four" },
				{ "6", "6", "Six" } }) {
			final HTMLNode expected = new HTMLNode("span", new String[] { "class", "role", "aria-level" },
				new String[] { "heading heading-" + heading[0], "heading", heading[1] });
			final String start = expected.generate().replace("</span>", "");
			assertTrue(html, html.contains(start + heading[2] + "</span>"));
		}
		assertTrue(html, html.contains(new HTMLNode("span", new String[] { "class", "role" }, new String[] { "rule", "separator" }).generate()));
		assertTrue(html, html.endsWith("</span>Text"));
	}

	/** HTML in a heading is text. */
	@Test public void testHeadingSafety() {
		final String html = body(render("# <script>alert(1)</script> [x](javascript:alert(1)) <img src=\"/" + CHK + "\">", viewer(true)));
		assertTrue(html, html.contains("&lt;script&gt;alert(1)&lt;/script&gt; [x](javascript:alert(1)) &lt;img src="));
		assertFalse(html, html.contains("<script") || html.contains("<img") || html.contains("href=\"javascript"));
	}

	private static String span(String[] names, String[] values, String content) {
		return new HTMLNode("span", names, values, content).generate();
	}

	private static String item(String marker, boolean ordered) {
		return ordered ? span(new String[] { "class" }, new String[] { "marker" }, marker)
			: span(new String[] { "class", "aria-hidden" }, new String[] { "marker", "true" }, marker);
	}

	/**
	 * A list is a span with role "list", its items spans with role "listitem", without the line breaks and indentation which HTMLNode
	 * adds into ul, ol and li. An ordered list is numbered from its first item.
	 */
	@Test public void testLists() {
		final String html = body(render("* a\n  * *b*\n\n9. c\n1. d\n- [x] e\n- [ ] <b>f</b>"));
		assertFalse(html, html.contains("\t") || html.contains("\n"));
		final String list = new HTMLNode("span", new String[] { "class", "role" }, new String[] { "list", "list" }).generate().replace("</span>", "");
		final String ordered = new HTMLNode("span", new String[] { "class", "role" }, new String[] { "list ordered", "list" }).generate()
			.replace("</span>", "");
		final String listItem = new HTMLNode("span", new String[] { "class", "role" }, new String[] { "list-item", "listitem" }).generate()
			.replace("</span>", "");
		final String content = "<span class=\"item\">";
		assertTrue(html, html.startsWith(list + listItem + item("\u2022", false) + content + "a" + list + listItem + item("\u2022", false)
			+ content + "<i>b</i></span></span></span></span></span></span>"));
		assertTrue(html, html.contains(ordered + listItem + item("9.", true) + content + "c</span></span>" + listItem + item("10.", true)
			+ content + "d</span></span></span>"));
		final String done = span(new String[] { "class", "role", "aria-checked", "aria-readonly" }, new String[] { "task", "checkbox", "true", "true" },
			"\u2611");
		final String toDo = span(new String[] { "class", "role", "aria-checked", "aria-readonly" }, new String[] { "task", "checkbox", "false", "true" },
			"\u2610");
		assertTrue(html, html.contains(content + done + "e</span>"));
		assertTrue(html, html.contains(content + toDo + "&lt;b&gt;f&lt;/b&gt;</span>"));
	}

	/** HTML, bad links and images from outside Freenet in a list are text. */
	@Test public void testListSafety() {
		final String html = body(render("* <script>alert(1)</script>\n  1. [x](javascript:alert(1))\n- [x] ![x](http://example.org/a.png)"
			+ "\n- [ ] <img src=\"/" + CHK + "\">", viewer(true)));
		assertFalse(html, html.contains("<script") || html.contains("<img") || html.contains("href=\"javascript") || html.contains("<input"));
		assertTrue(html, html.contains("&lt;script&gt;") && html.contains("[x](javascript:alert(1))"));
		assertTrue(html, html.contains("<a href=\"/?_CHECKED_HTTP_=http://example.org/a.png\">x</a>"));
	}

	@Test public void testStrikethroughEntitiesAndWebAddresses() {
		assertEquals("<del>a <b>b</b></del> &copy; &amp; &lt;script&gt;", body(render("~~a **b**~~ &copy; &amp; &lt;script&gt;")).replace("\u00a9", "&copy;"));
		assertEquals("<a href=\"/?_CHECKED_HTTP_=https://example.org/a\">https://example.org/a</a>.", body(render("https://example.org/a.")));
		assertEquals("<a href=\"/?_CHECKED_HTTP_=http://www.example.org\">www.example.org</a>", body(render("www.example.org")));
		assertEquals("test@example.com", body(render("test@example.com")));
		// A web address is never an image, nor an attribute: it is a link through the confirmation page, or text if it is no valid URI.
		String html = body(render("https://example.org/a.png ~~<img src=x>~~", viewer(true)));
		assertEquals("<a href=\"/?_CHECKED_HTTP_=https://example.org/a.png\">https://example.org/a.png</a> <del>&lt;img src=x&gt;</del>", html);
		html = body(render("https://example.org/a.png\"onmouseover=\"alert(1)", viewer(true)));
		assertEquals("https://example.org/a.png&quot;onmouseover=&quot;alert(1)", html);
	}

	private static String link(String href, String title, String content) {
		return new HTMLNode("a", new String[] { "href", "title" }, new String[] { href, title }, content).generate();
	}

	/** Titles are attributes, escaped by HTMLNode; an image may be in a link, a reference is a link. */
	@Test public void testTitlesReferencesAndImagesInLinks() {
		assertEquals(link("/KSK@a", "A \"title\" <b>", "x"), body(render("[x](KSK@a \"A \\\"title\\\" <b>\")")));
		assertEquals(link("/?_CHECKED_HTTP_=https://example.org/", "T", "x"), body(render("[x][r]\n\n[r]: https://example.org/ \"T\"")));

		final String image = "[![alt](KSK@i.png \"I\")](KSK@a \"A\")";
		final HTMLNode expected = new HTMLNode("a", new String[] { "href", "title" }, new String[] { "/KSK@a", "A" });
		expected.addChild("img", new String[] { "src", "alt", "loading", "title" }, new String[] { "/KSK@i.png", "alt", "lazy", "I" });
		assertEquals(expected.generate(), body(render(image, viewer(true))));
		// Without images, the alternative text in the link: no link in a link.
		assertEquals(link("/KSK@a", "A", "alt"), body(render(image, viewer(false))));
		assertEquals(link("/KSK@a", "A", "alt"), body(render(image)));
	}

	/** References follow the rules of links and images: no image from outside Freenet, no link to another scheme. */
	@Test public void testReferenceSafety() {
		String html = body(render("![x][r] [![y][r]](KSK@a)\n\n[r]: http://example.org/a.png", viewer(true)));
		assertFalse(html, html.contains("<img"));
		assertTrue(html, html.startsWith("<a href=\"/?_CHECKED_HTTP_=http://example.org/a.png\">x</a>"));
		assertTrue(html, html.endsWith("<a href=\"/KSK@a\">y</a>"));

		html = body(render("[x][r]\n\n[r]: javascript:alert(1) \"<script>\"", viewer(true)));
		assertEquals("[x][r]<br /><br />[r]: javascript:alert(1) &quot;&lt;script&gt;&quot;", html);

		html = body(render("[x](KSK@a \"\\\"onmouseover=\\\"alert(1)\")"));
		assertEquals(link("/KSK@a", "\"onmouseover=\"alert(1)", "x"), html);
		assertFalse(html, html.contains("\"onmouseover"));

		// An image from outside Freenet in a link is never inserted.
		html = body(render("[![x](http://example.org/a.png)](KSK@a)", viewer(true)));
		assertEquals("<a href=\"/KSK@a\">x</a>", html);
	}

	private static String start(String[] names, String[] values) {
		return new HTMLNode("span", names, values).generate().replace("</span>", "");
	}

	/** A table is made of spans with ARIA roles, without the line breaks and indentation which HTMLNode adds into table, tr and td. */
	@Test public void testTables() {
		final String html = body(render("| L | C |\n| :- | -: |\n| *a* | b |\n| c |"));
		assertFalse(html, html.contains("\t") || html.contains("\n"));
		final String[] cr = { "class", "role" };
		assertEquals("<span class=\"table-box\">" + start(cr, new String[] { "table", "table" })
			+ start(cr, new String[] { "row header", "row" })
			+ start(cr, new String[] { "cell align-left", "columnheader" }) + "L</span>"
			+ start(cr, new String[] { "cell align-right", "columnheader" }) + "C</span></span>"
			+ start(cr, new String[] { "row", "row" })
			+ start(cr, new String[] { "cell align-left", "cell" }) + "<i>a</i></span>"
			+ start(cr, new String[] { "cell align-right", "cell" }) + "b</span></span>"
			+ start(cr, new String[] { "row", "row" })
			+ start(cr, new String[] { "cell align-left", "cell" }) + "c</span>"
			+ start(cr, new String[] { "cell align-right", "cell" }) + "</span></span></span></span>", html);
	}

	/** HTML, bad links and images from outside Freenet in a table are text. */
	@Test public void testTableSafety() {
		final String html = body(render("<script>alert(1)</script> | x\n---|---\n[x](javascript:alert(1)) | ![y](http://example.org/a.png)"
			+ "\n<img src=\"/" + CHK + "\"> | <td onclick=x>", viewer(true)));
		assertFalse(html, html.contains("<script") || html.contains("<img") || html.contains("href=\"javascript") || html.contains("<td"));
		assertTrue(html, html.contains("&lt;script&gt;") && html.contains("[x](javascript:alert(1))") && html.contains("&lt;td onclick=x&gt;"));
		assertTrue(html, html.contains("<a href=\"/?_CHECKED_HTTP_=http://example.org/a.png\">y</a>"));
	}

	private static String renderWithPrefix(String text, String prefix, OwnIdentity viewer) {
		final HTMLNode content = ThreadPage.addContentNode(new HTMLNode("div"));
		ThreadPage.elementsToHTML(content, Quoting.parseText(text).mChildren, viewer, null, prefix);
		return body(content.generate());
	}

	/** References link to the footnotes at the end of the text, with IDs made unique on the page by the prefix of the message. */
	@Test public void testFootnotes() {
		final String html = renderWithPrefix("a[^x] b[^x]\n\n[^x]: *Note*", "m1", null);
		assertFalse(html, html.contains("\t") || html.contains("\n"));
		final String sup1 = "<sup class=\"footnote-ref\">" + new HTMLNode("a", new String[] { "href", "id" }, new String[] { "#m1-fn-1", "m1-fnref-1" }, "1")
			.generate() + "</sup>";
		final String sup2 = "<sup class=\"footnote-ref\">" + new HTMLNode("a", new String[] { "href", "id" }, new String[] { "#m1-fn-1", "m1-fnref-1-2" }, "1")
			.generate() + "</sup>";
		final String item = new HTMLNode("span", new String[] { "class", "role", "id" }, new String[] { "list-item", "listitem", "m1-fn-1" })
			.generate().replace("</span>", "");
		final String back = new HTMLNode("a", new String[] { "class", "href" }, new String[] { "footnote-back", "#m1-fnref-1" }, "\u21a9").generate();
		assertEquals("a" + sup1 + " b" + sup2 + "<span class=\"footnotes\">"
			+ new HTMLNode("span", new String[] { "class", "role" }, new String[] { "list ordered", "list" }).generate().replace("</span>", "")
			+ item + "<span class=\"marker\">1.</span><span class=\"item\"><i>Note</i> " + back + "</span></span></span></span>", html);

		// Two messages on a page: different prefixes.
		assertNotEquals(ThreadPage.anchorPrefix("a@b"), ThreadPage.anchorPrefix("c@d"));
		assertTrue(ThreadPage.anchorPrefix("a@b").matches("m[0-9a-f]{12}"));
	}

	/** A footnote follows the rules of the text: no HTML, no image from outside Freenet, no link to another scheme. */
	@Test public void testFootnoteSafety() {
		final String html = renderWithPrefix("x[^1]\n\n[^1]: <script>alert(1)</script> [y](javascript:alert(1)) ![i](http://example.org/a.png) "
			+ "<img src=\"/" + CHK + "\">", "m1", viewer(true));
		assertFalse(html, html.contains("<script") || html.contains("<img") || html.contains("href=\"javascript"));
		assertTrue(html, html.contains("&lt;script&gt;") && html.contains("<a href=\"/?_CHECKED_HTTP_=http://example.org/a.png\">i</a>"));
	}

	/**
	 * The Markdown test message which was posted on a node: each construct which Freetalk supports is rendered, raw HTML stays text, and
	 * the images, from a USK, are inserted.
	 */
	@Test public void testMarkdownTestMessage() throws IOException {
		// Gradle runs the tests in build/tmp/testsWorkingDir, an IDE in the root of the repository, see NoInlineStylesTest.findPages().
		final File sources = NoInlineStylesTest.findPages();
		final File message = new File(sources, "../../../../../test/plugins/Freetalk/ui/web/markdown-test-message.md");
		final String text = new String(Files.readAllBytes(message.toPath()), "UTF-8");
		final String html = renderWithPrefix(text, "m1", viewer(true));
		final String plain = html.replaceAll("<[^>]*>", "");
		// No markup left as text, but in code, the raw HTML, the escaped characters and the link to "#".
		for(final String markup : new String[] { "# Heading", "## 1.", "~~", "**", "__", "* Main", "- Item", "+ Item", "1. First", "[x]", "[ ]",
				"| :---", "Three hyphens:---", "[ref-link]", "][", "[^", "](USK", "](https" }) {
			assertFalse(markup + ": " + plain, plain.contains(markup));
		}
		assertFalse(html, html.contains("\t") || html.contains("\n"));
		assertEquals(23, count(html, "role=\"heading\""));
		assertEquals(3, count(html, "role=\"separator\""));
		assertEquals(1, count(html, "role=\"table\""));
		assertEquals(4, count(html, "role=\"checkbox\""));
		assertEquals(6, count(html, "<img "));
		assertEquals(4, count(html, "class=\"code\""));
		assertTrue(html, html.contains("<del>strikethrough</del>"));
		assertTrue(html, html.contains("<a href=\"/?_CHECKED_HTTP_=https://www.example.com\">https://www.example.com</a>"));
		assertTrue(html, html.contains("test@example.com") && !html.contains("mailto"));
		assertTrue(html, html.contains("[Link](#)"));
		assertTrue(html, html.contains("<span class=\"footnotes\">") && html.contains("id=\"m1-fn-2\""));
		// Raw HTML is text.
		assertTrue(html, html.contains("&lt;img src=") && html.contains("&lt;kbd&gt;Ctrl&lt;/kbd&gt;") && html.contains("H&lt;sub&gt;2&lt;/sub&gt;O"));
		assertFalse(html, html.contains("<kbd") || html.contains("<sub") || html.contains("<sup>"));
	}

	/**
	 * The CSS of the elements of the text is under ".freetalk .content", the span of {@link ThreadPage#addContentNode(HTMLNode)}, which
	 * both the thread page and the preview of a new message use: under ".message .body" it would only apply to the thread page.
	 */
	@Test public void testCSSAppliesToThePreview() throws IOException {
		final File css = new File(NoInlineStylesTest.findPages(), "css/freetalk.css");
		final String rules = new String(Files.readAllBytes(css.toPath()), "UTF-8");
		assertFalse(rules.contains(".body .content"));
		for(final String cssClass : new String[] { "quote", "code", "heading", "heading-1", "heading-6", "rule", "list", "list-item", "marker",
				"item", "task", "table-box", "table", "row", "cell", "align-center", "footnotes", "footnote-ref" }) {
			assertTrue(cssClass, rules.matches("(?s).*\\n\\.freetalk \\.content (\\.[a-z-]+ )*\\." + cssClass + "[ .{].*"));
		}
		assertTrue(rules.contains("\n.freetalk .content {"));
		assertEquals("<span class=\"content\"></span>", ThreadPage.addContentNode(new HTMLNode("div")).generate());
	}

	private static int count(String s, String part) {
		int count = 0;
		for(int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + part.length()))
			++count;
		return count;
	}

	/** No HTML of the text, and no link to an unknown scheme, gets into the page. */
	@Test public void testSafety() {
		assertEquals("&lt;script&gt;alert(1)&lt;/script&gt;", body(render("<script>alert(1)</script>")));
		assertEquals("[x](javascript:alert(1))", body(render("[x](javascript:alert(1))")));
		assertEquals("&lt;javascript:alert(1)&gt;", body(render("<javascript:alert(1)>")));
		assertEquals("![x](javascript:alert(1))", body(render("![x](javascript:alert(1))", viewer(true))));
		assertEquals("<a href=\"/KSK@a%22%3e\">&quot;&gt;&lt;b&gt;</a>", body(render("[\"><b>](KSK@a\">)")));
		final String html = render("[\"><img src=x>](http://example.org/\"onmouseover=\"x)");
		assertFalse(html, html.contains("<img"));
		assertFalse(html, html.contains("\"onmouseover"));
	}

	/** An element which the parser would not make, as a link to another scheme, is shown as text. */
	@Test public void testRendererChecksTheURI() {
		final Quoting.TextElement link = new Quoting.TextElement(Quoting.TextElementType.Link);
		link.mAttributes.put("uri", "javascript:alert(1)");
		final HTMLNode content = new HTMLNode("span");
		ThreadPage.elementsToHTML(content, Arrays.asList(link), null, null);
		assertEquals("<span>javascript:alert(1)</span>", content.generate());
	}

	@Test public void testImages() {
		assertEquals("<img src=\"/KSK@cat.png\" alt=\"A cat\" loading=\"lazy\" />", body(render("![A cat](KSK@cat.png)", viewer(true))));
		assertEquals("<a href=\"/KSK@cat.png\">A cat</a>", body(render("![A cat](KSK@cat.png)", viewer(false))));
		assertEquals("<a href=\"/KSK@cat.png\"><abbr title=\"KSK@cat.png\">KSK@cat.png</abbr></a>", body(render("![](KSK@cat.png)")));
		// Never an image from the web, which would tell the site who reads the message.
		assertEquals("<a href=\"/?_CHECKED_HTTP_=http://example.org/a.png\">x</a>",
			body(render("![x](http://example.org/a.png)", viewer(true))));
	}

	private static final String CHK = "CHK@HdV8T8CQTH0~Xny1MKjecVqPmMq8s~M7YswzkMhRCZw,TxAZebnkrxH0ziyHQqoQocB1ZRQ5RVd6iI47fNf4LHs,AAMC--8/cat.png";
	private static final String SSK = "SSK@nwa8lHa271k2QvJ8aa0Ov7IHAV-DFOCFgmDt3X6BpCI,DuQSUZiI~agF8c-6tjsFFGuZ8eICrzWCILB60nT8KKo,AQACAAE/site-1/cat.png";
	private static final String USK = "USK@nwa8lHa271k2QvJ8aa0Ov7IHAV-DFOCFgmDt3X6BpCI,DuQSUZiI~agF8c-6tjsFFGuZ8eICrzWCILB60nT8KKo,AQACAAE/site/1/cat.png";

	/** An image is inserted from every kind of Freenet key, also written with the "freenet:" prefix. */
	@Test public void testImagesFromFreenetKeys() throws MalformedURLException {
		for(final String key : new String[] { CHK, SSK, USK, "KSK@cat.png" }) {
			final String expected = "<img src=\"/" + new FreenetURI(key).toString() + "\" alt=\"x\" loading=\"lazy\" />";
			assertEquals(key, expected, body(render("![x](" + key + ")", viewer(true))));
			assertEquals(key, expected, body(render("![x](freenet:" + key + ")", viewer(true))));
		}
	}

	/** A key with ".." would be the address of another page of the node, which an image opens without a click: it is shown as text. */
	@Test public void testKeysWhichLeadOutOfThemselves() {
		for(final String key : new String[] { "KSK@a/../../Freetalk/LogOut", "KSK@a/%2e%2e/.%2E/Freetalk/LogOut", CHK + "/../../../config/" }) {
			for(final String prefix : new String[] { "", "freenet:" }) {
				final String uri = prefix + key;
				for(final OwnIdentity viewer : new OwnIdentity[] { viewer(false), viewer(true) }) {
					assertEquals("x (" + uri + ")", body(render("![x](" + uri + ")", viewer)));
					assertEquals("x (" + uri + ")", body(render("[x](" + uri + ")", viewer)));
					assertEquals("x (" + uri + ")", body(render("[x][r]\n\n[r]: " + uri, viewer)));
					assertEquals(uri, body(render("<" + uri + ">", viewer)));
					assertEquals("<a href=\"/KSK@b\">x</a>", body(render("[![x](" + uri + ")](KSK@b)", viewer)));
					for(final String text : new String[] { uri, "> " + uri, "- " + uri, "x[^1]\n\n[^1]: " + uri, "a | b\n---|---\n" + uri + " | ![x](" + uri + ")" }) {
						final String html = body(render(text, viewer));
						assertFalse(text + ": " + html, html.contains("LogOut\"") || html.contains("config/\"") || html.contains("<img"));
					}
				}
			}
		}
		// Dots in names are usual
		assertEquals("<img src=\"/KSK@a/...b../.c\" alt=\"x\" loading=\"lazy\" />", body(render("![x](KSK@a/...b../.c)", viewer(true))));
	}

	/** A newsreader quotes the lines with the attachments, see FreetalkNNTPArticle: They are text and links in the reply. */
	@Test public void testQuotedAttachmentLines() {
		final String html = body(render("> text\n>\n> Attachments:\n> - cat.png (5 bytes)\n> KSK@cat.png\n> - config (0 bytes)\n> KSK@a/../../config/\n\nreply", viewer(true)));
		assertTrue(html, html.contains("cat.png (5 bytes)") && html.contains("<a href=\"/KSK@cat.png\">") && html.endsWith("reply"));
		assertFalse(html, html.contains("<img") || html.contains("href=\"/KSK@a/"));
	}

	/** No image is ever inserted from outside Freenet, nor from another scheme, whatever the setting of the viewer. */
	@Test public void testNoImageFromOutsideFreenet() {
		for(final String uri : new String[] { "http://example.org/a.png", "https://example.org/a.png", "//example.org/a.png",
				"ftp://example.org/a.png", "file:///etc/passwd", "data:image/png;base64,AAAA", "/KSK@cat.png", "a.png" }) {
			final String html = render("![x](" + uri + ")", viewer(true));
			assertFalse(uri + ": " + html, html.contains("<img"));
		}
	}

	/**
	 * HTML in the text is shown as text: it never becomes an element of the page. A Freenet key in it is still linked, as anywhere
	 * in the text, but an img tag with a Freenet key does not insert the image.
	 */
	@Test public void testNoRawHTML() {
		for(final String text : new String[] { "<img src=\"/" + CHK + "\">", "<a href=\"http://example.org/\">x</a>", "<iframe src=\"/" + CHK + "\">",
				"<b onmouseover=\"alert(1)\">x</b>", "<style>body{display:none}</style>", "<!-- x -->" }) {
			final String html = body(render(text, viewer(true)));
			assertFalse(text + ": " + html, html.contains("<img") || html.contains("<iframe") || html.contains("<b ")
				|| html.contains("<style") || html.contains("<!--") || html.contains("example.org/\">"));
			assertTrue(text + ": " + html, html.startsWith("&lt;"));
		}
		// An entity is decoded into text, which is escaped.
		assertEquals("&lt;b&gt;", body(render("&lt;b&gt;")));
		assertEquals("&amp;lt;b&amp;gt;", body(render("\\&lt;b\\&gt;")));
	}
}
