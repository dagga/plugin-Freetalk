/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import freenet.support.api.Bucket;
import freenet.support.api.HTTPRequest;

/**
 * Reads a form with files, "multipart/form-data", see RFC 7578.
 *
 * {@link HTTPRequest} cannot be used for them: If several files were chosen in one field, it only keeps the last one without telling it. And if the
 * line with the name of a file is longer than 200 bytes, which are about 50 Japanese characters, it stops and all fields after the file are
 * missing. It is still good for the fields before the files.
 */
final class MultipartReader {

	/** Gets the parts in their order in the form. */
	interface Handler {
		/** @param value Is cut if it is very long. */
		void onField(String name, String value);

		/**
		 * @param filename As the browser sent it: Can contain a path.
		 * @param content Does not have to be read completely.
		 */
		void onFile(String name, String filename, InputStream content) throws IOException;
	}

	private static final int MAX_HEADER_SIZE = 16 * 1024;

	/** For buttons, hidden fields and the keys of files. */
	private static final int MAX_FIELD_SIZE = 64 * 1024;

	private static final Pattern BOUNDARY = Pattern.compile("(?i);\\s*boundary=(?:\"([^\"]+)\"|([^\\s;\"]+))");

	private final InputStream mInput;

	/** What separates the parts. */
	private final byte[] mDelimiter;

	private final byte[] mBuffer = new byte[64 * 1024];

	/** What was not read yet is in {@link #mBuffer} from here to {@link #mEnd}. */
	private int mPosition = 0;

	private int mEnd;

	private MultipartReader(InputStream input, String boundary) {
		mInput = input;
		mDelimiter = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
		// The first delimiter has no line break before it
		mBuffer[0] = '\r';
		mBuffer[1] = '\n';
		mEnd = 2;
	}

	/** Does nothing if the request is not such a form. */
	static void read(HTTPRequest request, Handler handler) throws IOException {
		final Bucket data = request.getRawData();
		if(data == null)
			return;
		final InputStream input = data.getInputStream();
		try {
			read(input, request.getHeader("content-type"), handler);
		} finally {
			input.close();
		}
	}

	/** @throws IOException If the form is not complete. */
	static void read(InputStream input, String contentType, Handler handler) throws IOException {
		if(contentType == null || !contentType.toLowerCase().startsWith("multipart/form-data"))
			return;
		final Matcher boundary = BOUNDARY.matcher(contentType);
		if(!boundary.find())
			throw new IOException("No boundary");
		final MultipartReader reader = new MultipartReader(input, boundary.group(1) != null ? boundary.group(1) : boundary.group(2));
		while(reader.nextPart())
			reader.readPart(handler);
	}

	/** Reads more into the buffer, whose unread part must not fill it. */
	private void fill() throws IOException {
		System.arraycopy(mBuffer, mPosition, mBuffer, 0, mEnd - mPosition);
		mEnd -= mPosition;
		mPosition = 0;
		final int length = mInput.read(mBuffer, mEnd, mBuffer.length - mEnd);
		if(length <= 0)
			throw new EOFException("The form is not complete");
		mEnd += length;
	}

	private int read() throws IOException {
		if(mPosition == mEnd)
			fill();
		return mBuffer[mPosition++] & 0xFF;
	}

	/** Skips the rest of the current part. @return False if it was the last one. */
	private boolean nextPart() throws IOException {
		final InputStream rest = new Content();
		final byte[] buffer = new byte[8 * 1024];
		while(rest.read(buffer) != -1) { }
		mPosition += mDelimiter.length;

		final int first = read();
		if(first == '-')
			return false;
		for(int c = first; c != '\n'; c = read()) { }
		return true;
	}

	private void readPart(Handler handler) throws IOException {
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		String disposition = null;
		while(true) {
			bytes.reset();
			for(int c = read(); c != '\n'; c = read()) {
				if(bytes.size() >= MAX_HEADER_SIZE)
					throw new IOException("The header is too long");
				bytes.write(c);
			}
			// The form tells the browser to use UTF-8
			final String line = new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
			if(line.isEmpty())
				break;
			if(line.toLowerCase().startsWith("content-disposition:"))
				disposition = line;
		}
		final String name = getParameter(disposition, "name");
		if(name == null)
			return;
		final String filename = getParameter(disposition, "filename");
		final InputStream content = new Content();
		if(filename != null) {
			handler.onFile(name, filename, content);
			return;
		}

		final byte[] value = new byte[MAX_FIELD_SIZE];
		int size = 0;
		int length;
		while(size < value.length && (length = content.read(value, size, value.length - size)) != -1)
			size += length;
		handler.onField(name, new String(value, 0, size, StandardCharsets.UTF_8));
	}

	/** Browsers escape a quote, and only it and line breaks, as in an URL. Old ones use a backslash. */
	static String getParameter(String disposition, String name) {
		if(disposition == null)
			return null;
		final Matcher start = Pattern.compile("(?i);\\s*" + name + "=\"").matcher(disposition);
		if(!start.find())
			return null;
		int end = start.end();
		while(end < disposition.length() && (disposition.charAt(end) != '"' || (disposition.charAt(end - 1) == '\\' && end + 1 < disposition.length())))
			++end;
		return disposition.substring(start.end(), end).replace("\\\"", "\"").replace("%22", "\"").replace("%0D", "\r").replace("%0A", "\n");
	}

	/** The rest of the current part, up to the delimiter. */
	private final class Content extends InputStream {

		/** Up to here {@link #mBuffer} was searched and does not contain the start of a delimiter. Only valid until the next {@link #fill()}. */
		private int mSafeEnd = mPosition;

		private boolean mIsDelimiterNext = false;

		@Override public int read() throws IOException {
			final byte[] result = new byte[1];
			return read(result, 0, 1) != -1 ? result[0] & 0xFF : -1;
		}

		@Override public int read(byte[] target, int offset, int length) throws IOException {
			if(length == 0)
				return 0;
			while(mPosition == mSafeEnd) {
				if(mIsDelimiterNext)
					return -1;
				search();
				if(mPosition == mSafeEnd && !mIsDelimiterNext) {
					fill();
					mSafeEnd = mPosition;
				}
			}
			final int result = Math.min(length, mSafeEnd - mPosition);
			System.arraycopy(mBuffer, mPosition, target, offset, result);
			mPosition += result;
			return result;
		}

		private void search() {
			int i = mPosition;
			for(; i + mDelimiter.length <= mEnd; ++i) {
				int matching = 0;
				while(matching < mDelimiter.length && mBuffer[i + matching] == mDelimiter[matching])
					++matching;
				if(matching == mDelimiter.length) {
					mIsDelimiterNext = true;
					break;
				}
			}
			mSafeEnd = i;
		}
	}
}
