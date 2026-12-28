import { useEffect, useState } from 'react';
import { imageApi } from '../api/mapApi';

/**
 * Images the Battle Map's canvas draws, token images, icons and backgrounds, each loaded and decoded once and shared by
 * every canvas on the page (D246), so a token redrawn, moved or remounted, or a second map open in a picker, draws the
 * image already decoded instead of loading it again. An uploaded image needs the user's token, which an image element
 * can't send, so it is fetched signed in and drawn from a blob URL; an icon is one of the app's own files. The least
 * recently used are let go past {@link MOST_KEPT}, and past {@link MOST_LARGE} for backgrounds, whose decoded copies
 * are tens of megabytes on a phone (review 25 M5).
 */
const MOST_KEPT = 300;
const MOST_LARGE = 2;
/** A failed load is tried again after this long while its canvas is still showing, at most {@link MOST_RETRIES} times. */
export const RETRY_MS = 5000;
const MOST_RETRIES = 3;

interface Kept {
  promise: Promise<HTMLImageElement>;
  image: HTMLImageElement | null;
  blobUrl: string | null;
  large: boolean;
}

// In order of last use, the least recent first
const kept = new Map<string, Kept>();

function decoded(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new window.Image();
    image.onload = () => resolve(image);
    image.onerror = () => reject(new Error(`The image ${src} could not be loaded`));
    image.src = src;
  });
}

function forget(url: string) {
  const entry = kept.get(url);
  kept.delete(url);
  if (entry?.blobUrl) URL.revokeObjectURL(entry.blobUrl);
}

// Marks an entry as just used, moving it to the end of the order
function touch(url: string, entry: Kept) {
  kept.delete(url);
  kept.set(url, entry);
}

function evict() {
  const large = [...kept].filter(([, entry]) => entry.large).map(([url]) => url);
  for (let i = 0; i < large.length - MOST_LARGE; i++) forget(large[i]);
  while (kept.size > MOST_KEPT) forget(kept.keys().next().value as string);
}

/**
 * Loads the image once; `signedIn` for an uploaded image served by the API, false for one of the app's files; `large`
 * for a background, of which only a few are kept.
 */
export function loadCanvasImage(url: string, signedIn: boolean, large = false): Promise<HTMLImageElement> {
  const existing = kept.get(url);
  if (existing) {
    touch(url, existing);
    return existing.promise;
  }
  const entry: Kept = { promise: Promise.resolve(null as never), image: null, blobUrl: null, large };
  entry.promise = (signedIn ? imageApi.objectUrl(url) : Promise.resolve(url))
    .then(src => decoded(src).then(image => {
      // A blob URL is kept with its entry, to be let go with it; one whose entry went while it loaded is let go now
      if (signedIn && kept.get(url) === entry) entry.blobUrl = src;
      else if (signedIn) URL.revokeObjectURL(src);
      return image;
    }, error => {
      if (signedIn) URL.revokeObjectURL(src);
      throw error;
    }))
    .then(image => {
      entry.image = image;
      return image;
    }, error => {
      // A failed load is tried again next time it is asked for
      if (kept.get(url) === entry) forget(url);
      throw error;
    });
  kept.set(url, entry);
  evict();
  return entry.promise;
}

/** The image if it has already loaded, for a first draw without waiting. */
export function loadedCanvasImage(url: string | null | undefined): HTMLImageElement | null {
  if (!url) return null;
  const entry = kept.get(url);
  if (!entry?.image) return null;
  touch(url, entry);
  return entry.image;
}

/**
 * The image for a canvas to draw, once loaded; null while it loads, if it failed, or with no URL. A failed load is
 * tried again a few times while the canvas shows it, so a passing error doesn't leave a token on its icon.
 */
export function useCanvasImage(url: string | null | undefined, signedIn: boolean, large = false):
  HTMLImageElement | null {
  const [loaded, setLoaded] = useState<{ url: string; image: HTMLImageElement } | null>(null);
  const [failures, setFailures] = useState<{ url: string; count: number } | null>(null);
  const attempt = failures && failures.url === url ? failures.count : 0;
  useEffect(() => {
    if (!url || loadedCanvasImage(url)) return;
    let live = true;
    let retry: ReturnType<typeof setTimeout> | undefined;
    loadCanvasImage(url, signedIn, large).then(image => {
      if (live) setLoaded({ url, image });
    }, () => {
      if (live && attempt < MOST_RETRIES) {
        retry = setTimeout(() => setFailures({ url, count: attempt + 1 }), RETRY_MS);
      }
    });
    return () => {
      live = false;
      clearTimeout(retry);
    };
  }, [url, signedIn, large, attempt]);
  if (!url) return null;
  return loadedCanvasImage(url) ?? (loaded?.url === url ? loaded.image : null);
}

/** Forgets every image, for tests. */
export function clearCanvasImages() {
  [...kept.keys()].forEach(forget);
}
