package com.tabletophelper.image.internal;

import com.tabletophelper.shared.ValidationException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * Turns an upload into the image that is stored (D246): PNG, JPEG or WebP in, at most {@link #MAX_SIDE} px on its
 * longest side out, re-encoded so nothing but the pixels survives (a photo's location, say). An image with any
 * transparent pixel stays PNG. Any other becomes JPEG, which is far smaller for painted or photographed maps, unless
 * it came as a PNG that is smaller kept as one, as a map drawn in flat colour often is.
 *
 * <p>The size in the file's header is read before any pixel is decoded. An image more than twice {@link #MAX_SIDE}
 * is decoded at a fraction of its resolution (every second or third pixel), as far as still leaves {@link #MAX_SIDE}
 * or more, and further if that would hold more than {@link #MAX_DECODED_PIXELS} pixels, however large the file says
 * it is; then it is scaled smoothly the rest of the way.
 *
 * <p>Memory: the bound on decoded pixels is 1.5 times a 4,096 px square, so the largest decode is about 100 MB at four
 * bytes a pixel and 75 MB at three. An image with no alpha channel is scaled straight to RGB and never copied again;
 * one with alpha is scaled to ARGB, and copied to RGB for JPEG only if it turns out to have no transparent pixel. The
 * full-size decode can be collected once the first halving has replaced it.
 */
final class ImageShrinker {

    static final int MAX_SIDE = 4096;
    static final long MAX_DECODED_PIXELS = 3L * MAX_SIDE * MAX_SIDE / 2;
    static final int MAX_SOURCE_SIDE = 32_768;

    private static final Set<String> FORMATS = Set.of("png", "jpeg", "webp");
    private static final float JPEG_QUALITY = 0.9f;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private ImageShrinker() {
    }

    static EncodedImage shrink(byte[] upload) {
        BufferedImage scaled = scaleToFit(decode(upload), MAX_SIDE);
        boolean transparent = scaled.getColorModel().hasAlpha() && hasTransparentPixel(scaled);
        if (transparent) {
            return encoded(encodePng(scaled), "image/png", scaled);
        }
        byte[] jpeg = encodeJpeg(scaled);
        // A drawn map stored as PNG is often smaller than as JPEG, and keeps its lines sharp; a photo is the other way
        if (isPng(upload)) {
            byte[] png = encodePng(scaled);
            if (png.length <= jpeg.length) {
                return encoded(png, "image/png", scaled);
            }
        }
        return encoded(jpeg, "image/jpeg", scaled);
    }

    private static EncodedImage encoded(byte[] bytes, String contentType, BufferedImage image) {
        return new EncodedImage(bytes, contentType, image.getWidth(), image.getHeight(), sha256(bytes));
    }

    private static boolean isPng(byte[] upload) {
        return upload.length >= PNG_SIGNATURE.length
                && Arrays.equals(upload, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length);
    }

    private static BufferedImage decode(byte[] upload) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw unreadable();
            }
            ImageReader reader = readers.next();
            try {
                if (!FORMATS.contains(reader.getFormatName().toLowerCase(Locale.ROOT))) {
                    throw unreadable();
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SOURCE_SIDE || height > MAX_SOURCE_SIDE) {
                    throw new ValidationException("The image is too large: at most " + MAX_SOURCE_SIDE
                            + " pixels a side, and it is shrunk to " + MAX_SIDE);
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int step = decodeStep(width, height);
                if (step > 1) {
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ValidationException validation) {
                throw validation;
            }
            throw unreadable();
        }
    }

    /**
     * How many source pixels to step over per decoded one: as many as still leave {@link #MAX_SIDE} on the longest
     * side, so the smooth scaling after has the detail it needs, and more only to keep within
     * {@link #MAX_DECODED_PIXELS}.
     */
    static int decodeStep(int width, int height) {
        int step = Math.max(1, Math.max(width, height) / MAX_SIDE);
        while ((long) (width / step) * (height / step) > MAX_DECODED_PIXELS) {
            step++;
        }
        return step;
    }

    /**
     * Scales down by halves, then once to fit, which keeps detail that a single bilinear step would lose. The result is
     * ARGB if the image has an alpha channel, otherwise RGB.
     */
    static BufferedImage scaleToFit(BufferedImage image, int maxSide) {
        int type = image.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage current = image;
        // Only current holds the image from here, so the full-size decode can go once it is halved
        image = null;
        int longest = Math.max(current.getWidth(), current.getHeight());
        if (longest <= maxSide) {
            return current.getType() == type ? current : resize(current, current.getWidth(), current.getHeight(), type);
        }
        double scale = (double) maxSide / longest;
        int targetWidth = Math.max(1, (int) Math.round(current.getWidth() * scale));
        int targetHeight = Math.max(1, (int) Math.round(current.getHeight() * scale));
        while (current.getWidth() / 2 >= targetWidth && current.getHeight() / 2 >= targetHeight) {
            current = resize(current, current.getWidth() / 2, current.getHeight() / 2, type);
        }
        return resize(current, Math.min(maxSide, targetWidth), Math.min(maxSide, targetHeight), type);
    }

    private static BufferedImage resize(BufferedImage image, int width, int height, int type) {
        BufferedImage resized = new BufferedImage(width, height, type);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return resized;
    }

    private static boolean hasTransparentPixel(BufferedImage image) {
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < image.getHeight(); y++) {
            image.getRGB(0, y, row.length, 1, row, 0, row.length);
            for (int pixel : row) {
                if (pixel >>> 24 != 0xFF) {
                    return true;
                }
            }
        }
        return false;
    }

    private static byte[] encodePng(BufferedImage image) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, "png", out)) {
                throw new IllegalStateException("No PNG writer");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static byte[] encodeJpeg(BufferedImage image) {
        BufferedImage opaque = image.getType() == BufferedImage.TYPE_INT_RGB
                ? image : resize(image, image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(output);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.write(null, new IIOImage(opaque, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ValidationException unreadable() {
        return new ValidationException("The file isn't a PNG, JPEG or WebP image that can be read");
    }
}
