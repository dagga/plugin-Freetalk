/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.Test;

public final class MultipartReaderTest {

	private static final String BOUNDARY = "----WebKitFormBoundaryAbC";

	/** Creates a form as a browser does. */
	static final class Form {
		private final ByteArrayOutputStream mData = new ByteArrayOutputStream();

		private Form write(String text) {
			final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
			mData.write(bytes, 0, bytes.length);
			return this;
		}

		Form field(String name, String value) {
			return write("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
		}

		Form file(String name, String filename, byte[] content) {
			write("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"\r\n"
				+ "Content-Type: image/png\r\n\r\n");
			mData.write(content, 0, content.length);
			return write("\r\n");
		}

		byte[] end() {
			return write("--" + BOUNDARY + "--\r\n").mData.toByteArray();
		}

		static String getContentType() {
			return "multipart/form-data; boundary=" + BOUNDARY;
		}
	}

	private final List<String> mParts = new ArrayList<String>();
	private final List<byte[]> mContents = new ArrayList<byte[]>();

	private void read(InputStream input, String contentType, final boolean readFiles) throws IOException {
		MultipartReader.read(input, contentType, new MultipartReader.Handler() {
			@Override public void onField(String name, String value) {
				mParts.add(name + "=" + value);
			}

			@Override public void onFile(String name, String filename, InputStream content) throws IOException {
				mParts.add(name + ":" + filename);
				final ByteArrayOutputStream result = new ByteArrayOutputStream();
				if(readFiles) {
					for(int c = content.read(); c != -1; c = content.read())
						result.write(c);
				}
				mContents.add(result.toByteArray());
			}
		});
	}

	private void read(byte[] form) throws IOException {
		read(new ByteArrayInputStream(form), Form.getContentType(), true);
	}

	/** {@link freenet.support.api.HTTPRequest} would only keep the second file, and lose the fields after a long name. */
	@Test public void testSeveralFilesOfOneField() throws Exception {
		final StringBuilder longName = new StringBuilder();
		for(int i = 0; i < 80; ++i)
			longName.append('\u5199');
		read(new Form().field("Hidden", "1").field("Hidden", "2").file("Files", "a; b=c: d.png", new byte[] { 1 })
			.file("Files", longName + ".png", new byte[] { 2 }).field("Button", "\u00e9").end());
		assertEquals(Arrays.asList("Hidden=1", "Hidden=2", "Files:a; b=c: d.png", "Files:" + longName + ".png", "Button=\u00e9"), mParts);
		assertArrayEquals(new byte[] { 1 }, mContents.get(0));
		assertArrayEquals(new byte[] { 2 }, mContents.get(1));
	}

	@Test public void testNothingChosen() throws Exception {
		read(new Form().file("Files", "", new byte[0]).field("Button", "").end());
		assertEquals(Arrays.asList("Files:", "Button="), mParts);
		assertEquals(0, mContents.get(0).length);
	}

	/** Contents of all lengths around the size of the buffer, which contain parts of the delimiter, and an input which returns few bytes. */
	@Test public void testContents() throws Exception {
		final Random random = new Random(1);
		final byte[] almostDelimiter = ("\r\n--" + BOUNDARY.substring(0, BOUNDARY.length() - 1)).getBytes(StandardCharsets.US_ASCII);
		for(int size = 64 * 1024 - 150; size < 64 * 1024 + 50; ++size) {
			final byte[] content = new byte[size];
			for(int i = 0; i < size; ++i)
				content[i] = (byte)random.nextInt('C'); // Without the last character of the delimiter, so it is never complete
			for(int i = 0; i < 5; ++i)
				System.arraycopy(almostDelimiter, 0, content, random.nextInt(size - almostDelimiter.length), almostDelimiter.length);
			System.arraycopy(almostDelimiter, 0, content, size - almostDelimiter.length, almostDelimiter.length);
			mParts.clear();
			mContents.clear();
			final boolean isSlow = size % 2 == 0;
			read(new ByteArrayInputStream(new Form().file("Files", "1", content).file("Files", "2", content).end()) {
				@Override public synchronized int read(byte[] target, int offset, int length) {
					return super.read(target, offset, isSlow ? Math.min(length, 1 + random.nextInt(5000)) : length);
				}
			}, Form.getContentType(), true);
			assertArrayEquals(content, mContents.get(0));
			assertArrayEquals(content, mContents.get(1));
		}
	}

	/** For example because it is too large */
	@Test public void testFileWhichIsNotRead() throws Exception {
		read(new ByteArrayInputStream(new Form().file("Files", "1", new byte[200000]).field("Button", "x").end()), Form.getContentType(), false);
		assertEquals(Arrays.asList("Files:1", "Button=x"), mParts);
	}

	/** It must not be taken for a complete file. */
	@Test public void testIncompleteForm() throws Exception {
		final byte[] form = new Form().field("Field", "x").file("Files", "1", new byte[1000]).end();
		for(int size : new int[] { 0, 10, 60, 150, 500, form.length - BOUNDARY.length() - 10, form.length - 5 }) {
			try {
				read(Arrays.copyOf(form, size));
				fail("Size: " + size);
			} catch(IOException e) { }
		}
	}

	@Test public void testOtherForms() throws Exception {
		read(new ByteArrayInputStream(new byte[5]), null, true);
		read(new ByteArrayInputStream(new byte[5]), "application/x-www-form-urlencoded", true);
		assertEquals(0, mParts.size());
		read(new ByteArrayInputStream("--a b\r\ncontent-disposition: form-data; name=\"x\"\r\n\r\ny\r\n--a b--".getBytes(StandardCharsets.UTF_8)),
			"Multipart/Form-Data; charset=utf-8; boundary=\"a b\"", true);
		assertEquals(Arrays.asList("x=y"), mParts);
	}

	@Test public void testParameters() {
		assertEquals("a\"b\"", MultipartReader.getParameter("Content-Disposition: form-data; name=\"x\"; filename=\"a%22b\\\"\"", "filename"));
		assertEquals("C:\\", MultipartReader.getParameter("Content-Disposition: form-data; name=\"x\"; filename=\"C:\\\"", "filename"));
		assertEquals("x", MultipartReader.getParameter("Content-Disposition: form-data; filename=\"y\"; name=\"x\"", "name"));
		assertEquals(null, MultipartReader.getParameter("Content-Disposition: form-data; filename=\"y\"", "name"));
		assertEquals(null, MultipartReader.getParameter(null, "name"));
	}
}
