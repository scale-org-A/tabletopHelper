import { afterEach, describe, expect, it, vi } from 'vitest';
import { clampCrop, cropRect, encodeToken, MAX_TOKEN_BYTES, START_CROP, TOKEN_SIZE } from './tokenCrop';

describe('clampCrop', () => {
  it('keeps the zoom between filling the circle and five times that', () => {
    expect(clampCrop({ zoom: 0.5, x: 0, y: 0 }, 400, 300).zoom).toBe(1);
    expect(clampCrop({ zoom: 9, x: 0, y: 0 }, 400, 300).zoom).toBe(5);
  });

  it('keeps the picture covering the circle: a wide one pans only sideways at zoom 1', () => {
    // 400 × 300 at zoom 1 is 4/3 circle widths wide and 1 high
    const crop = clampCrop({ zoom: 1, x: 1, y: 1 }, 400, 300);
    expect(crop.x).toBeCloseTo(1 / 6);
    expect(crop.y).toBe(0);
  });
});

describe('cropRect', () => {
  it("draws a square picture at zoom 1 over the whole canvas, and offsets it by the crop's parts of it", () => {
    expect(cropRect(500, 500, START_CROP, 256)).toEqual({ x: 0, y: 0, width: 256, height: 256 });
    expect(cropRect(500, 500, { zoom: 2, x: 0.25, y: 0 }, 256)).toEqual({ x: -64, y: -128, width: 512, height: 512 });
  });
});

describe('encodeToken', () => {
  afterEach(() => vi.restoreAllMocks());

  function fakeCanvas(blobs: Array<Blob | null>) {
    const sizes: number[] = [];
    const context = {
      save: vi.fn(), restore: vi.fn(), beginPath: vi.fn(), arc: vi.fn(), closePath: vi.fn(), clip: vi.fn(),
      drawImage: vi.fn(), imageSmoothingEnabled: false, imageSmoothingQuality: 'low',
    };
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockImplementation(function (this: HTMLCanvasElement) {
      sizes.push(this.width);
      return context as unknown as CanvasRenderingContext2D;
    } as never);
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation(callback => callback(blobs.shift() ?? null));
    return { sizes, context };
  }

  const image = { naturalWidth: 400, naturalHeight: 300, width: 400, height: 300 } as HTMLImageElement;

  it('cuts out a 256 px circle and keeps the WebP the browser made', async () => {
    const webp = new Blob(['x'], { type: 'image/webp' });
    const { sizes, context } = fakeCanvas([webp]);

    await expect(encodeToken(image, START_CROP)).resolves.toBe(webp);
    expect(sizes).toEqual([TOKEN_SIZE]);
    expect(context.clip).toHaveBeenCalled();
    expect(HTMLCanvasElement.prototype.toBlob).toHaveBeenCalledWith(expect.any(Function), 'image/webp', 0.9);
  });

  it("keeps the PNG a browser that can't encode WebP gives, and makes a PNG too large again smaller", async () => {
    const big = new Blob([new Uint8Array(MAX_TOKEN_BYTES + 1)], { type: 'image/png' });
    const small = new Blob(['x'], { type: 'image/png' });
    const { sizes } = fakeCanvas([big, small]);

    await expect(encodeToken(image, START_CROP)).resolves.toBe(small);
    expect(sizes).toEqual([256, 224]);
  });

  it('refuses what the browser gives that is neither', async () => {
    fakeCanvas([new Blob(['x'], { type: 'image/bmp' })]);
    await expect(encodeToken(image, START_CROP)).rejects.toThrow("couldn't save the image as WebP or PNG");
  });
});
