/**
 * Cropping a token image in the browser (D246): the player pans and zooms a picture inside a circle, and the circle is
 * cut out and shrunk to {@link TOKEN_SIZE} px as WebP, or PNG where the browser can't encode WebP (Safari), so the
 * server only checks it and stores it as it comes. Everything here works in parts of the circle's width, so the
 * preview and the saved image agree whatever their sizes.
 */

/** The saved image's side in pixels, the most the server takes. */
export const TOKEN_SIZE = 256;
/** The most the server takes, in bytes. */
export const MAX_TOKEN_BYTES = 256 * 1024;
/** How far in the picture can be zoomed past filling the circle. */
export const MAX_ZOOM = 5;
/** Smaller sides tried, in turn, for a PNG too large at full size; a WebP never is. */
const FALLBACK_SIZES = [224, 192, 160, 128];

/**
 * Where the picture sits in the circle: `zoom` 1 makes its shorter side the circle's width, and `x` and `y` are how
 * far its centre is from the circle's, in circle widths.
 */
export interface Crop {
  zoom: number;
  x: number;
  y: number;
}

export const START_CROP: Crop = { zoom: 1, x: 0, y: 0 };

/** The picture's width and height in circle widths at the crop's zoom. */
export function cropExtent(width: number, height: number, zoom: number): { width: number; height: number } {
  const cover = zoom / Math.min(width, height);
  return { width: width * cover, height: height * cover };
}

/** The crop kept within bounds: zoomed between 1 and {@link MAX_ZOOM}, and the picture always covering the circle. */
export function clampCrop(crop: Crop, width: number, height: number): Crop {
  const zoom = Math.min(MAX_ZOOM, Math.max(1, crop.zoom));
  const extent = cropExtent(width, height, zoom);
  const maxX = (extent.width - 1) / 2;
  const maxY = (extent.height - 1) / 2;
  return {
    zoom,
    x: Math.min(maxX, Math.max(-maxX, crop.x)),
    y: Math.min(maxY, Math.max(-maxY, crop.y)),
  };
}

/** Where the picture is drawn on a square canvas of `size` px whose circle fills it. */
export function cropRect(width: number, height: number, crop: Crop, size: number) {
  const extent = cropExtent(width, height, crop.zoom);
  const drawnWidth = extent.width * size;
  const drawnHeight = extent.height * size;
  return {
    x: size / 2 + crop.x * size - drawnWidth / 2,
    y: size / 2 + crop.y * size - drawnHeight / 2,
    width: drawnWidth,
    height: drawnHeight,
  };
}

/** Draws the picture as cropped, clipped to the circle when `clip` is set, onto a square context of `size` px. */
export function drawCrop(context: CanvasRenderingContext2D, image: CanvasImageSource & { width: number; height: number },
  naturalWidth: number, naturalHeight: number, crop: Crop, size: number, clip: boolean) {
  const rect = cropRect(naturalWidth, naturalHeight, crop, size);
  context.save();
  if (clip) {
    context.beginPath();
    context.arc(size / 2, size / 2, size / 2, 0, Math.PI * 2);
    context.closePath();
    context.clip();
  }
  context.imageSmoothingEnabled = true;
  context.imageSmoothingQuality = 'high';
  context.drawImage(image, rect.x, rect.y, rect.width, rect.height);
  context.restore();
}

function toBlob(canvas: HTMLCanvasElement, type: string, quality?: number): Promise<Blob | null> {
  return new Promise(resolve => canvas.toBlob(resolve, type, quality));
}

/**
 * The circle cut out as the token image: WebP at 90% quality, or the PNG a browser that can't encode WebP gives
 * instead, read from the blob's own type. A PNG over {@link MAX_TOKEN_BYTES} is made again smaller. Rejects with a
 * message for the player when the browser gives neither or can't draw.
 */
export async function encodeToken(image: HTMLImageElement, crop: Crop): Promise<Blob> {
  for (const size of [TOKEN_SIZE, ...FALLBACK_SIZES]) {
    const canvas = document.createElement('canvas');
    canvas.width = size;
    canvas.height = size;
    const context = canvas.getContext('2d');
    if (!context) throw new Error("This browser can't crop images");
    drawCrop(context, image, image.naturalWidth, image.naturalHeight, crop, size, true);
    const blob = await toBlob(canvas, 'image/webp', 0.9);
    if (!blob || (blob.type !== 'image/webp' && blob.type !== 'image/png')) {
      throw new Error("This browser couldn't save the image as WebP or PNG");
    }
    if (blob.size <= MAX_TOKEN_BYTES) return blob;
  }
  throw new Error('The image is too detailed to save as a token. Try another picture.');
}
