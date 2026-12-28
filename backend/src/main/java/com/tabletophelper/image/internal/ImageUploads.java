package com.tabletophelper.image.internal;

import com.tabletophelper.image.dto.ImageResponse;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.NotFoundException;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Shrinks and stores uploads, and finds stored images (D246). Shrinking a large image holds up to about 160 MB at
 * once (a 15 MB upload, its decode and the first scaled copy; see {@link ImageShrinker}), so one upload is shrunk at a
 * time; DMs upload rarely, and one that waits longer than {@link #WAIT_SECONDS} is refused, to
 * be tried again.
 */
@Component
public class ImageUploads {

    static final int CONCURRENT_DECODES = 1;
    static final long WAIT_SECONDS = 20;

    private final ImageStorage storage;
    private final Semaphore decoding = new Semaphore(CONCURRENT_DECODES, true);

    ImageUploads(ImageStorage storage) {
        this.storage = storage;
        // ImageIO finds the WebP reader through the class loader it first ran with, which in the boot jar may not
        // see the application's libraries; scanning again with this one registers it
        ImageIO.scanForPlugins();
    }

    public ImageResponse upload(byte[] bytes, UUID uploadedBy) {
        EncodedImage image = shrink(bytes);
        return storage.store(image, uploadedBy);
    }

    /**
     * Stores a token image as uploaded (D246): the browser has already cropped and shrunk it, so only its header is read
     * ({@link TokenImageReader}), and nothing is decoded.
     */
    public ImageResponse uploadToken(byte[] bytes, UUID uploadedBy) {
        return storage.store(TokenImageReader.read(bytes), uploadedBy);
    }

    public Optional<ImageResponse> find(UUID imageId) {
        return storage.find(imageId);
    }

    public List<ImageResponse> findAll(Collection<UUID> imageIds) {
        return storage.findAll(imageIds);
    }

    EncodedImage content(String sha256) {
        return storage.content(sha256).orElseThrow(() -> new NotFoundException("Image not found"));
    }

    private EncodedImage shrink(byte[] bytes) {
        boolean acquired = false;
        try {
            acquired = decoding.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ConflictException("Other images are being uploaded. Please try again in a moment.");
            }
            return ImageShrinker.shrink(bytes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConflictException("The upload was interrupted. Please try again.");
        } finally {
            if (acquired) {
                decoding.release();
            }
        }
    }
}
