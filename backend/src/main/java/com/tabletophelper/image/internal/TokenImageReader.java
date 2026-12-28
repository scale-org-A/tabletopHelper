package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Reads a token image as the browser made it (D246): already cropped to a circle and shrunk to at most
 * {@link #MAX_SIDE} px square, as WebP, or PNG where the browser can't encode WebP. It is stored as uploaded, never
 * decoded or re-encoded, so only its header is read: the format from its magic bytes, and its width and height from the
 * PNG's IHDR chunk or the WebP's VP8, VP8L or VP8X chunk. Anything else is refused with a 400: an animated WebP or
 * PNG, a header with no image data after it (no IDAT, or a VP8X with no VP8 or VP8L), a file whose length doesn't
 * match its header, or one over {@link #MAX_BYTES}. It is served with its own type and {@code nosniff}, so a browser
 * never takes it for anything but an image.
 */
final class TokenImageReader {

    static final int MAX_SIDE = 256;
    /** 256 KB: a 256 px WebP is about 20 KB and a PNG under 150 KB. */
    static final int MAX_BYTES = 256 * 1024;

    static final String NOT_AN_IMAGE = "A token image must be a WebP or PNG image";
    static final String ANIMATED_IMAGE = "A token image can't be animated";

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    // The last chunk of every PNG: a length of 0, IEND and its CRC
    private static final byte[] PNG_END = {0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82};
    // VP8X's animation flag
    private static final int ANIMATED = 0x02;

    private TokenImageReader() {
    }

    /** The image as stored, with its type, size and hash; a 400 if it isn't a token image. */
    static EncodedImage read(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new ValidationException("The file is empty");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ValidationException("A token image may be at most " + MAX_BYTES / 1024 + " KB");
        }
        Header header = startsWith(bytes, PNG_SIGNATURE) ? png(bytes) : webp(bytes);
        if (header.width() != header.height()) {
            throw new ValidationException("A token image must be square");
        }
        if (header.width() < 1 || header.width() > MAX_SIDE) {
            throw new ValidationException("A token image may be at most " + MAX_SIDE + " × " + MAX_SIDE + " px");
        }
        return new EncodedImage(bytes, header.contentType(), header.width(), header.height(), sha256(bytes));
    }

    private static Header png(byte[] bytes) {
        // Signature (8), IHDR's length (4) and type (4), width (4), height (4) ... and IEND at the end
        if (bytes.length < 8 + 25 + PNG_END.length || int32(bytes, 8) != 13 || !ascii(bytes, 12, "IHDR")
                || !Arrays.equals(bytes, bytes.length - PNG_END.length, bytes.length, PNG_END, 0, PNG_END.length)) {
            throw new ValidationException(NOT_AN_IMAGE);
        }
        requirePngImageData(bytes);
        long width = int32(bytes, 16) & 0xFFFFFFFFL;
        long height = int32(bytes, 20) & 0xFFFFFFFFL;
        return new Header("image/png", (int) Math.min(width, Integer.MAX_VALUE), (int) Math.min(height, Integer.MAX_VALUE));
    }

    private static Header webp(byte[] bytes) {
        // RIFF, the size of what follows, WEBP, then the first chunk's type and size
        if (bytes.length < 30 || !ascii(bytes, 0, "RIFF") || !ascii(bytes, 8, "WEBP")
                || (uint32le(bytes, 4) + 8) != bytes.length) {
            throw new ValidationException(NOT_AN_IMAGE);
        }
        long chunkSize = uint32le(bytes, 16);
        if (20 + chunkSize > bytes.length) {
            throw new ValidationException(NOT_AN_IMAGE);
        }
        if (ascii(bytes, 12, "VP8 ")) {
            // A key frame (the tag's lowest bit clear), its start code, then 14-bit width and height
            if ((bytes[20] & 1) != 0 || (bytes[23] & 0xFF) != 0x9D || (bytes[24] & 0xFF) != 0x01
                    || (bytes[25] & 0xFF) != 0x2A) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            return new Header("image/webp", uint16le(bytes, 26) & 0x3FFF, uint16le(bytes, 28) & 0x3FFF);
        }
        if (ascii(bytes, 12, "VP8L")) {
            // Its signature, then width - 1 and height - 1 in 14 bits each, the alpha bit and a version of 0
            if ((bytes[20] & 0xFF) != 0x2F) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            long bits = uint32le(bytes, 21);
            if ((bits >>> 29) != 0) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            return new Header("image/webp", (int) (bits & 0x3FFF) + 1, (int) ((bits >>> 14) & 0x3FFF) + 1);
        }
        if (ascii(bytes, 12, "VP8X")) {
            // Flags, three reserved bytes, then canvas width - 1 and height - 1 in 24 bits each
            if (chunkSize < 10) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            if ((bytes[20] & ANIMATED) != 0) {
                throw new ValidationException(ANIMATED_IMAGE);
            }
            requireWebpImageData(bytes, 20 + chunkSize + (chunkSize & 1));
            return new Header("image/webp", uint24le(bytes, 24) + 1, uint24le(bytes, 27) + 1);
        }
        throw new ValidationException(NOT_AN_IMAGE);
    }

    private record Header(String contentType, int width, int height) {
    }

    /*
     * Walks the PNG's chunks from IHDR to IEND, each inside the file: it must carry image data (IDAT), and an animated
     * PNG (an acTL chunk) is refused, as an animated WebP is.
     */
    private static void requirePngImageData(byte[] bytes) {
        boolean imageData = false;
        int at = PNG_SIGNATURE.length;
        while (at + 12 <= bytes.length) {
            long length = int32(bytes, at) & 0xFFFFFFFFL;
            if (at + 12 + length > bytes.length) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            if (ascii(bytes, at + 4, "acTL")) {
                throw new ValidationException(ANIMATED_IMAGE);
            }
            if (ascii(bytes, at + 4, "IDAT") && length > 0) {
                imageData = true;
            }
            if (ascii(bytes, at + 4, "IEND")) {
                break;
            }
            at += (int) (12 + length);
        }
        if (!imageData) {
            throw new ValidationException(NOT_AN_IMAGE);
        }
    }

    // The chunks after an extended WebP's VP8X, each inside the file: one must be the image itself (VP8 or VP8L)
    private static void requireWebpImageData(byte[] bytes, long from) {
        long at = from;
        while (at + 8 <= bytes.length) {
            long size = uint32le(bytes, (int) at + 4);
            if (at + 8 + size > bytes.length) {
                throw new ValidationException(NOT_AN_IMAGE);
            }
            if ((ascii(bytes, (int) at, "VP8 ") || ascii(bytes, (int) at, "VP8L")) && size > 0) {
                return;
            }
            at += 8 + size + (size & 1);
        }
        throw new ValidationException(NOT_AN_IMAGE);
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private static boolean ascii(byte[] bytes, int at, String text) {
        byte[] expected = text.getBytes(StandardCharsets.US_ASCII);
        return bytes.length >= at + expected.length
                && Arrays.equals(bytes, at, at + expected.length, expected, 0, expected.length);
    }

    private static int int32(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }

    private static long uint32le(byte[] b, int at) {
        return (b[at] & 0xFFL) | ((b[at + 1] & 0xFFL) << 8) | ((b[at + 2] & 0xFFL) << 16) | ((b[at + 3] & 0xFFL) << 24);
    }

    private static int uint24le(byte[] b, int at) {
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) | ((b[at + 2] & 0xFF) << 16);
    }

    private static int uint16le(byte[] b, int at) {
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from the JDK", e);
        }
    }
}
