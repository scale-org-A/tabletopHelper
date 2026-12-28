import { useEffect, useState } from 'react';
import { imageApi } from '../api/mapApi';

/**
 * An uploaded image as a blob URL for an <img> or the map's canvas, fetched signed in (D246); null while it loads, if
 * it failed, or with no URL. The blob URL is revoked when the image changes or the page leaves it.
 */
export function useImageUrl(url: string | null | undefined): string | null {
  const [loaded, setLoaded] = useState<{ for: string; objectUrl: string } | null>(null);
  useEffect(() => {
    if (!url) return;
    let objectUrl: string | null = null;
    let cancelled = false;
    imageApi.objectUrl(url).then(created => {
      if (cancelled) URL.revokeObjectURL(created);
      else {
        objectUrl = created;
        setLoaded({ for: url, objectUrl: created });
      }
    }, () => undefined);
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [url]);
  return url && loaded?.for === url ? loaded.objectUrl : null;
}
