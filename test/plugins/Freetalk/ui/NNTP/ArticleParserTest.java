package plugins.Freetalk.ui.NNTP;

import static org.junit.Assert.*;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;

import org.junit.Test;

/** Tests the body of the articles which newsreaders post, see {@link ArticleParser#parseMessage(ByteBuffer)}. */
public final class ArticleParserTest {

	private static ArticleParser parse(String article) {
		final ArticleParser parser = new ArticleParser();
		assertTrue(parser.parseMessage(ByteBuffer.wrap(article.getBytes(Charset.forName("UTF-8")))));
		return parser;
	}

	private static final String HEAD =
		"From: nick@nU16TNCS7~isPTa9gw6nF8c3lQpJGFHA2KwTToMJuNk.freetalk\r\n" +
		"Newsgroups: en.test\r\n" +
		"Subject: Re: Test\r\n" +
		"\r\n";

	/**
	 * The "&gt;" quotes of newsreaders are the quotes of Markdown: the body is kept as it is, with its blank lines, indentation and
	 * attribution line, only with the line breaks of Freetalk.
	 */
	@Test public void testQuotesAreKept() {
		final ArticleParser parser = parse(HEAD +
			"Someone wrote:\r\n" +
			"> quoted\r\n" +
			">> quoted twice\r\n" +
			"\r\n" +
			"    code\r\n" +
			"*reply*\r\n");

		assertEquals("Someone wrote:\n> quoted\n>> quoted twice\n\n    code\n*reply*\n", parser.getText());
	}

	/** Nothing is converted to BBCode anymore. */
	@Test public void testNoBBCode() {
		final String text = parse(HEAD + "> a\n> b\nc\n").getText();
		assertEquals("> a\n> b\nc\n", text);
		assertFalse(text, text.contains("[quote]"));
	}
}
