import { useState, type FormEvent } from 'react';
import Button from '../ui/Button';
import Input, { Select } from '../ui/Input';
import { imageApi, mapApi } from '../../api/mapApi';
import { apiErrorMessage } from '../../api/errors';
import { useImageUrl } from '../../map/useImageUrl';
import { fits, gridExtent, type GridGeometry } from '../../map/grid';
import type { BattleMap, CoverageRule, DiagonalRule, GridType, ImageAsset, MapSettings, SavedMap } from '../../types/map';
import MapLibrarySection from './MapLibrarySection';

/** Below this many pixels on its longer side, a background may look blurry stretched over a map (D246). */
export const BLURRY_BELOW_PX = 1000;
const MAX_UPLOAD_BYTES = 15 * 1024 * 1024;
const DEFAULT_CELL_PX = 70;

const GRID_LABELS: Record<GridType, string> = { SQUARE: 'Squares', HEX_POINTY: 'Hexes, pointy top', HEX_FLAT: 'Hexes, flat top' };
const DIAGONAL_LABELS: Record<DiagonalRule, string> = {
  EVERY_FIVE: 'Every diagonal 5 ft (PHB)',
  FIVE_TEN_FIVE: '5-10-5 (DMG variant)',
};
function coverageLabels(cell: string): Record<CoverageRule, string> {
  return {
    CENTRE: `The ${cell}'s centre (default)`,
    HALF: `At least half the ${cell} (DMG)`,
    ANY_PART: `Any part of the ${cell} (XGE)`,
  };
}

interface MapSetupFormProps {
  encounterId: string;
  /** The encounter's campaign, whose map library the form offers; none leaves the library out. */
  campaignId?: string;
  /** The map as it is, to change it; none to open one. */
  current: BattleMap | null;
  onSaved: (map: BattleMap) => void;
  onCancel?: () => void;
  /** A token's creature's name, so the warning names the tokens a smaller map takes off (review 25). */
  nameOf?: (participantId: string) => string | undefined;
}

const MOST_CELLS = 200;

/** How many whole columns and rows of a grid fit over an image, each at least one and at most the server's 200. */
function cellsOver(image: ImageAsset, geometry: GridGeometry): { columns: number; rows: number } {
  // Hex rows and columns overlap, so the counts come from the grid's own extent rather than a division
  let columns = 1;
  while (columns < MOST_CELLS && gridExtent(geometry, columns + 1, 1).x <= image.width) columns++;
  let rows = 1;
  while (rows < MOST_CELLS && gridExtent(geometry, 1, rows + 1).y <= image.height) rows++;
  return { columns, rows };
}

const SIZE_LABELS: Record<GridType, string> = {
  SQUARE: 'Square size (px)',
  HEX_POINTY: 'Hex width (px)',
  HEX_FLAT: 'Hex height (px)',
};

/**
 * Opens an encounter's Battle Map or changes it (D246): the grid, the Diagonal Rule (squares only) and Coverage Rule,
 * and a plain grid of a chosen size or an uploaded image with the grid's cell size and offset over it. Tokens that no
 * longer fit come off the map when it is saved. With the campaign given, the settings can be filled from the
 * campaign's map library or saved to it.
 */
export default function MapSetupForm({ encounterId, campaignId, current, onSaved, onCancel, nameOf }: MapSetupFormProps) {
  const [gridType, setGridType] = useState<GridType>(current?.gridType ?? 'SQUARE');
  const [diagonalRule, setDiagonalRule] = useState<DiagonalRule>(current?.diagonalRule ?? 'EVERY_FIVE');
  const [coverageRule, setCoverageRule] = useState<CoverageRule>(current?.coverageRule ?? 'CENTRE');
  const [background, setBackground] = useState<ImageAsset | null>(current?.background ?? null);
  const [width, setWidth] = useState(String(current?.widthCells ?? 20));
  const [height, setHeight] = useState(String(current?.heightCells ?? 15));
  const [cellSize, setCellSize] = useState(String(current?.cellSizePx ?? DEFAULT_CELL_PX));
  const [offsetX, setOffsetX] = useState(String(current?.offsetXPx ?? 0));
  const [offsetY, setOffsetY] = useState(String(current?.offsetYPx ?? 0));
  const [uploading, setUploading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // A new background sizes the grid to fill it at the current cell size
  const fillImage = (image: ImageAsset) => {
    const { columns, rows } = cellsOver(image, {
      gridType, cellSize: Number(cellSize) || DEFAULT_CELL_PX, offsetX: Number(offsetX) || 0, offsetY: Number(offsetY) || 0,
    });
    setWidth(String(columns));
    setHeight(String(rows));
  };

  async function upload(file: File) {
    setError(null);
    if (file.size > MAX_UPLOAD_BYTES) {
      setError('The image is over 15 MB');
      return;
    }
    setUploading(true);
    try {
      const { data } = await imageApi.upload(file);
      setBackground(data);
      fillImage(data);
    } catch (err) {
      setError(apiErrorMessage(err));
    } finally {
      setUploading(false);
    }
  }

  const settings = (): MapSettings => ({
    gridType,
    widthCells: Number(width),
    heightCells: Number(height),
    diagonalRule,
    coverageRule,
    backgroundImageId: background?.id ?? null,
    cellSizePx: Number(cellSize),
    offsetXPx: background ? Number(offsetX) : 0,
    offsetYPx: background ? Number(offsetY) : 0,
  });

  // A saved map's settings fill the form as a copy; nothing is saved until the DM saves the map (D246)
  const fillFrom = (saved: SavedMap) => {
    setGridType(saved.gridType);
    setDiagonalRule(saved.diagonalRule);
    setCoverageRule(saved.coverageRule);
    setBackground(saved.background ?? null);
    setWidth(String(saved.widthCells));
    setHeight(String(saved.heightCells));
    setCellSize(String(saved.cellSizePx));
    setOffsetX(String(saved.offsetXPx));
    setOffsetY(String(saved.offsetYPx));
  };

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaving(true);
    setError(null);
    try {
      const { data } = await mapApi.open(encounterId, settings());
      onSaved(data);
    } catch (err) {
      setError(apiErrorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  const cell = gridType === 'SQUARE' ? 'square' : 'hex';
  // Saving takes these off the map, so the DM is told before, not after
  const droppedTokens = (current?.tokens ?? [])
    .filter(t => !fits(gridType, t.size, t.x, t.y, Number(width) || 0, Number(height) || 0));
  const dropped = droppedTokens.length;
  const droppedNames = droppedTokens.map(t => nameOf?.(t.participantId)).filter((name): name is string => !!name);
  const blurry = background !== null && Math.max(background.width, background.height) < BLURRY_BELOW_PX;
  const previewUrl = useImageUrl(background?.url);

  return (
    <form onSubmit={submit} className="bg-card border border-rule p-4 space-y-4 max-w-2xl" aria-label="Map settings">
      <h2 className="font-heading text-[18px] font-bold text-ink">{current ? 'Map settings' : 'Open a battle map'}</h2>
      <div className="grid gap-3 sm:grid-cols-2">
        <Select label="Grid" value={gridType} onChange={event => setGridType(event.target.value as GridType)}>
          {Object.entries(GRID_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </Select>
        {gridType === 'SQUARE' && (
          <Select label="Diagonals" value={diagonalRule} onChange={event => setDiagonalRule(event.target.value as DiagonalRule)}>
            {Object.entries(DIAGONAL_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </Select>
        )}
        <Select label={`An area covers a ${cell} when it covers`} value={coverageRule}
          onChange={event => setCoverageRule(event.target.value as CoverageRule)}>
          {Object.entries(coverageLabels(cell)).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </Select>
      </div>

      <fieldset className="space-y-2">
        <legend className="font-heading text-[14px] font-semibold tracking-[0.08em] uppercase text-muted">Background</legend>
        <div className="flex flex-wrap items-center gap-3">
          <label className="inline-flex items-center gap-2 min-h-11 px-3 bg-page-alt border border-rule cursor-pointer font-body text-[15px] font-semibold text-ink">
            {uploading ? 'Uploading…' : background ? 'Replace image' : 'Upload an image'}
            <input type="file" accept="image/png,image/jpeg,image/webp" className="sr-only" disabled={uploading}
              onChange={event => { const file = event.target.files?.[0]; if (file) void upload(file); event.target.value = ''; }} />
          </label>
          {background && (
            <Button variant="ghost" onClick={() => setBackground(null)}>Use a plain grid</Button>
          )}
          <span className="font-body text-[14px] text-muted">PNG, JPEG or WebP, up to 15 MB; shrunk to 4,096 px.</span>
        </div>
        {background && (
          <p className="font-body text-[14px] text-muted">{background.width} × {background.height} px</p>
        )}
        {blurry && (
          <p role="note" className="font-body text-[14px] font-semibold text-cls-fighter">
            This image is under {BLURRY_BELOW_PX.toLocaleString()} px, so the map may look blurry when zoomed in.
          </p>
        )}
        {previewUrl && <img src={previewUrl} alt="The uploaded background" className="max-h-40 border border-rule" />}
      </fieldset>

      <div className="grid gap-3 grid-cols-2 sm:grid-cols-3">
        <Input label="Columns" type="number" min={1} max={200} required value={width} onChange={event => setWidth(event.target.value)} />
        <Input label="Rows" type="number" min={1} max={200} required value={height} onChange={event => setHeight(event.target.value)} />
        <Input label={SIZE_LABELS[gridType]} type="number" min={8} max={1024} step="any"
          required value={cellSize} onChange={event => setCellSize(event.target.value)} />
        {background && (
          <>
            <Input label="Grid offset x (px)" type="number" step="any" min={-4096} max={4096} value={offsetX}
              onChange={event => setOffsetX(event.target.value)} />
            <Input label="Grid offset y (px)" type="number" step="any" min={-4096} max={4096} value={offsetY}
              onChange={event => setOffsetY(event.target.value)} />
            <div className="flex items-end">
              <Button variant="secondary" onClick={() => fillImage(background)}>Fill the image</Button>
            </div>
          </>
        )}
      </div>
      <p className="font-body text-[14px] text-muted">Each {cell} is 5 ft. Tokens that no longer fit come off the map.</p>
      {dropped > 0 && (
        <p role="note" className="font-body text-[14px] font-semibold text-cls-fighter">
          {dropped === 1 ? '1 token no longer fits' : `${dropped} tokens no longer fit`}
          {droppedNames.length > 0 && ` (${droppedNames.join(', ')})`} and will come off the map when you save.
        </p>
      )}

      {campaignId && <MapLibrarySection campaignId={campaignId} settings={settings} onPick={fillFrom} />}

      {error && <p role="alert" className="font-body text-[15px] font-semibold text-debuff">{error}</p>}
      <div className="flex gap-2">
        <Button type="submit" loading={saving} disabled={uploading}>{current ? 'Save' : 'Open the map'}</Button>
        {onCancel && <Button variant="ghost" onClick={onCancel}>Cancel</Button>}
      </div>
    </form>
  );
}
