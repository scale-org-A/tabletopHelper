package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Turning an upload into the stored image (D246). */
class ImageShrinkerTest {

    // Modernizr's 1×1 WebP probes, one lossless and one lossy
    private static final String WEBP_LOSSLESS = "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==";
    private static final String WEBP_LOSSY = "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA";

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, out)).isTrue();
        return out.toByteArray();
    }

    private static BufferedImage painted(int width, int height, int type, Color colour) {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(colour);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return image;
    }

    // Like a photograph: every pixel differs from its neighbours, so PNG can't compress it and JPEG is smaller
    private static BufferedImage photo(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Random random = new Random(42);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xFF000000 | random.nextInt(0x1000000));
            }
        }
        return image;
    }

    // A PNG whose header says it is width × height, with one row of pixel data however tall it claims to be: a reader
    // that decoded it would need the claimed size in memory, so it can be refused only from the header
    private static byte[] pngClaiming(int width, int height) {
        ByteBuffer header = ByteBuffer.allocate(13);
        header.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        Deflater deflater = new Deflater();
        deflater.setInput(new byte[1 + 3]);
        deflater.finish();
        byte[] compressed = new byte[64];
        int length = deflater.deflate(compressed);
        deflater.end();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(out, "IHDR", header.array());
        chunk(out, "IDAT", java.util.Arrays.copyOf(compressed, length));
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(typeBytes);
        out.writeBytes(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    @Test
    @DisplayName("An opaque image over 4,096 px is shrunk to 4,096 on its longest side, keeping its shape; drawn in "
            + "flat colour, it stays PNG")
    void shrinksLargeOpaqueImages() throws IOException {
        byte[] upload = encode(painted(6000, 3000, BufferedImage.TYPE_INT_RGB, Color.GREEN), "png");

        EncodedImage image = ImageShrinker.shrink(upload);

        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.width()).isEqualTo(4096);
        assertThat(image.height()).isEqualTo(2048);
        BufferedImage stored = ImageIO.read(new ByteArrayInputStream(image.bytes()));
        assertThat(stored.getWidth()).isEqualTo(4096);
        assertThat(stored.getHeight()).isEqualTo(2048);
    }

    @Test
    @DisplayName("An image with a transparent pixel stays PNG, and a small one keeps its size")
    void keepsTransparencyAsPng() throws IOException {
        BufferedImage token = painted(256, 256, BufferedImage.TYPE_INT_ARGB, Color.RED);
        token.setRGB(0, 0, 0x00000000);

        EncodedImage image = ImageShrinker.shrink(encode(token, "png"));

        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.width()).isEqualTo(256);
        assertThat(image.height()).isEqualTo(256);
    }

    @Test
    @DisplayName("A photo-like PNG with an alpha channel but no transparent pixel becomes a JPEG")
    void opaqueAlphaBecomesJpeg() throws IOException {
        EncodedImage image = ImageShrinker.shrink(encode(photo(64, 32, BufferedImage.TYPE_INT_ARGB), "png"));

        assertThat(image.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    @DisplayName("A JPEG is read and stored again as a JPEG")
    void readsJpeg() throws IOException {
        EncodedImage image = ImageShrinker.shrink(encode(painted(300, 200, BufferedImage.TYPE_INT_RGB, Color.GRAY), "jpeg"));

        assertThat(image.contentType()).isEqualTo("image/jpeg");
        assertThat(image.width()).isEqualTo(300);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"lossless, " + WEBP_LOSSLESS, "lossy, " + WEBP_LOSSY})
    @DisplayName("A WebP is read through the TwelveMonkeys reader")
    void readsWebp(String kind, String base64) {
        EncodedImage image = ImageShrinker.shrink(Base64.getDecoder().decode(base64));

        assertThat(image.width()).isEqualTo(1);
        assertThat(image.height()).isEqualTo(1);
    }

    @Test
    @DisplayName("The same pixels give the same bytes and hash, so an image uploaded twice is stored once")
    void hashIsStable() throws IOException {
        byte[] upload = encode(painted(40, 40, BufferedImage.TYPE_INT_RGB, Color.ORANGE), "png");

        assertThat(ImageShrinker.shrink(upload).sha256()).isEqualTo(ImageShrinker.shrink(upload).sha256())
                .matches("[0-9a-f]{64}");
    }

    @Test
    @DisplayName("Anything but a PNG, JPEG or WebP is refused: text, a GIF, nothing")
    void refusesOtherFiles() throws IOException {
        byte[] gif = encode(painted(10, 10, BufferedImage.TYPE_INT_RGB, Color.BLACK), "gif");

        for (byte[] upload : new byte[][] {"not an image".getBytes(), gif, new byte[0]}) {
            assertThatThrownBy(() -> ImageShrinker.shrink(upload)).isInstanceOf(ValidationException.class)
                    .hasMessageContaining("PNG, JPEG or WebP");
        }
    }

    @Test
    @DisplayName("A truncated image is refused as unreadable")
    void refusesTruncatedImages() throws IOException {
        byte[] whole = encode(painted(200, 200, BufferedImage.TYPE_INT_RGB, Color.CYAN), "png");
        byte[] truncated = java.util.Arrays.copyOf(whole, whole.length / 2);

        assertThatThrownBy(() -> ImageShrinker.shrink(truncated)).isInstanceOf(ValidationException.class);
    }

    @ParameterizedTest(name = "{0}×{1} is decoded every {2} pixels")
    @CsvSource({"4096, 4096, 1", "6000, 3000, 1", "8192, 8192, 2", "12000, 9000, 3", "20000, 20000, 4",
            "32768, 100, 8"})
    @DisplayName("A large image is decoded at a fraction of its pixels, keeping 4,096 a side where the budget allows")
    void decodeStep(int width, int height, int step) {
        assertThat(ImageShrinker.decodeStep(width, height)).isEqualTo(step);
        assertThat((long) (width / step) * (height / step)).isLessThanOrEqualTo(ImageShrinker.MAX_DECODED_PIXELS);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"32769x1", "1x32769", "100000x100000"})
    @DisplayName("A PNG whose header says it is more than 32,768 px a side is refused as too large before any pixel "
            + "is decoded")
    void refusesHugeHeadersBeforeDecoding(String size) {
        String[] sides = size.split("x");
        byte[] upload = pngClaiming(Integer.parseInt(sides[0]), Integer.parseInt(sides[1]));

        assertThatThrownBy(() -> ImageShrinker.shrink(upload)).isInstanceOf(ValidationException.class)
                .hasMessageContaining("too large").hasMessageContaining("32768");
    }

    @Test
    @DisplayName("The hand-made PNG is read when its header claims a size within the limit, so the refusal above is "
            + "the size's")
    void handMadePngIsReadable() {
        EncodedImage image = ImageShrinker.shrink(pngClaiming(1, 1));

        assertThat(image.width()).isEqualTo(1);
    }

    @ParameterizedTest(name = "type {0}")
    @ValueSource(ints = {BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_BYTE_GRAY})
    @DisplayName("An image without alpha is scaled straight to RGB, whether it needs shrinking or not")
    void opaqueImagesScaleToRgb(int type) {
        assertThat(ImageShrinker.scaleToFit(painted(5000, 100, type, Color.GRAY), 4096).getType())
                .isEqualTo(BufferedImage.TYPE_INT_RGB);
        assertThat(ImageShrinker.scaleToFit(painted(50, 100, type, Color.GRAY), 4096).getType())
                .isEqualTo(BufferedImage.TYPE_INT_RGB);
    }

    @ParameterizedTest(name = "type {0}")
    @ValueSource(ints = {BufferedImage.TYPE_4BYTE_ABGR, BufferedImage.TYPE_INT_ARGB})
    @DisplayName("An image with alpha is scaled to ARGB, keeping its transparency")
    void alphaImagesScaleToArgb(int type) {
        BufferedImage large = painted(5000, 100, type, Color.RED);
        large.setRGB(0, 0, 0x00000000);

        BufferedImage scaled = ImageShrinker.scaleToFit(large, 4096);

        assertThat(scaled.getType()).isEqualTo(BufferedImage.TYPE_INT_ARGB);
        assertThat(scaled.getRGB(0, 0) >>> 24).isLessThan(0xFF);
        assertThat(ImageShrinker.scaleToFit(painted(50, 100, type, Color.RED), 4096).getType())
                .isEqualTo(BufferedImage.TYPE_INT_ARGB);
    }

    @Test
    @DisplayName("An opaque PNG, decoded without alpha, comes out a JPEG of its size")
    void opaquePngBecomesJpeg() throws IOException {
        byte[] upload = encode(photo(120, 80, BufferedImage.TYPE_3BYTE_BGR), "png");

        EncodedImage image = ImageShrinker.shrink(upload);

        assertThat(image.contentType()).isEqualTo("image/jpeg");
        assertThat(image.width()).isEqualTo(120);
        assertThat(image.height()).isEqualTo(80);
        assertThat(ImageIO.read(new ByteArrayInputStream(image.bytes())).getColorModel().hasAlpha()).isFalse();
    }

    @Test
    @DisplayName("An opaque PNG drawn in flat colour, as a battle map often is, stays PNG where that is smaller, so its "
            + "lines stay sharp; a JPEG upload stays JPEG")
    void drawnPngStaysPng() throws IOException {
        EncodedImage drawn = ImageShrinker.shrink(encode(painted(120, 80, BufferedImage.TYPE_INT_RGB, Color.MAGENTA),
                "png"));
        EncodedImage jpeg = ImageShrinker.shrink(encode(painted(120, 80, BufferedImage.TYPE_INT_RGB, Color.MAGENTA),
                "jpeg"));

        assertThat(drawn.contentType()).isEqualTo("image/png");
        assertThat(ImageIO.read(new ByteArrayInputStream(drawn.bytes())).getRGB(5, 5)).isEqualTo(Color.MAGENTA.getRGB());
        assertThat(jpeg.contentType()).isEqualTo("image/jpeg");
    }
}
