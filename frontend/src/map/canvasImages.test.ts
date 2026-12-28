import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, renderHook } from '@testing-library/react';
import { RETRY_MS, clearCanvasImages, loadCanvasImage, loadedCanvasImage, useCanvasImage } from './canvasImages';
import { imageApi } from '../api/mapApi';

// jsdom decodes no pictures: an image "loads" unless its address says it is broken
class FakeImage {
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
}
Object.defineProperty(FakeImage.prototype, 'src', {
  set(this: FakeImage & { _src: string }, value: string) {
    this._src = value;
    setTimeout(() => (value.includes('broken') ? this.onerror?.() : this.onload?.()), 0);
  },
  get(this: { _src: string }) { return this._src; },
});

describe('canvasImages', () => {
  // jsdom has no blob URLs; a stand-in to spy on, which restoreAllMocks puts back (review 25 L12)
  beforeAll(() => {
    if (!URL.revokeObjectURL) {
      Object.defineProperty(URL, 'revokeObjectURL', { value: () => {}, writable: true, configurable: true });
    }
  });

  beforeEach(() => {
    vi.stubGlobal('Image', FakeImage);
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {});
  });

  afterEach(() => {
    clearCanvasImages();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("loads one of the app's icons once, however often it is asked for", async () => {
    const first = loadCanvasImage('/icons/wolf.svg', false);
    const second = loadCanvasImage('/icons/wolf.svg', false);

    expect(second).toBe(first);
    const image = await first;
    expect(image.src).toBe('/icons/wolf.svg');
    expect(loadedCanvasImage('/icons/wolf.svg')).toBe(image);
  });

  it('fetches an uploaded image signed in and draws it from a blob URL, let go when forgotten', async () => {
    const objectUrl = vi.spyOn(imageApi, 'objectUrl').mockResolvedValue('blob:token');

    const image = await loadCanvasImage('/api/images/abc', true);
    await loadCanvasImage('/api/images/abc', true);

    expect(objectUrl).toHaveBeenCalledTimes(1);
    expect(image.src).toBe('blob:token');
    clearCanvasImages();
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:token');
  });

  it('tries an image that failed again next time', async () => {
    const first = loadCanvasImage('/icons/broken.svg', false);
    await expect(first).rejects.toThrow('could not be loaded');
    expect(loadedCanvasImage('/icons/broken.svg')).toBeNull();

    const again = loadCanvasImage('/icons/broken.svg', false);
    expect(again).not.toBe(first);
    await expect(again).rejects.toThrow('could not be loaded');
  });

  it('lets go of the least recently used backgrounds, keeping one in use (review 25 M5, L1)', async () => {
    vi.spyOn(imageApi, 'objectUrl').mockImplementation(async url => `blob:${url}`);

    const first = await loadCanvasImage('/api/images/one', true, true);
    await loadCanvasImage('/api/images/two', true, true);
    // The first is drawn again, so it is the most recently used
    expect(loadedCanvasImage('/api/images/one')).toBe(first);
    await loadCanvasImage('/api/images/three', true, true);

    expect(loadedCanvasImage('/api/images/one')).toBe(first);
    expect(loadedCanvasImage('/api/images/two')).toBeNull();
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:/api/images/two');
  });

  it('lets go of the blob URL of an image forgotten while it loaded (review 25 L1)', async () => {
    vi.spyOn(imageApi, 'objectUrl').mockResolvedValue('blob:late');

    const loading = loadCanvasImage('/api/images/late', true);
    clearCanvasImages();
    await loading;

    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:late');
  });

  it('tries a failed image again while its canvas still shows it (review 25 L1)', async () => {
    vi.useFakeTimers();
    try {
      const objectUrl = vi.spyOn(imageApi, 'objectUrl')
        .mockRejectedValueOnce(new Error('401'))
        .mockResolvedValue('blob:retried');

      const { result } = renderHook(() => useCanvasImage('/api/images/flaky', true));
      await act(async () => { await vi.advanceTimersByTimeAsync(10); });
      expect(result.current).toBeNull();

      await act(async () => { await vi.advanceTimersByTimeAsync(RETRY_MS + 10); });
      await act(async () => { await vi.advanceTimersByTimeAsync(10); });
      expect(objectUrl).toHaveBeenCalledTimes(2);
      expect(result.current?.src).toBe('blob:retried');
    } finally {
      vi.useRealTimers();
    }
  });
});
