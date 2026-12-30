/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Copies a picture without the data which tells more about its author than the picture: position, date, camera and its serial number, name, programs,
 * comments, previews (which can show what was cut off), and everything after the end of the picture, for example the video of a "motion photo".
 *
 * The picture itself is copied, not compressed again. What is needed to show it correctly remains: the colour profile, and the orientation of the camera.
 *
 * Only knows JPEG, PNG and WebP. Parts of these which are not known are removed, too, because nobody can tell what they contain. If they could be needed
 * to show the picture, it is refused.
 *
 * Not done with the filters of the node, which are for the reader: They are not public, and they remove the colour profile and the orientation.
 */
public final class PictureMetadata {

	/** The file is damaged, or not what its name says. It can still contain metadata, so the user must decide. */
	public static final class UnreadablePictureException extends IOException {
		private static final long serialVersionUID = 1L;

		private UnreadablePictureException(String message) {
			super(message);
		}
	}

	private static final Set<String> TYPES = new HashSet<String>(Arrays.asList("image/jpeg", "image/png", "image/webp"));

	private static final byte[] PNG_SIGNATURE = { (byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' };

	/** Without those which must be known to show the picture. "mDCV", "cLLI" and "cICP" are for HDR, the last three for animations. */
	private static final Set<String> PNG_CHUNKS = new HashSet<String>(Arrays.asList("tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV",
		"mDCv", "cLLI", "cLLi", "bKGD", "hIST", "pHYs", "sPLT", "acTL", "fcTL", "fdAT"));

	private static final Set<String> WEBP_CHUNKS = new HashSet<String>(Arrays.asList("VP8 ", "VP8L", "ALPH", "ANIM", "ICCP"));

	private static final int WEBP_FLAG_XMP = 0x04;

	/** The orientation is always near the start. */
	private static final int MAX_EXIF_SIZE = 64 * 1024;

	private static final byte[] EXIF_HEADER = ascii("Exif\0\0");

	/** Of the result of {@link #createExif(int)}. */
	private static final int CREATED_EXIF_SIZE = 26;

	private final DataInputStream mInput;
	private final DataOutputStream mOutput;
	private final byte[] mBuffer = new byte[8 * 1024];

	private PictureMetadata(InputStream input, OutputStream output) {
		mInput = new DataInputStream(input);
		mOutput = new DataOutputStream(output);
	}

	/**
	 * @param mimeType What the name of the file says. The content decides what is done, but if they do not match the file could be damaged.
	 * @param output Gets the unchanged file if it is not a picture of a known type. Should have a buffer.
	 * @throws UnreadablePictureException The output is not complete then.
	 */
	static void remove(InputStream input, String mimeType, OutputStream output) throws IOException {
		final BufferedInputStream buffered = new BufferedInputStream(input, 64 * 1024);
		buffered.mark(16);
		final byte[] start = new byte[12];
		int length = 0;
		for(int read; length < start.length && (read = buffered.read(start, length, start.length - length)) != -1; )
			length += read;
		buffered.reset();

		final PictureMetadata picture = new PictureMetadata(buffered, output);
		try {
			if(startsWith(start, 0, new byte[] { (byte)0xFF, (byte)0xD8, (byte)0xFF }))
				picture.copyJPEG();
			else if(startsWith(start, 0, PNG_SIGNATURE))
				picture.copyPNG();
			else if(startsWith(start, 0, ascii("RIFF")) && startsWith(start, 8, ascii("WEBP")))
				picture.copyWebP();
			else if(length > 0 && TYPES.contains(mimeType))
				throw new UnreadablePictureException("Not of the type " + mimeType);
			else
				picture.copy(Long.MAX_VALUE);
		} catch(EOFException e) {
			throw new UnreadablePictureException("The end is missing");
		}
		picture.mOutput.flush();
	}

	private void copyJPEG() throws IOException {
		mInput.readUnsignedShort();
		mOutput.writeShort(0xFFD8);

		boolean hasOrientation = false;
		int marker = readJPEGMarker();
		while(marker != 0xD9) { // End of the picture
			if(marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { // Without content
				mOutput.writeShort(0xFF00 | marker);
				marker = readJPEGMarker();
				continue;
			}

			final byte[] content = new byte[Math.max(0, mInput.readUnsignedShort() - 2)];
			mInput.readFully(content);
			if(marker == 0xE0) {
				if(startsWith(content, 0, ascii("JFIF\0")) && content.length >= 14) {
					final byte[] withoutPreview = Arrays.copyOf(content, 14);
					withoutPreview[12] = withoutPreview[13] = 0; // Its width and height
					writeJPEGSegment(marker, withoutPreview);
				}
			} else if(marker == 0xE1) {
				if(startsWith(content, 0, EXIF_HEADER) && !hasOrientation) {
					final int orientation = getOrientation(content);
					if(orientation != 1) {
						writeJPEGSegment(marker, concatenate(EXIF_HEADER, createExif(orientation)));
						hasOrientation = true;
					}
				}
			} else if(marker == 0xE2) {
				if(startsWith(content, 0, ascii("ICC_PROFILE\0")))
					writeJPEGSegment(marker, content);
			} else if(marker == 0xEE) {
				if(startsWith(content, 0, ascii("Adobe")) && content.length >= 12) // How the colours are stored
					writeJPEGSegment(marker, Arrays.copyOf(content, 12));
			} else if(marker >= 0xC0 && marker <= 0xDF && marker != 0xC8 && marker != 0xD8)
				writeJPEGSegment(marker, content);
			else if(!(marker >= 0xE0 && marker <= 0xEF) && marker != 0xFE) // Data of applications, comment
				throw new UnreadablePictureException("Unknown segment: " + Integer.toHexString(marker));

			if(marker == 0xDA) {
				marker = copyJPEGScan();
				if(marker == -1)
					return;
			} else
				marker = readJPEGMarker();
		}
		mOutput.writeShort(0xFFD9);
	}

	/** Bytes which do not belong to a segment are skipped, as programs which show pictures do. */
	private int readJPEGMarker() throws IOException {
		int previous = 0;
		while(true) {
			final int current = mInput.readUnsignedByte();
			if(previous == 0xFF && current != 0xFF && current != 0)
				return current;
			previous = current;
		}
	}

	private void writeJPEGSegment(int marker, byte[] content) throws IOException {
		mOutput.writeShort(0xFF00 | marker);
		mOutput.writeShort(content.length + 2);
		mOutput.write(content);
	}

	/**
	 * Copies compressed data, in which 0xFF is followed by 0 or by a restart marker.
	 *
	 * @return The next marker. -1 if the file ends: The lower part of the picture is missing, but programs show the rest.
	 */
	private int copyJPEGScan() throws IOException {
		boolean isMarker = false;
		while(true) {
			final int current = mInput.read();
			if(current == -1)
				return -1;
			if(isMarker) {
				if(current == 0xFF)
					continue; // Can be repeated
				isMarker = false;
				if(current != 0 && !(current >= 0xD0 && current <= 0xD7))
					return current;
				mOutput.write(0xFF);
				mOutput.write(current);
			} else if(current == 0xFF)
				isMarker = true;
			else
				mOutput.write(current);
		}
	}

	private void copyPNG() throws IOException {
		mInput.readFully(new byte[PNG_SIGNATURE.length]);
		mOutput.write(PNG_SIGNATURE);

		String type;
		do {
			final int size = mInput.readInt();
			if(size < 0)
				throw new UnreadablePictureException("Illegal size of a chunk");
			type = readType();
			final boolean isNeeded = Character.isUpperCase(type.charAt(0));
			if(isNeeded && !type.equals("IHDR") && !type.equals("PLTE") && !type.equals("IDAT") && !type.equals("IEND"))
				throw new UnreadablePictureException("Unknown chunk: " + type);

			if(isNeeded || PNG_CHUNKS.contains(type)) {
				mOutput.writeInt(size);
				mOutput.write(ascii(type));
				copyFully(size + 4L); // With the checksum
			} else if(type.equals("eXIf")) {
				final int orientation = getOrientation(readStart(size));
				skipFully(4);
				if(orientation != 1)
					writePNGChunk(type, createExif(orientation));
			} else
				skipFully(size + 4L);
		} while(!type.equals("IEND"));
	}

	private void writePNGChunk(String type, byte[] content) throws IOException {
		final byte[] typeAndContent = concatenate(ascii(type), content);
		final CRC32 checksum = new CRC32();
		checksum.update(typeAndContent, 0, typeAndContent.length);
		mOutput.writeInt(content.length);
		mOutput.write(typeAndContent);
		mOutput.writeInt((int)checksum.getValue());
	}

	/**
	 * The size of the file is at its start, so what is removed is replaced by zeros in chunks of the type "JUNK", which all programs ignore. The filter of
	 * the node does the same.
	 */
	private void copyWebP() throws IOException {
		mInput.readInt();
		final long size = readLittleEndianInt();
		mInput.readInt();
		mOutput.write(ascii("RIFF"));
		writeLittleEndianInt(size);
		mOutput.write(ascii("WEBP"));
		if(size < 4)
			throw new UnreadablePictureException("Illegal size of the file");
		copyWebPChunks(size - 4, false);
	}

	/** @param isFrame True for the chunks within a frame of an animation. */
	private void copyWebPChunks(long remainingSize, boolean isFrame) throws IOException {
		while(remainingSize > 0) {
			final String type = readType();
			final long size = readLittleEndianInt();
			remainingSize -= 8 + size;
			if(remainingSize < 0)
				throw new UnreadablePictureException("Illegal size of a chunk");

			if(type.equals("VP8X") && !isFrame && size >= 1) {
				writeWebPHeader(type, size);
				mOutput.write(mInput.readUnsignedByte() & ~WEBP_FLAG_XMP);
				copyFully(size - 1);
			} else if(type.equals("ANMF") && !isFrame && size >= 16) {
				writeWebPHeader(type, size);
				copyFully(16);
				copyWebPChunks(size - 16, true);
			} else if(WEBP_CHUNKS.contains(type)) {
				writeWebPHeader(type, size);
				copyFully(size);
			} else if(type.equals("EXIF") && !isFrame && size >= CREATED_EXIF_SIZE) {
				// Always remains, because the flag for it was copied already
				writeWebPHeader(type, size);
				mOutput.write(createExif(getOrientation(readStart(size))));
				writeZeros(size - CREATED_EXIF_SIZE);
			} else {
				writeWebPHeader("JUNK", size);
				skipFully(size);
				writeZeros(size);
			}

			if(size % 2 != 0 && remainingSize > 0) {
				mInput.readByte();
				mOutput.write(0);
				--remainingSize;
			}
		}
	}

	private void writeWebPHeader(String type, long size) throws IOException {
		mOutput.write(ascii(type));
		writeLittleEndianInt(size);
	}

	private long readLittleEndianInt() throws IOException {
		return Integer.toUnsignedLong(Integer.reverseBytes(mInput.readInt()));
	}

	private void writeLittleEndianInt(long value) throws IOException {
		mOutput.writeInt(Integer.reverseBytes((int)value));
	}

	private void writeZeros(long count) throws IOException {
		for(long i = 0; i < count; ++i)
			mOutput.write(0);
	}

	private String readType() throws IOException {
		final byte[] type = new byte[4];
		mInput.readFully(type);
		return new String(type, StandardCharsets.ISO_8859_1);
	}

	/** @return The first bytes of a part of the given size. All of it is read. */
	private byte[] readStart(long size) throws IOException {
		final byte[] result = new byte[(int)Math.min(size, MAX_EXIF_SIZE)];
		mInput.readFully(result);
		skipFully(size - result.length);
		return result;
	}

	private void skipFully(long size) throws IOException {
		while(size > 0) {
			final int length = (int)Math.min(size, mBuffer.length);
			mInput.readFully(mBuffer, 0, length);
			size -= length;
		}
	}

	private void copyFully(long size) throws IOException {
		if(copy(size) != size)
			throw new EOFException();
	}

	private long copy(long maximalSize) throws IOException {
		long size = 0;
		int length;
		while(size < maximalSize && (length = mInput.read(mBuffer, 0, (int)Math.min(mBuffer.length, maximalSize - size))) != -1) {
			mOutput.write(mBuffer, 0, length);
			size += length;
		}
		return size;
	}

	/**
	 * Cameras do not rotate the picture, they only store how they were held.
	 *
	 * @param exif Has the format of a TIFF file, some programs write the header of JPEG before it.
	 * @return 1 to 8. 1 is the normal orientation, also returned if it is not known.
	 */
	private static int getOrientation(byte[] exif) {
		final int start = startsWith(exif, 0, EXIF_HEADER) ? EXIF_HEADER.length : 0;
		final ByteBuffer data = ByteBuffer.wrap(exif, start, exif.length - start).slice();
		if(data.remaining() < 8)
			return 1;
		data.order(data.get(0) == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
		final long directory = Integer.toUnsignedLong(data.getInt(4));
		if(directory + 2 > data.limit())
			return 1;
		final int count = Short.toUnsignedInt(data.getShort((int)directory));
		for(int i = 0; i < count; ++i) {
			final long entry = directory + 2 + i * 12L;
			if(entry + 12 > data.limit())
				return 1;
			if(data.getShort((int)entry) == 0x0112) {
				final int orientation = data.getShort((int)entry + 8);
				return orientation >= 1 && orientation <= 8 ? orientation : 1;
			}
		}
		return 1;
	}

	/** @return Metadata which only contains the orientation. */
	private static byte[] createExif(int orientation) {
		return ByteBuffer.allocate(CREATED_EXIF_SIZE)
			.put(ascii("MM")).putShort((short)42).putInt(8) // Header, offset of the directory
			.putShort((short)1) // Count of entries
			.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)orientation).putShort((short)0) // Type "short", 1 value
			.putInt(0) // No other directory
			.array();
	}

	private static byte[] ascii(String text) {
		return text.getBytes(StandardCharsets.ISO_8859_1);
	}

	private static byte[] concatenate(byte[] first, byte[] second) {
		final byte[] result = Arrays.copyOf(first, first.length + second.length);
		System.arraycopy(second, 0, result, first.length, second.length);
		return result;
	}

	private static boolean startsWith(byte[] data, int offset, byte[] start) {
		return data.length >= offset + start.length && Arrays.equals(Arrays.copyOfRange(data, offset, offset + start.length), start);
	}
}
