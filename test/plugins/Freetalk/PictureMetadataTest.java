/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;

import org.junit.Test;

import plugins.Freetalk.PictureMetadata.UnreadablePictureException;

public final class PictureMetadataTest {

	/** Is part of everything which must be removed. */
	private static final String SECRET = "SECRET 48.8584 N 2.2945 E";

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.ISO_8859_1);
	}

	private static String text(byte[] data) {
		return new String(data, StandardCharsets.ISO_8859_1);
	}

	private static byte[] join(byte[]... parts) {
		final ByteArrayOutputStream result = new ByteArrayOutputStream();
		for(byte[] part : parts)
			result.write(part, 0, part.length);
		return result.toByteArray();
	}

	private static byte[] remove(byte[] file, String mimeType) throws Exception {
		final ByteArrayOutputStream output = new ByteArrayOutputStream();
		PictureMetadata.remove(new ByteArrayInputStream(file), mimeType, output);
		return output.toByteArray();
	}

	private static BufferedImage createImage() {
		final BufferedImage image = new BufferedImage(97, 61, BufferedImage.TYPE_INT_RGB);
		final Graphics2D graphics = image.createGraphics();
		graphics.setPaint(new GradientPaint(0, 0, Color.RED, 97, 61, Color.CYAN));
		graphics.fillRect(0, 0, 97, 61);
		graphics.drawString("abc", 10, 30);
		graphics.dispose();
		return image;
	}

	private static byte[] createJPEG(boolean isProgressive) throws Exception {
		final ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		final ImageWriteParam parameters = writer.getDefaultWriteParam();
		if(isProgressive)
			parameters.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
		final ByteArrayOutputStream result = new ByteArrayOutputStream();
		writer.setOutput(ImageIO.createImageOutputStream(result));
		writer.write(null, new IIOImage(createImage(), null, null), parameters);
		((javax.imageio.stream.ImageOutputStream)writer.getOutput()).close();
		writer.dispose();
		return result.toByteArray();
	}

	private static byte[] createPNG() throws Exception {
		final ByteArrayOutputStream result = new ByteArrayOutputStream();
		ImageIO.write(createImage(), "png", result);
		return result.toByteArray();
	}

	private static void assertSamePicture(byte[] expected, byte[] actual) throws Exception {
		final BufferedImage first = ImageIO.read(new ByteArrayInputStream(expected)), second = ImageIO.read(new ByteArrayInputStream(actual));
		assertEquals(first.getWidth(), second.getWidth());
		assertEquals(first.getHeight(), second.getHeight());
		assertArrayEquals(first.getRGB(0, 0, first.getWidth(), first.getHeight(), null, 0, first.getWidth()),
			second.getRGB(0, 0, second.getWidth(), second.getHeight(), null, 0, second.getWidth()));
	}

	/** As a camera does: The orientation is between other entries, and the texts are after the directory. */
	private static byte[] createExif(ByteOrder order, int orientation) {
		final ByteBuffer exif = ByteBuffer.allocate(100).order(order);
		exif.put(bytes(order == ByteOrder.BIG_ENDIAN ? "MM" : "II")).putShort((short)42).putInt(10).putShort((short)0);
		exif.putShort((short)2);
		exif.putShort((short)0x010F).putShort((short)2).putInt(SECRET.length()).putInt(50);
		exif.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)orientation).putShort((short)0);
		exif.putInt(0);
		exif.position(50);
		exif.put(bytes(SECRET));
		return exif.array();
	}

	private static byte[] segment(int marker, byte[]... contents) {
		final byte[] content = join(contents);
		return join(new byte[] { (byte)0xFF, (byte)marker, (byte)((content.length + 2) >> 8), (byte)(content.length + 2) }, content);
	}

	/** Adds segments after the first two bytes. */
	private static byte[] insert(byte[] jpeg, byte[]... segments) {
		return join(Arrays.copyOf(jpeg, 2), join(segments), Arrays.copyOfRange(jpeg, 2, jpeg.length));
	}

	private static byte[] chunk(String type, byte[] content) {
		final byte[] typeAndContent = join(bytes(type), content);
		final CRC32 checksum = new CRC32();
		checksum.update(typeAndContent, 0, typeAndContent.length);
		return join(ByteBuffer.allocate(4).putInt(content.length).array(), typeAndContent,
			ByteBuffer.allocate(4).putInt((int)checksum.getValue()).array());
	}

	private static byte[] webPChunk(String type, byte[] content) {
		return join(bytes(type), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(content.length).array(), content,
			new byte[content.length % 2]);
	}

	private static byte[] webP(byte[]... chunks) {
		final byte[] content = join(bytes("WEBP"), join(chunks));
		return join(bytes("RIFF"), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(content.length).array(), content);
	}

	private static void assertUnreadable(byte[] file, String mimeType) throws Exception {
		try {
			remove(file, mimeType);
			fail();
		} catch(UnreadablePictureException e) { }
	}

	@Test public void testJPEG() throws Exception {
		for(boolean isProgressive : new boolean[] { false, true }) {
			final byte[] original = createJPEG(isProgressive);
			final byte[] profile = segment(0xE2, bytes("ICC_PROFILE\0"), new byte[] { 1, 1, 1, 2, 3 });
			final byte[] file = join(insert(original,
				segment(0xE1, bytes("Exif\0\0"), createExif(ByteOrder.LITTLE_ENDIAN, 1)),
				segment(0xE1, bytes("http://ns.adobe.com/xap/1.0/\0" + SECRET)),
				segment(0xE0, bytes("JFXX\0" + SECRET)), segment(0xE2, bytes("MPF\0" + SECRET)),
				profile, segment(0xED, bytes("Photoshop 3.0\0" + SECRET)), segment(0xFE, bytes(SECRET))),
				bytes(SECRET)); // Motion photo
			final byte[] result = remove(file, "image/jpeg");
			assertFalse(text(result).contains("SECRET"));
			assertFalse(text(result).contains("Exif"));
			assertTrue(text(result).contains(text(profile)));
			assertEquals("Nothing else is removed", original.length + profile.length, result.length);
			assertSamePicture(original, result);
			assertArrayEquals("Nothing to remove", result, remove(result, "image/jpeg"));
		}
	}

	/** The metadata can also be between the parts of a progressive picture. */
	@Test public void testJPEGMetadataBetweenScans() throws Exception {
		final byte[] original = createJPEG(true);
		int lastScan = original.length - 2;
		while(original[lastScan] != (byte)0xFF || original[lastScan + 1] != (byte)0xDA)
			--lastScan;
		final byte[] file = join(Arrays.copyOf(original, lastScan), segment(0xFE, bytes(SECRET)),
			Arrays.copyOfRange(original, lastScan, original.length));
		assertArrayEquals(original, remove(file, "image/jpeg"));
	}

	@Test public void testJPEGOrientation() throws Exception {
		final byte[] original = createJPEG(false);
		for(ByteOrder order : new ByteOrder[] { ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN }) {
			final byte[] result = remove(insert(original, segment(0xE1, bytes("Exif\0\0"), createExif(order, 6))), "image/jpeg");
			assertFalse(text(result).contains("SECRET"));
			assertEquals("MM\0*\0\0\0\u0008\0\u0001\u0001\u0012\0\u0003\0\0\0\u0001\0\u0006\0\0\0\0\0\0",
				text(result).substring(12, 12 + 26));
			assertArrayEquals("It can be read again", result, remove(result, "image/jpeg"));
			assertSamePicture(original, result);
		}
	}

	/** Metadata which are damaged are removed, too. */
	@Test public void testDamagedExif() throws Exception {
		final byte[] original = createJPEG(false);
		final byte[] exif = createExif(ByteOrder.BIG_ENDIAN, 6);
		for(int size = 0; size < 36; ++size)
			assertArrayEquals(original, remove(insert(original, segment(0xE1, bytes("Exif\0\0"), Arrays.copyOf(exif, size))), "image/jpeg"));
		exif[4] = (byte)0xFF; // The offset
		assertArrayEquals(original, remove(insert(original, segment(0xE1, bytes("Exif\0\0"), exif)), "image/jpeg"));
		assertArrayEquals(original, remove(insert(original,
			segment(0xE1, bytes("Exif\0\0"), createExif(ByteOrder.BIG_ENDIAN, 9))), "image/jpeg"));
	}

	/** The preview can show what was cut off. */
	@Test public void testJFIFPreview() throws Exception {
		final byte[] jfif = segment(0xE0, bytes("JFIF\0"), new byte[] { 1, 2, 0, 0, 1, 0, 1, 1, 9 }, bytes("SECRET preview of 27 bytes."));
		final byte[] result = remove(join(new byte[] { (byte)0xFF, (byte)0xD8 }, jfif, new byte[] { (byte)0xFF, (byte)0xD9 }), "image/jpeg");
		assertArrayEquals(join(new byte[] { (byte)0xFF, (byte)0xD8 }, segment(0xE0, bytes("JFIF\0"), new byte[] { 1, 2, 0, 0, 1, 0, 1, 0, 0 }),
			new byte[] { (byte)0xFF, (byte)0xD9 }), result);
	}

	@Test public void testPNG() throws Exception {
		final byte[] original = createPNG();
		final int afterHeader = 8 + 25;
		final byte[] kept = join(chunk("pHYs", new byte[9]), chunk("gAMA", new byte[] { 0, 0, 0x70, 0 }));
		final byte[] file = join(Arrays.copyOf(original, afterHeader), kept, chunk("tEXt", bytes("Comment\0" + SECRET)),
			chunk("iTXt", bytes("XML:com.adobe.xmp\0" + SECRET)), chunk("zTXt", bytes(SECRET)), chunk("tIME", new byte[7]),
			chunk("eXIf", createExif(ByteOrder.LITTLE_ENDIAN, 1)), chunk("prVt", bytes(SECRET)),
			Arrays.copyOfRange(original, afterHeader, original.length), bytes(SECRET));
		final byte[] expected = join(Arrays.copyOf(original, afterHeader), kept, Arrays.copyOfRange(original, afterHeader, original.length));
		assertArrayEquals(expected, remove(file, "image/png"));
		assertSamePicture(original, expected);

		final byte[] rotated = remove(join(Arrays.copyOf(original, afterHeader), chunk("eXIf", createExif(ByteOrder.LITTLE_ENDIAN, 8)),
			Arrays.copyOfRange(original, afterHeader, original.length)), "image/png");
		assertFalse(text(rotated).contains("SECRET"));
		assertEquals(original.length + 12 + 26, rotated.length);
		assertArrayEquals(rotated, remove(rotated, "image/png"));
		assertSamePicture(original, rotated);
	}

	@Test public void testWebP() throws Exception {
		final byte[] picture = webPChunk("VP8 ", new byte[] { 1, 2, 3, 4, 5 }), profile = webPChunk("ICCP", new byte[] { 6, 7 });
		final byte[] frame = new byte[16];
		final byte[] file = join(webP(webPChunk("VP8X", new byte[] { 0x2C, 0, 0, 0, 1, 0, 0, 1, 0, 0 }), profile, picture,
			webPChunk("ANMF", join(frame, picture, webPChunk("abcd", bytes(SECRET)))),
			webPChunk("EXIF", createExif(ByteOrder.LITTLE_ENDIAN, 3)), webPChunk("XMP ", bytes(SECRET)), webPChunk("abcd", bytes(SECRET))),
			bytes(SECRET));
		final byte[] exif = Arrays.copyOf(bytes("MM\0*\0\0\0\u0008\0\u0001\u0001\u0012\0\u0003\0\0\0\u0001\0\u0003\0\0\0\0\0\0"), 100);
		final byte[] junk = webPChunk("JUNK", new byte[SECRET.length()]);
		assertArrayEquals(webP(webPChunk("VP8X", new byte[] { 0x28, 0, 0, 0, 1, 0, 0, 1, 0, 0 }), profile, picture,
			webPChunk("ANMF", join(frame, picture, junk)), webPChunk("EXIF", exif), junk, junk), remove(file, "image/webp"));

		final byte[] simple = webP(webPChunk("VP8L", new byte[] { 1, 2, 3 }));
		assertArrayEquals(simple, remove(simple, "image/webp"));
	}

	@Test public void testOtherFiles() throws Exception {
		for(String text : new String[] { "", "a", "RIFF1234WAVE" + SECRET, "GIF89a" + SECRET })
			assertEquals(text, text(remove(bytes(text), "application/octet-stream")));
		final byte[] large = new byte[100000];
		Arrays.fill(large, (byte)7);
		assertArrayEquals(large, remove(large, "video/mp4"));
	}

	/** The name does not matter if the content is known. */
	@Test public void testWrongName() throws Exception {
		final byte[] original = createJPEG(false);
		assertArrayEquals(original, remove(insert(original, segment(0xFE, bytes(SECRET))), "text/plain"));
	}

	/** Their metadata must not be published silently. */
	@Test public void testUnreadablePictures() throws Exception {
		for(String type : new String[] { "image/jpeg", "image/png", "image/webp" })
			assertUnreadable(bytes("Something else, " + SECRET), type);

		final byte[] jpeg = insert(createJPEG(false), segment(0xE1, bytes("Exif\0\0"), createExif(ByteOrder.BIG_ENDIAN, 1)));
		assertUnreadable(Arrays.copyOf(jpeg, 60), "image/jpeg");
		assertUnreadable(insert(jpeg, segment(0xF7, bytes(SECRET))), "image/jpeg");

		final byte[] png = createPNG();
		assertUnreadable(Arrays.copyOf(png, png.length - 5), "image/png");
		assertUnreadable(join(Arrays.copyOf(png, 33), chunk("CgBI", bytes(SECRET))), "image/png");
		png[8] = (byte)0xFF; // Size of the first chunk
		assertUnreadable(png, "image/png");

		final byte[] webP = webP(webPChunk("VP8L", new byte[] { 1, 2, 3, 4 }));
		assertUnreadable(Arrays.copyOf(webP, webP.length - 1), "image/webp");
		webP[16] = 100; // Size of the chunk
		assertUnreadable(webP, "image/webp");
	}

	/** Programs show the upper part of it. */
	@Test public void testIncompleteJPEG() throws Exception {
		final byte[] jpeg = createJPEG(false);
		final byte[] incomplete = Arrays.copyOf(jpeg, jpeg.length - 100);
		assertArrayEquals(incomplete, remove(incomplete, "image/jpeg"));
	}
}
