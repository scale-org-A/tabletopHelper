package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Reading a token image's header without decoding it (D246). */
class TokenImageReaderTest {

    // Modernizr's 1×1 WebP probes, one lossless (VP8L) and one lossy (VP8)
    private static final String WEBP_LOSSLESS = "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==";
    private static final String WEBP_LOSSY = "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA";

    private static byte[] png(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", out)).isTrue();
        return out.toByteArray();
    }

    // A RIFF file holding one chunk of the type and body given, with the RIFF size matching its length
    private static byte[] riff(String chunk, byte[] body) {
        int padded = body.length + (body.length % 2);
        ByteBuffer buffer = ByteBuffer.allocate(20 + padded).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(12 + padded)
                .put("WEBP".getBytes(StandardCharsets.US_ASCII))
                .put(chunk.getBytes(StandardCharsets.US_ASCII)).putInt(body.length).put(body);
        return buffer.array();
    }

    // A VP8 key frame's header for the size given, followed by enough bytes to look like data
    private static byte[] vp8(int width, int height) {
        ByteBuffer body = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
        body.put(new byte[]{0x10, 0x02, 0x00, (byte) 0x9D, 0x01, 0x2A}).putShort((short) width).putShort((short) height);
        return riff("VP8 ", body.array());
    }

    private static byte[] vp8l(int width, int height) {
        ByteBuffer body = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        body.put((byte) 0x2F).putInt((width - 1) | ((height - 1) << 14) | (1 << 28));
        return riff("VP8L", body.array());
    }

    // An extended WebP: its VP8X header, then the image itself as a VP8L chunk
    private static byte[] vp8x(int flags, int width, int height) {
        byte[] header = vp8xHeaderOnly(flags, width, height);
        byte[] image = vp8l(width, height);
        byte[] imageChunk = Arrays.copyOfRange(image, 12, image.length);
        ByteBuffer buffer = ByteBuffer.allocate(header.length + imageChunk.length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(header).put(imageChunk).putInt(4, header.length + imageChunk.length - 8);
        return buffer.array();
    }

    // A RIFF/WEBP holding only a VP8X chunk: a header with no image after it
    private static byte[] vp8xHeaderOnly(int flags, int width, int height) {
        byte[] body = new byte[10];
        body[0] = (byte) flags;
        body[4] = (byte) (width - 1);
        body[5] = (byte) ((width - 1) >> 8);
        body[7] = (byte) (height - 1);
        body[8] = (byte) ((height - 1) >> 8);
        return riff("VP8X", body);
    }

    // A PNG's chunk: its length, type, data and a CRC (not checked by the reader, so left as zeros)
    private static byte[] pngChunk(String type, byte[] data) {
        ByteBuffer buffer = ByteBuffer.allocate(12 + data.length);
        buffer.putInt(data.length).put(type.getBytes(StandardCharsets.US_ASCII)).put(data).putInt(0);
        return buffer.array();
    }

    // The PNG with the chunk put in just after its IHDR
    private static byte[] withChunkAfterHeader(byte[] png, byte[] chunk) {
        int afterHeader = 8 + 25;
        ByteBuffer buffer = ByteBuffer.allocate(png.length + chunk.length);
        buffer.put(png, 0, afterHeader).put(chunk).put(png, afterHeader, png.length - afterHeader);
        return buffer.array();
    }

    @Test
    @DisplayName("A square PNG of 256 px is kept as uploaded, with its size and hash")
    void pngKeptAsIs() throws IOException {
        byte[] bytes = png(256, 256);

        EncodedImage image = TokenImageReader.read(bytes);

        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.width()).isEqualTo(256);
        assertThat(image.height()).isEqualTo(256);
        assertThat(image.bytes()).isSameAs(bytes);
        assertThat(image.sha256()).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    @DisplayName("Real lossless and lossy WebPs, as browsers make them, are read from their headers")
    void realWebps() {
        EncodedImage lossless = TokenImageReader.read(Base64.getDecoder().decode(WEBP_LOSSLESS));
        EncodedImage lossy = TokenImageReader.read(Base64.getDecoder().decode(WEBP_LOSSY));

        assertThat(lossless.contentType()).isEqualTo("image/webp");
        assertThat(lossless.width()).isEqualTo(1);
        assertThat(lossless.height()).isEqualTo(1);
        assertThat(lossy.contentType()).isEqualTo("image/webp");
        assertThat(lossy.width()).isEqualTo(1);
        assertThat(lossy.height()).isEqualTo(1);
    }

    @Test
    @DisplayName("Each WebP chunk type gives its size: VP8, VP8L and VP8X at 256 px")
    void webpChunkSizes() {
        for (byte[] bytes : new byte[][]{vp8(256, 256), vp8l(256, 256), vp8x(0x10, 256, 256)}) {
            EncodedImage image = TokenImageReader.read(bytes);
            assertThat(image.contentType()).isEqualTo("image/webp");
            assertThat(image.width()).isEqualTo(256);
            assertThat(image.height()).isEqualTo(256);
        }
    }

    @ParameterizedTest(name = "{0} × {1}")
    @CsvSource({"257, 257", "256, 255", "300, 200"})
    @DisplayName("An image over 256 px or not square is refused, whatever its format")
    void sizeRefused(int width, int height) throws IOException {
        for (byte[] bytes : new byte[][]{png(width, height), vp8(width, height), vp8l(width, height),
                vp8x(0, width, height)}) {
            assertThatThrownBy(() -> TokenImageReader.read(bytes)).isInstanceOf(ValidationException.class);
        }
    }

    @Test
    @DisplayName("An animated WebP is refused")
    void animatedRefused() {
        assertThatThrownBy(() -> TokenImageReader.read(vp8x(0x02, 64, 64)))
                .isInstanceOf(ValidationException.class)
                .hasMessage(TokenImageReader.ANIMATED_IMAGE);
    }

    @Test
    @DisplayName("An animated PNG (an acTL chunk) is refused, as an animated WebP is")
    void animatedPngRefused() throws IOException {
        byte[] animated = withChunkAfterHeader(png(64, 64), pngChunk("acTL", new byte[8]));

        assertThatThrownBy(() -> TokenImageReader.read(animated))
                .isInstanceOf(ValidationException.class)
                .hasMessage(TokenImageReader.ANIMATED_IMAGE);
    }

    @Test
    @DisplayName("A PNG with an ancillary chunk before its image data is still read")
    void pngWithAncillaryChunk() throws IOException {
        byte[] bytes = withChunkAfterHeader(png(64, 64), pngChunk("tEXt", "Title\0Token".getBytes(
                StandardCharsets.US_ASCII)));

        assertThat(TokenImageReader.read(bytes).width()).isEqualTo(64);
    }

    @Test
    @DisplayName("Headers with no image after them are refused: a PNG of IHDR and IEND, a WebP of a lone VP8X")
    void headerOnlyRefused() throws IOException {
        byte[] full = png(16, 16);
        byte[] headerOnlyPng = ByteBuffer.allocate(8 + 25 + 12).put(full, 0, 8 + 25)
                .put(full, full.length - 12, 12).array();
        byte[] chunkOverrunsFile = Arrays.copyOf(full, full.length);
        // IHDR's length says 13; a following chunk claiming more bytes than the file has must not be walked past
        ByteBuffer.wrap(chunkOverrunsFile).putInt(8 + 25, 0x7FFFFFF0);

        for (byte[] bytes : new byte[][]{headerOnlyPng, vp8xHeaderOnly(0x10, 1, 1), chunkOverrunsFile}) {
            assertThatThrownBy(() -> TokenImageReader.read(bytes))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage(TokenImageReader.NOT_AN_IMAGE);
        }
    }

    @Test
    @DisplayName("A file over 256 KB is refused before its header is read")
    void overByteCap() {
        byte[] bytes = Arrays.copyOf(vp8(64, 64), TokenImageReader.MAX_BYTES + 1);
        assertThatThrownBy(() -> TokenImageReader.read(bytes))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A token image may be at most 256 KB");
    }

    @Test
    @DisplayName("A JPEG, an SVG, a truncated file and an empty one are refused")
    void notTokenImages() throws IOException {
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"64\" height=\"64\"/>"
                .getBytes(StandardCharsets.UTF_8);
        byte[] cutPng = Arrays.copyOf(png(64, 64), 60);
        byte[] cutWebp = Arrays.copyOf(vp8(64, 64), 40);
        byte[] wrongChunk = riff("ALPH", new byte[20]);

        for (byte[] bytes : new byte[][]{jpeg.toByteArray(), svg, cutPng, cutWebp, wrongChunk}) {
            assertThatThrownBy(() -> TokenImageReader.read(bytes))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage(TokenImageReader.NOT_AN_IMAGE);
        }
        assertThatThrownBy(() -> TokenImageReader.read(new byte[0])).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("The same bytes give the same hash, so one image is stored once")
    void sameHash() throws IOException {
        byte[] bytes = png(32, 32);
        assertThat(TokenImageReader.read(bytes).sha256()).isEqualTo(TokenImageReader.read(bytes.clone()).sha256());
    }
}
