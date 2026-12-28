import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react';
import Modal from '../ui/Modal';
import Button from '../ui/Button';
import { canvasColour } from '../map/canvasColours';
import { clampCrop, drawCrop, encodeToken, MAX_ZOOM, START_CROP, type Crop } from '../../map/tokenCrop';

/** The preview's side in CSS pixels. */
const PREVIEW_PX = 240;
/** How far an arrow key moves the picture, in circle widths. */
const KEY_STEP = 0.03;
const ZOOM_KEY_STEP = 0.1;
const WHEEL_ZOOM_PER_PIXEL = 0.0015;

export interface TokenCropperProps {
  /** The picture the player chose. */
  file: File;
  onCancel: () => void;
  /** The circle cut out, 256 px as WebP or PNG. */
  onCrop: (image: Blob) => void;
}

/**
 * Crops a picture to a token image (D246): the picture shows behind a circle, the player drags it, or moves it with the
 * arrow keys, and zooms with the slider, the wheel or + and −, and "Use image" cuts out the circle and shrinks it to
 * 256 px in the browser.
 */
export default function TokenCropper({ file, onCancel, onCrop }: TokenCropperProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [image, setImage] = useState<HTMLImageElement | null>(null);
  const [crop, setCrop] = useState<Crop>(START_CROP);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);
  const drag = useRef<{ pointerId: number; x: number; y: number; crop: Crop } | null>(null);
  const zoomId = useId();
  const helpId = useId();

  useEffect(() => {
    const url = URL.createObjectURL(file);
    const element = new window.Image();
    element.onload = () => setImage(element);
    element.onerror = () => setError("That file couldn't be read as a picture. Choose a PNG, JPEG or WebP.");
    element.src = url;
    return () => {
      element.onload = null;
      element.onerror = null;
      URL.revokeObjectURL(url);
    };
  }, [file]);

  const update = useCallback((next: (current: Crop) => Crop) => {
    if (!image) return;
    setCrop(current => clampCrop(next(current), image.naturalWidth, image.naturalHeight));
  }, [image]);

  // The preview: the whole picture faded, the circle's part at full strength, and the circle's edge
  useEffect(() => {
    const canvas = canvasRef.current;
    const context = canvas?.getContext('2d');
    if (!canvas || !context || !image) return;
    const ratio = window.devicePixelRatio || 1;
    const size = Math.round(PREVIEW_PX * ratio);
    canvas.width = size;
    canvas.height = size;
    context.clearRect(0, 0, size, size);
    context.globalAlpha = 0.35;
    drawCrop(context, image, image.naturalWidth, image.naturalHeight, crop, size, false);
    context.globalAlpha = 1;
    drawCrop(context, image, image.naturalWidth, image.naturalHeight, crop, size, true);
    context.beginPath();
    context.arc(size / 2, size / 2, size / 2 - ratio, 0, Math.PI * 2);
    context.lineWidth = 2 * ratio;
    context.strokeStyle = canvasColour('var(--color-ink)', '#1c1917');
    context.stroke();
  }, [image, crop]);

  const onPointerDown = (event: PointerEvent<HTMLCanvasElement>) => {
    event.currentTarget.setPointerCapture?.(event.pointerId);
    drag.current = { pointerId: event.pointerId, x: event.clientX, y: event.clientY, crop };
  };
  const onPointerMove = (event: PointerEvent<HTMLCanvasElement>) => {
    const start = drag.current;
    if (!start || start.pointerId !== event.pointerId) return;
    const width = event.currentTarget.getBoundingClientRect().width || PREVIEW_PX;
    update(() => ({
      ...start.crop,
      x: start.crop.x + (event.clientX - start.x) / width,
      y: start.crop.y + (event.clientY - start.y) / width,
    }));
  };
  const onPointerUp = () => { drag.current = null; };

  // The wheel zooms the picture rather than scrolling the dialog, which a passive React listener can't stop
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const onWheel = (event: WheelEvent) => {
      if (event.deltaY === 0) return;
      event.preventDefault();
      update(current => ({ ...current, zoom: current.zoom * Math.exp(-event.deltaY * WHEEL_ZOOM_PER_PIXEL) }));
    };
    canvas.addEventListener('wheel', onWheel, { passive: false });
    return () => canvas.removeEventListener('wheel', onWheel);
  }, [update]);

  const onKeyDown = (event: KeyboardEvent<HTMLCanvasElement>) => {
    const moves: Record<string, [number, number]> = {
      ArrowLeft: [-KEY_STEP, 0], ArrowRight: [KEY_STEP, 0], ArrowUp: [0, -KEY_STEP], ArrowDown: [0, KEY_STEP],
    };
    if (moves[event.key]) {
      event.preventDefault();
      const [dx, dy] = moves[event.key];
      update(current => ({ ...current, x: current.x + dx, y: current.y + dy }));
    } else if (event.key === '+' || event.key === '=') {
      event.preventDefault();
      update(current => ({ ...current, zoom: current.zoom + ZOOM_KEY_STEP }));
    } else if (event.key === '-' || event.key === '_') {
      event.preventDefault();
      update(current => ({ ...current, zoom: current.zoom - ZOOM_KEY_STEP }));
    }
  };

  async function save() {
    if (!image) return;
    setSaving(true);
    setError('');
    try {
      onCrop(await encodeToken(image, crop));
    } catch (err) {
      setError(err instanceof Error ? err.message : "The picture couldn't be cropped");
      setSaving(false);
    }
  }

  return (
    <Modal title="Crop token image" subtitle="The circle is what shows on the battle map." onClose={onCancel}
      dismissible={!saving} size="sm"
      footer={
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancel</Button>
          <Button onClick={() => void save()} disabled={!image} loading={saving}>Use image</Button>
        </div>
      }>
      <div className="flex flex-col items-center gap-4">
        <canvas ref={canvasRef} width={PREVIEW_PX} height={PREVIEW_PX} tabIndex={0} role="application"
          aria-roledescription="image cropper" aria-label="Token crop preview" aria-describedby={helpId}
          className="bg-page-alt border border-rule cursor-move touch-none focus:outline-[1.5px] focus:outline-faint"
          style={{ width: PREVIEW_PX, height: PREVIEW_PX }}
          onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={onPointerUp}
          onPointerCancel={onPointerUp} onKeyDown={onKeyDown} />
        <p id={helpId} className="font-body text-[13px] font-semibold text-muted text-center">
          Drag the picture, or use the arrow keys, to centre it; zoom with the slider, the wheel, or + and −.
        </p>
        <div className="w-full flex items-center gap-3">
          <label htmlFor={zoomId} className="font-heading text-[12px] font-semibold tracking-[0.1em] uppercase text-faint">
            Zoom
          </label>
          <input id={zoomId} type="range" min={1} max={MAX_ZOOM} step={0.01} value={crop.zoom} disabled={!image}
            onChange={event => update(current => ({ ...current, zoom: Number(event.target.value) }))}
            className="flex-1 accent-ink" />
        </div>
        {error && <p role="alert" className="font-body text-[14px] font-semibold text-debuff">{error}</p>}
      </div>
    </Modal>
  );
}
