/**
 * Theme colours for the map's canvas. The theme's tokens are CSS variables, some of them color-mix() expressions,
 * which a canvas can't read, so each is resolved through the page's own styles to a colour the canvas accepts.
 */
const cache = new Map<string, string>();

export function canvasColour(cssColour: string, fallback = '#888888'): string {
  if (typeof document === 'undefined') return fallback;
  const key = `${document.documentElement.className}|${cssColour}`;
  const cached = cache.get(key);
  if (cached) return cached;
  const probe = document.createElement('span');
  probe.style.color = cssColour;
  probe.style.display = 'none';
  document.body.appendChild(probe);
  const computed = getComputedStyle(probe).color;
  probe.remove();
  let resolved = fallback;
  // A 2D context normalises any colour it understands and ignores the rest
  const context = document.createElement('canvas').getContext('2d');
  if (context && computed) {
    context.fillStyle = fallback;
    context.fillStyle = computed;
    resolved = String(context.fillStyle);
  } else if (computed) {
    resolved = computed;
  }
  cache.set(key, resolved);
  return resolved;
}
