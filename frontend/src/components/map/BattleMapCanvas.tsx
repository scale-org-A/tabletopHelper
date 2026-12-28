import { memo, useCallback, useEffect, useMemo, useRef, useState, type DragEvent } from 'react';
import Konva from 'konva';
import { Circle, Group, Image as KonvaImage, Label, Layer, Rect, Shape, Stage, Tag, Text } from 'react-konva';
import type { BattleMap, CreatureSize, MapToken } from '../../types/map';
import type { EncounterParticipant } from '../../types/encounter';
import {
  anchorFor, cellAt, fits, fromFeet, gridExtent, hexCorners, initials, toFeet, tokenPlacement, type Cell,
  type GridGeometry, type Point,
} from '../../map/grid';
import type { RangeBands } from '../../map/rangeOverlay';
import type { AreaTemplateView } from '../../map/useAreaTargets';
import type { LastingAreaView } from '../../map/lastingAreas';
import { useCanvasImage } from '../../map/canvasImages';
import { tokenFace } from '../../map/tokenFace';
import { labelFontSize, labelZoom, layoutLabels, type LabelLayout } from '../../map/tokenLabel';
import { clearHandle, fitView, handleBeyond, type MapBox, type TokenCircle } from '../../map/canvasLayout';
import { canvasColour } from './canvasColours';
import IconButton from '../ui/IconButton';
import { PARTICIPANT_DRAG_TYPE } from './dragTypes';

// Several fingers can drag and pinch at once
Konva.hitOnDragEnabled = true;

/** Set on a token whose drag a pinch stopped, so the drop puts it back rather than moving it. */
const DRAG_CANCELLED = 'dragCancelled';

/** Drag previews go out at most 15 times a second (D246). */
const DRAG_PREVIEW_MS = 1000 / 15;
const MIN_SCALE = 0.05;
const MAX_SCALE = 8;
/** How much the zoom buttons zoom by. */
const ZOOM_STEP = 1.25;
/** How much a wheel's scroll zooms by, per pixel scrolled, so a trackpad's small steps zoom smoothly. */
const WHEEL_ZOOM_PER_PIXEL = 0.002;
/** The space fitting leaves at the map's sides, and its right and bottom, clear of the zoom buttons. */
const FIT_MARGIN = 8;
const FIT_BUTTONS_MARGIN = 56;
/** How far the pointer must move, in screen pixels, before a press on a template becomes a drag, so a tap still taps. */
const TEMPLATE_DRAG_DISTANCE = 4;
/** A template's turning handle's radius on screen, for a fingertip (WCAG's 44 px target). */
const HANDLE_SCREEN_RADIUS = 22;
/** How far past the template's far edge the handle's edge sits, on screen, so it covers neither it nor a token there. */
const HANDLE_SCREEN_GAP = 6;
/** A template wider than this on screen is grabbed by its edge and origin only, so a finger can pan across its inside. */
const LARGE_TEMPLATE_SCREEN_PX = 200;
/** How wide a large template's edge is to grab, on screen. */
const EDGE_GRAB_SCREEN_PX = 22;
/** A box narrower than this, a phone's, fits the part of the map a picker is about rather than the whole map. */
const NARROW_BOX_PX = 640;
/** A fill that can't be seen, so a template's inside can be grabbed: hit testing ignores how see-through it is. */
const HIT_ONLY = 'rgba(0, 0, 0, 0.001)';

export interface BattleMapCanvasProps {
  map: BattleMap;
  drags: Readonly<Record<string, Point>>;
  participants: EncounterParticipant[];
  /**
   * The background's address on the API (the map's background URL), fetched signed in and decoded once for every map on
   * the page (map/canvasImages).
   */
  backgroundUrl: string | null;
  /** Whether the user may move this participant's token. */
  canMove: (participantId: string) => boolean;
  /** A token dropped at a new anchor cell. */
  onMove: (participantId: string, cell: Cell, size: CreatureSize) => void;
  /** A token dropped where it doesn't fit, so it went back. */
  onMoveRefused: () => void;
  /** Where a token being dragged is now, in cells from the grid's origin. */
  onDragPreview: (participantId: string, position: Point) => void;
  onDragStateChange: (participantId: string, dragging: boolean) => void;
  /** A participant chosen in the side panel to place with the next tap on the map. */
  armedParticipantId: string | null;
  /** A cell tapped while a participant is armed, or the cell a side panel entry was dropped on. */
  onPlace: (participantId: string, cell: Cell) => void;
  /** What the overlay draws over the tokens: a chosen action's range and the targets' marks (D246). */
  overlay?: MapOverlay | null;
  /** Pick mode: a tapped token, for choosing targets (D246). */
  onTokenTap?: (participantId: string) => void;
  /**
   * The part of the map a picker is about, in map pixels, as the actor and its reach: on a phone's narrow box the map
   * opens fitted to it rather than to the whole map, so its tokens are big enough to tap (review 25).
   */
  focus?: MapBox | null;
}

/** How a token is marked in pick mode: chosen, chosen by the DM's override, or one that can't be picked. */
export type TokenMark = 'chosen' | 'override' | 'ineligible';

/**
 * What the overlays draw (D246), worked out once per selection rather than per frame: under the tokens, the lasting
 * areas and the cells within the chosen action's normal range or reach and, lighter, its long range; over them, a mark
 * on each token that has one and the Area Template being aimed.
 */
export interface MapOverlay {
  range?: RangeBands | null;
  marks?: Readonly<Record<string, TokenMark>>;
  /** An Area Template being aimed (D246, phase 4): dragged or tapped to move, turned by its handle. */
  template?: AreaTemplateView | null;
  /** The lasting areas of Spell Effects on the map, each labelled with its spell (D246, phase 5). */
  areas?: readonly LastingAreaView[] | null;
}

function geometryOf(map: BattleMap): GridGeometry {
  return { gridType: map.gridType, cellSize: map.cellSizePx, offsetX: map.offsetXPx, offsetY: map.offsetYPx };
}

/**
 * The Battle Map drawn with react-konva (D246), in three layers: the background and grid, drawn once and ignoring
 * input; the tokens; and an overlay over them, a chosen action's range and the marks of pick mode (D246), in which a
 * tapped token goes to `onTokenTap` rather than placing anything. It opens fitted to its box;
 * pinching, the wheel with Ctrl held (as a trackpad pinch sends it) and the buttons zoom, and dragging empty space
 * pans; a plain wheel scrolls the page past the map. It fits its box again when the box changes size, until the user
 * zooms or pans. Token drags are Konva's own, outside React, and only their previews and drops reach the page.
 */
export default function BattleMapCanvas(props: BattleMapCanvasProps) {
  const { map, participants, backgroundUrl, armedParticipantId, onPlace } = props;
  const boxRef = useRef<HTMLDivElement>(null);
  const stageRef = useRef<Konva.Stage>(null);
  const tokensRef = useRef<Konva.Layer>(null);
  const [box, setBox] = useState({ width: 0, height: 0 });
  const [view, setView] = useState({ scale: 1, x: 0, y: 0 });
  const fittedFor = useRef<string | null>(null);
  // Whether the user has zoomed or panned since the map was last fitted
  const userMoved = useRef(false);
  const geometry = useMemo(() => geometryOf(map), [map]);
  const background = useCanvasImage(backgroundUrl, true, true);
  const extent = useMemo(() => {
    const grid = gridExtent(geometry, map.widthCells, map.heightCells);
    return background
      ? { x: Math.max(grid.x, background.naturalWidth), y: Math.max(grid.y, background.naturalHeight) }
      : grid;
  }, [geometry, map.widthCells, map.heightCells, background]);

  useEffect(() => {
    const element = boxRef.current;
    if (!element) return;
    const observer = new ResizeObserver(([entry]) => {
      setBox({ width: entry.contentRect.width, height: entry.contentRect.height });
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  // On a phone, the part of the map a picker is about; elsewhere, or without one, the whole map
  const focus = props.focus ?? null;
  const fitTarget = useMemo<MapBox>(() => (focus && box.width < NARROW_BOX_PX ? focus
    : { x: 0, y: 0, width: extent.x, height: extent.y }), [focus, box.width, extent]);
  const fit = useCallback(() => {
    if (box.width === 0 || box.height === 0) return;
    userMoved.current = false;
    // Clear of the zoom buttons along the bottom
    const room = { x: box.width - 2 * FIT_MARGIN, y: box.height - FIT_MARGIN - FIT_BUTTONS_MARGIN };
    setView(fitView(fitTarget, extent, room, FIT_MARGIN, MIN_SCALE));
  }, [box, extent, fitTarget]);

  // Fitted when the grid's extent or the part fitted changes, as when the DM changes its settings, and when its box
  // changes size, unless the user has zoomed or panned since
  useEffect(() => {
    if (box.width === 0 || box.height === 0) return;
    const extentKey = `${extent.x}|${extent.y}|${fitTarget.x}|${fitTarget.y}|${fitTarget.width}|${fitTarget.height}`;
    if (fittedFor.current !== extentKey || !userMoved.current) {
      fittedFor.current = extentKey;
      fit();
    }
  }, [box, extent, fit, fitTarget]);

  const zoomAt = useCallback((pointer: Point, factor: number) => {
    userMoved.current = true;
    setView(current => {
      const scale = Math.min(MAX_SCALE, Math.max(MIN_SCALE, current.scale * factor));
      const anchor = { x: (pointer.x - current.x) / current.scale, y: (pointer.y - current.y) / current.scale };
      return { scale, x: pointer.x - anchor.x * scale, y: pointer.y - anchor.y * scale };
    });
  }, []);

  // Only with Ctrl held, as a trackpad pinch sends it, so the page still scrolls past the map
  const handleWheel = (event: Konva.KonvaEventObject<WheelEvent>) => {
    const { ctrlKey, metaKey, deltaY } = event.evt;
    if (!(ctrlKey || metaKey) || deltaY === 0) return;
    event.evt.preventDefault();
    const pointer = stageRef.current?.getPointerPosition();
    if (pointer) zoomAt(pointer, Math.exp(-deltaY * WHEEL_ZOOM_PER_PIXEL));
  };

  // Two fingers zoom about their midpoint
  const pinch = useRef<{ distance: number; centre: Point } | null>(null);
  const handleTouchMove = (event: Konva.KonvaEventObject<TouchEvent>) => {
    const touches = event.evt.touches;
    if (touches.length !== 2) {
      pinch.current = null;
      return;
    }
    event.evt.preventDefault();
    const stage = stageRef.current;
    // A pinch zooms rather than panning or dragging a template or a token, which goes back where it was; looked for
    // once, as the second finger lands, not on every frame
    if (!pinch.current && stage) {
      if (stage.isDragging()) stage.stopDrag();
      stage.find('.area-template, .token').forEach(node => {
        if (!node.isDragging()) return;
        node.setAttr(DRAG_CANCELLED, true);
        node.stopDrag();
      });
    }
    const rect = stage?.container().getBoundingClientRect();
    if (!rect) return;
    const a = { x: touches[0].clientX - rect.left, y: touches[0].clientY - rect.top };
    const b = { x: touches[1].clientX - rect.left, y: touches[1].clientY - rect.top };
    const distance = Math.hypot(a.x - b.x, a.y - b.y);
    const centre = { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 };
    if (pinch.current) zoomAt(centre, distance / pinch.current.distance);
    pinch.current = { distance, centre };
  };

  /** The point under the pointer in map pixels. */
  const mapPointer = useCallback((): Point | null => {
    const stage = stageRef.current;
    const pointer = stage?.getPointerPosition();
    if (!stage || !pointer) return null;
    return { x: (pointer.x - stage.x()) / stage.scaleX(), y: (pointer.y - stage.y()) / stage.scaleY() };
  }, []);

  const handleTap = (event: Konva.KonvaEventObject<MouseEvent | TouchEvent>) => {
    // A token under a template is still tapped through it
    const pointer = stageRef.current?.getPointerPosition();
    const under = event.target.findAncestor('.area-template', true) && pointer
      ? tokensRef.current?.getIntersection(pointer) ?? null : null;
    const token = (under ?? event.target).findAncestor('.token', true);
    if (token && props.onTokenTap) {
      props.onTokenTap(token.id());
      return;
    }
    // Elsewhere, a tap moves the template there, or turns a Self one to face it
    const template = props.overlay?.template;
    if (template && !token) {
      const point = mapPointer();
      if (point) template.moveTo(toFeet(geometry, point));
      return;
    }
    if (!armedParticipantId || token) return;
    const point = mapPointer();
    if (point) onPlace(armedParticipantId, cellAt(geometry, point));
  };

  const handleDrop = (event: DragEvent<HTMLDivElement>) => {
    const participantId = event.dataTransfer.getData(PARTICIPANT_DRAG_TYPE);
    const stage = stageRef.current;
    if (!participantId || !stage) return;
    event.preventDefault();
    stage.setPointersPositions(event.nativeEvent);
    const point = mapPointer();
    if (point) onPlace(participantId, cellAt(geometry, point));
  };

  const byId = useMemo(() => new Map(participants.map(p => [p.id, p])), [participants]);
  const template = props.overlay?.template ?? null;
  // The names under the tokens follow the zoom in steps, so zooming redraws the tokens only now and then
  const labelScale = labelZoom(view.scale);
  // Where each token's name goes, laid out once per map, names or zoom step, so side by side ones don't run together
  // or under a neighbour; the tokens go in the order they are drawn, a later one covering an earlier one's name
  const labels = useMemo(() => {
    const fontSize = labelFontSize(geometry.cellSize, labelScale);
    return layoutLabels(map.tokens.flatMap(token => {
      const participant = byId.get(token.participantId);
      if (!participant) return [];
      const { centre, radius } = tokenPlacement(geometry, token.size, { x: token.x, y: token.y }, token.quarter);
      return [{ id: token.participantId, name: participant.displayName, x: centre.x, y: centre.y, radius }];
    }), geometry.cellSize, fontSize);
  }, [map.tokens, byId, geometry, labelScale]);
  // Where the tokens are, for a template's handle to keep clear of
  const tokenCircles = useMemo<TokenCircle[]>(() => map.tokens.map(token => {
    const { centre, radius } = tokenPlacement(geometry, token.size, { x: token.x, y: token.y }, token.quarter);
    return { x: centre.x, y: centre.y, radius };
  }), [map.tokens, geometry]);
  const gridColour = canvasColour('var(--color-rule)', '#bbbbbb');
  const paper = canvasColour('var(--color-card)', '#ffffff');
  const gridEnd = gridExtent(geometry, map.widthCells, map.heightCells);

  return (
    <div ref={boxRef} className="relative w-full h-full min-h-[320px] bg-page-alt overflow-hidden touch-none"
      onDragOver={event => { if (event.dataTransfer.types.includes(PARTICIPANT_DRAG_TYPE)) event.preventDefault(); }}
      onDrop={handleDrop}>
      {box.width > 0 && (
        <Stage ref={stageRef} width={box.width} height={box.height} scaleX={view.scale} scaleY={view.scale}
          x={view.x} y={view.y} draggable
          onDragEnd={event => {
            if (event.target !== stageRef.current) return;
            userMoved.current = true;
            setView(current => ({ ...current, x: event.target.x(), y: event.target.y() }));
          }}
          onWheel={handleWheel} onTouchMove={handleTouchMove} onTouchEnd={() => { pinch.current = null; }}
          onClick={handleTap} onTap={handleTap}>
          <Layer listening={false}>
            {background
              ? <KonvaImage image={background} x={0} y={0} />
              : <Rect x={0} y={0} width={extent.x} height={extent.y} fill={paper} />}
            <GridLines geometry={geometry} width={map.widthCells} height={map.heightCells} colour={gridColour} />
            {/* Where the grid ends over a larger background */}
            {background && (
              <Rect x={0} y={0} width={gridEnd.x} height={gridEnd.y} stroke={gridColour} perfectDrawEnabled={false}
                strokeWidth={Math.max(2, geometry.cellSize / 20)} />
            )}
          </Layer>
          {/* Lasting areas and a chosen action's range, under the tokens so they stay seen and tappable; a layer of
              their own, so a token or template drag doesn't redraw their cells (D246, review 25) */}
          <Layer listening={false}>
            {props.overlay?.areas && props.overlay.areas.length > 0 && (
              <LastingAreas geometry={geometry} areas={props.overlay.areas} labelScale={labelScale} />
            )}
            {props.overlay?.range && <RangeCells geometry={geometry} bands={props.overlay.range} />}
          </Layer>
          <Layer ref={tokensRef}>
            {map.tokens.map(token => {
              const participant = byId.get(token.participantId);
              if (!participant) return null;
              return (
                <TokenNode key={token.participantId} token={token} participant={participant} geometry={geometry}
                  widthCells={map.widthCells} heightCells={map.heightCells} preview={props.drags[token.participantId]}
                  labelScale={labelScale} label={labels.get(token.participantId)}
                  movable={props.canMove(token.participantId)} onMove={props.onMove}
                  onMoveRefused={props.onMoveRefused} onDragPreview={props.onDragPreview}
                  onDragStateChange={props.onDragStateChange} />
              );
            })}
          </Layer>
          {/* An area's template and the target marks over the tokens (D246); only a template answers the pointer */}
          <Layer listening={template !== null}>
            {template && (
              <AreaTemplateNode geometry={geometry} template={template} scale={view.scale} pointer={mapPointer}
                tokens={tokenCircles} />
            )}
            {props.overlay?.marks && <TokenMarks geometry={geometry} tokens={map.tokens} marks={props.overlay.marks} />}
          </Layer>
        </Stage>
      )}
      <div className="absolute right-2 bottom-2 flex gap-1">
        <IconButton label="Zoom in" onClick={() => zoomAt({ x: box.width / 2, y: box.height / 2 }, ZOOM_STEP)}
          className="min-h-11 min-w-11 bg-card border border-rule text-ink font-semibold">+</IconButton>
        <IconButton label="Zoom out" onClick={() => zoomAt({ x: box.width / 2, y: box.height / 2 }, 1 / ZOOM_STEP)}
          className="min-h-11 min-w-11 bg-card border border-rule text-ink font-semibold">−</IconButton>
        <button type="button" onClick={fit}
          className="min-h-11 px-3 bg-card border border-rule text-ink font-body text-[14px] font-semibold">Fit</button>
      </div>
    </div>
  );
}

/** Traces one cell's outline: a square, or a hex's six sides. */
function traceCell(context: Konva.Context, geometry: GridGeometry, cell: Cell) {
  if (geometry.gridType === 'SQUARE') {
    const { cellSize, offsetX, offsetY } = geometry;
    context.rect(offsetX + cell.x * cellSize, offsetY + cell.y * cellSize, cellSize, cellSize);
    return;
  }
  const corners = hexCorners(geometry, cell);
  context.moveTo(corners[0].x, corners[0].y);
  for (let i = 1; i < 6; i++) context.lineTo(corners[i].x, corners[i].y);
  context.closePath();
}

/**
 * A chosen action's reach (D246): the cells within normal range or reach shaded, and those within long range more
 * lightly; each band one shape, redrawn only when the bands change.
 */
const RangeCells = memo(function RangeCells({ geometry, bands }: { geometry: GridGeometry; bands: RangeBands }) {
  const colour = canvasColour('var(--color-buff)', '#2f855a');
  const band = (cells: Cell[]) => (context: Konva.Context, shape: Konva.Shape) => {
    context.beginPath();
    for (const cell of cells) traceCell(context, geometry, cell);
    context.fillShape(shape);
  };
  return (
    <>
      {bands.long.length > 0 && (
        <Shape fill={colour} opacity={0.1} perfectDrawEnabled={false} sceneFunc={band(bands.long)} listening={false} />
      )}
      <Shape fill={colour} opacity={0.24} perfectDrawEnabled={false} sceneFunc={band(bands.normal)} listening={false} />
    </>
  );
});

/**
 * The lasting areas of Spell Effects (D246, phase 5): each area's cells lightly shaded in the warlock purple, unlike a
 * template being aimed, its outline dashed, and its spell and caster named in the middle. Ignores the pointer, and
 * redraws only when an area or the zoom step of the labels changes.
 */
const LastingAreas = memo(function LastingAreas({ geometry, areas, labelScale }:
  { geometry: GridGeometry; areas: readonly LastingAreaView[]; labelScale: number }) {
  const colour = canvasColour('var(--color-cls-warlock)', '#7c3aed');
  const card = canvasColour('var(--color-card)', '#ffffff');
  const pixels = geometry.cellSize / 5;
  const fontSize = labelFontSize(geometry.cellSize, labelScale);
  const stroke = Math.max(1.5, geometry.cellSize / 30);
  return (
    <Group listening={false} name="lasting-areas">
      {areas.map(area => {
        const at = fromFeet(geometry, area.labelAt);
        const outline = area.outline;
        return (
          <Group key={area.effectId}>
            <Shape fill={colour} opacity={0.14} perfectDrawEnabled={false}
              sceneFunc={(context, shape) => {
                context.beginPath();
                for (const cell of area.cells) traceCell(context, geometry, cell);
                context.fillShape(shape);
              }} />
            {outline.kind === 'circle' ? (
              <Circle x={fromFeet(geometry, outline.centre).x} y={fromFeet(geometry, outline.centre).y}
                radius={outline.radius * pixels} stroke={colour} strokeWidth={stroke}
                dash={[stroke * 4, stroke * 3]} perfectDrawEnabled={false} />
            ) : (
              <Shape stroke={colour} strokeWidth={stroke} dash={[stroke * 4, stroke * 3]} perfectDrawEnabled={false}
                sceneFunc={(context, shape) => {
                  const points = outline.points.map(p => fromFeet(geometry, p));
                  context.beginPath();
                  context.moveTo(points[0].x, points[0].y);
                  for (let i = 1; i < points.length; i++) context.lineTo(points[i].x, points[i].y);
                  context.closePath();
                  context.strokeShape(shape);
                }} />
            )}
            <Label x={at.x} y={at.y} opacity={0.9}>
              <Tag fill={card} pointerDirection="down" pointerWidth={0} pointerHeight={0} cornerRadius={2} />
              <Text text={area.label} fontSize={fontSize} fill={colour} fontStyle="bold" padding={fontSize / 5} />
            </Label>
          </Group>
        );
      })}
    </Group>
  );
});

/**
 * The marks on tokens in pick mode (D246): a thick ring round each chosen one, dashed for the DM's override, and a
 * grey wash over each that can't be picked. Drawn over the tokens at their saved places, so the tokens themselves don't
 * redraw when the choice changes.
 */
const TokenMarks = memo(function TokenMarks({ geometry, tokens, marks }:
  { geometry: GridGeometry; tokens: MapToken[]; marks: Readonly<Record<string, TokenMark>> }) {
  const ink = canvasColour('var(--color-ink)', '#1c1917');
  const warn = canvasColour('var(--color-debuff)', '#c53030');
  const wash = canvasColour('var(--color-page-alt)', '#e7e5e4');
  return (
    <Group listening={false}>
      {tokens.map(token => {
        const mark = marks[token.participantId];
        if (!mark) return null;
        const { centre, radius } = tokenPlacement(geometry, token.size, { x: token.x, y: token.y }, token.quarter);
        if (mark === 'ineligible') {
          return <Circle key={token.participantId} x={centre.x} y={centre.y} radius={radius} fill={wash} opacity={0.65}
            perfectDrawEnabled={false} />;
        }
        return (
          <Circle key={token.participantId} x={centre.x} y={centre.y} radius={radius * 1.12}
            stroke={mark === 'override' ? warn : ink} strokeWidth={Math.max(2, radius / 5)}
            dash={mark === 'override' ? [radius / 3, radius / 5] : undefined} perfectDrawEnabled={false} />
        );
      })}
    </Group>
  );
});

/**
 * An Area Template being aimed (D246, phase 4): the cells it covers shaded as one shape, its outline over them, and a
 * handle at a cone's, cube's or line's far end that turns it. An area on a point is dragged by its outline, snapping to
 * the grid's intersections as it goes, and the covered cells are worked out again only when the snapped origin changes,
 * not per frame; a player's can't be dragged beyond its range. A Self cone, cube or line turns about its user instead
 * as it is dragged. Out of range (only the DM may leave it so) it is greyed and dashed.
 */
const AreaTemplateNode = memo(function AreaTemplateNode({ geometry, template, scale, pointer, tokens }:
  { geometry: GridGeometry; template: AreaTemplateView; scale: number; pointer: () => Point | null;
    tokens: readonly TokenCircle[] }) {
  const live = canvasColour('var(--color-evo)', '#dc2626');
  const grey = canvasColour('var(--color-faint)', '#57524c');
  const card = canvasColour('var(--color-card)', '#ffffff');
  const colour = template.outOfRange ? grey : live;
  const origin = fromFeet(geometry, template.origin);
  const pixels = geometry.cellSize / 5;
  const handleRadius = HANDLE_SCREEN_RADIUS / scale;
  const dash = template.outOfRange ? [8 / scale, 6 / scale] : undefined;
  const cellsShape = useCallback((context: Konva.Context, shape: Konva.Shape) => {
    context.beginPath();
    for (const cell of template.cells) traceCell(context, geometry, cell);
    context.fillShape(shape);
  }, [template.cells, geometry]);
  const outline = template.outline;
  // The outline relative to the origin, so the group moves it as one
  const relative = outline.kind === 'polygon'
    ? outline.points.flatMap(p => [(p.x - template.origin.x) * pixels, (p.y - template.origin.y) * pixels])
    : [];
  // The handle sits past the far end, its edge a little beyond it, so it covers neither the template nor a token at its
  // edge, and stays a fingertip's size (review 25); moved aside or further out to clear a token beyond the edge, or,
  // where none is clear, faint enough to show the token, which a tap there still reaches (recheck L-N4)
  const handleOffset = (HANDLE_SCREEN_RADIUS + HANDLE_SCREEN_GAP) / scale;
  const placedHandle = template.handle && template.farEdge
    ? clearHandle(origin, [fromFeet(geometry, template.farEdge[0]), fromFeet(geometry, template.farEdge[1])],
      handleOffset, handleRadius, tokens)
    : template.handle
      ? { at: handleBeyond(origin, fromFeet(geometry, template.handle), handleOffset), clear: true }
      : null;
  const handle = placedHandle?.at ?? null;
  // A template big on screen is grabbed by its edge or its origin, so a finger can still pan across its inside (review
  // 25); a tap inside still moves it there
  const across = outline.kind === 'circle' ? outline.radius * 2 * pixels
    : Math.max(...relative.filter((_, i) => i % 2 === 0)) - Math.min(...relative.filter((_, i) => i % 2 === 0));
  const large = across * scale > LARGE_TEMPLATE_SCREEN_PX;
  const insideFill = large ? undefined : HIT_ONLY;
  // Faces the pointer and stays where it is: a drag that turns rather than moves
  const turnTo = (node: Konva.Node, at: Point) => {
    const point = pointer();
    if (point) template.aimAt(toFeet(geometry, point));
    node.position(at);
  };
  const cursor = (event: Konva.KonvaEventObject<MouseEvent>, value: string) => {
    const container = event.target.getStage()?.container();
    if (container) container.style.cursor = value;
  };

  return (
    <>
      <Shape fill={colour} opacity={template.outOfRange ? 0.18 : 0.28} perfectDrawEnabled={false}
        sceneFunc={cellsShape} listening={false} />
      <Group name="area-template" x={origin.x} y={origin.y} draggable={template.mode !== 'fixed'}
        dragDistance={TEMPLATE_DRAG_DISTANCE}
        onMouseEnter={event => cursor(event, template.mode === 'fixed' ? '' : 'move')}
        onMouseLeave={event => cursor(event, '')}
        onDragMove={event => {
          const node = event.target;
          if (template.mode === 'aim') {
            turnTo(node, origin);
            return;
          }
          // Snapped to where the template would go; a player's stays put beyond its range
          const snapped = template.place(toFeet(geometry, node.position()));
          node.position(fromFeet(geometry, snapped ?? template.origin));
          if (snapped) template.moveTo(snapped);
        }}
        onDragEnd={event => event.target.position(fromFeet(geometry, template.origin))}>
        {outline.kind === 'circle' ? (
          <Circle x={0} y={0} radius={outline.radius * pixels} stroke={colour} strokeWidth={2 / scale}
            fill={insideFill} hitStrokeWidth={EDGE_GRAB_SCREEN_PX / scale} dash={dash} perfectDrawEnabled={false} />
        ) : (
          <Shape stroke={colour} strokeWidth={2 / scale} dash={dash} perfectDrawEnabled={false}
            fill={insideFill} hitStrokeWidth={EDGE_GRAB_SCREEN_PX / scale}
            sceneFunc={(context, shape) => {
              context.beginPath();
              context.moveTo(relative[0], relative[1]);
              for (let i = 2; i < relative.length; i += 2) context.lineTo(relative[i], relative[i + 1]);
              context.closePath();
              context.fillStrokeShape(shape);
            }} />
        )}
        <Circle x={0} y={0} radius={4 / scale} fill={colour} listening={false} perfectDrawEnabled={false} />
        {/* A large template's origin, grabbed with a fingertip */}
        {large && <Circle x={0} y={0} radius={HANDLE_SCREEN_RADIUS / scale} fill={HIT_ONLY} perfectDrawEnabled={false} />}
      </Group>
      {handle && template.turns && (
        <Circle name="area-template" x={handle.x} y={handle.y} radius={handleRadius} fill={card} stroke={colour}
          strokeWidth={2 / scale} opacity={placedHandle?.clear === false ? 0.55 : 0.9} draggable
          dragDistance={TEMPLATE_DRAG_DISTANCE}
          perfectDrawEnabled={false}
          onMouseEnter={event => cursor(event, 'grab')} onMouseLeave={event => cursor(event, '')}
          onDragMove={event => turnTo(event.target, handle)}
          onDragEnd={event => event.target.position(handle)} />
      )}
    </>
  );
});

/** The grid, drawn as one shape; redrawn only when the grid changes. */
const GridLines = memo(function GridLines({ geometry, width, height, colour }:
  { geometry: GridGeometry; width: number; height: number; colour: string }) {
  // A hex grid's corners, worked out once rather than on every redraw
  const hexes = useMemo(() => {
    if (geometry.gridType === 'SQUARE') return [];
    const all: Point[][] = [];
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) all.push(hexCorners(geometry, { x, y }));
    }
    return all;
  }, [geometry, width, height]);

  const draw = useCallback((context: Konva.Context, shape: Konva.Shape) => {
    context.beginPath();
    if (geometry.gridType === 'SQUARE') {
      const { cellSize, offsetX, offsetY } = geometry;
      for (let x = 0; x <= width; x++) {
        context.moveTo(offsetX + x * cellSize, offsetY);
        context.lineTo(offsetX + x * cellSize, offsetY + height * cellSize);
      }
      for (let y = 0; y <= height; y++) {
        context.moveTo(offsetX, offsetY + y * cellSize);
        context.lineTo(offsetX + width * cellSize, offsetY + y * cellSize);
      }
    } else {
      for (const corners of hexes) {
        context.moveTo(corners[0].x, corners[0].y);
        for (let i = 1; i < 6; i++) context.lineTo(corners[i].x, corners[i].y);
        context.closePath();
      }
    }
    context.strokeShape(shape);
  }, [geometry, width, height, hexes]);

  return <Shape stroke={colour} strokeWidth={Math.max(1, geometry.cellSize / 70)} perfectDrawEnabled={false} sceneFunc={draw} />;
});

interface TokenNodeProps {
  token: MapToken;
  participant: EncounterParticipant;
  geometry: GridGeometry;
  widthCells: number;
  heightCells: number;
  preview: Point | undefined;
  /** The map's zoom, in steps, which the name under the token is sized for. */
  labelScale: number;
  /**
   * Its name as laid out among the others: cut short, whether above the token, and how far shifted sideways; under
   * it, cut to fit, without.
   */
  label: LabelLayout | undefined;
  movable: boolean;
  onMove: BattleMapCanvasProps['onMove'];
  onMoveRefused: BattleMapCanvasProps['onMoveRefused'];
  onDragPreview: BattleMapCanvasProps['onDragPreview'];
  onDragStateChange: BattleMapCanvasProps['onDragStateChange'];
}

/**
 * One token (D246): a player character's token image clipped to a circle, or else its main class's icon on the class's
 * colour; any other creature's type icon on the monster colour, or the party's for one a player controls. Initials show
 * while an image or icon loads. Its name is underneath, small and cut short. A creature hidden from players is dashed
 * and faded; only the DM's map has it (D245). A dead creature is greyed. Another user's drag preview glides the token
 * there; dropping it snaps to the grid, and back if it doesn't fit. Redrawn only when its own props change, so one
 * token's drag doesn't redraw the rest; images and icons are loaded once for every token (map/canvasImages).
 */
const TokenNode = memo(function TokenNode({
  token, participant, geometry, widthCells, heightCells, preview, labelScale, label, movable, onMove, onMoveRefused,
  onDragPreview, onDragStateChange,
}: TokenNodeProps) {
  const groupRef = useRef<Konva.Group>(null);
  const lastPreview = useRef(0);
  const { centre, radius } = tokenPlacement(geometry, token.size, { x: token.x, y: token.y }, token.quarter);
  const face = tokenFace(token, participant);
  const dead = participant.lifeState === 'DEAD';
  const fill = canvasColour(dead ? 'var(--color-faint)' : face.fill, '#666666');
  const paper = canvasColour('var(--color-card)', '#ffffff');
  const ink = canvasColour('var(--color-ink)', '#1c1917');
  const hidden = participant.isVisibleToPlayers === false;
  const picture = useCanvasImage(face.imageUrl, true);
  const icon = useCanvasImage(face.iconUrl, false);
  const clip = useCallback((context: Konva.Context) => {
    context.beginPath();
    context.arc(0, 0, radius, 0, Math.PI * 2);
    context.closePath();
  }, [radius]);

  // The name, about 11 px on screen, under the token (or above it, or shifted aside, clear of its neighbours) and cut
  // to fit
  const fontSize = labelFontSize(geometry.cellSize, labelScale);
  const name = label?.text ?? participant.displayName;
  const above = label?.above ?? false;

  // Another user's drag preview glides the token; without one it sits at its saved place
  const targetX = preview ? geometry.offsetX + preview.x * geometry.cellSize : centre.x;
  const targetY = preview ? geometry.offsetY + preview.y * geometry.cellSize : centre.y;
  const previewing = preview !== undefined;
  useEffect(() => {
    const group = groupRef.current;
    if (!group || group.isDragging()) return;
    if (group.x() === targetX && group.y() === targetY) return;
    group.to({ x: targetX, y: targetY, duration: previewing ? DRAG_PREVIEW_MS / 1000 : 0.12 });
  }, [targetX, targetY, previewing]);

  const toCells = (point: Point): Point => ({
    x: (point.x - geometry.offsetX) / geometry.cellSize,
    y: (point.y - geometry.offsetY) / geometry.cellSize,
  });

  return (
    <Group ref={groupRef} name="token" id={token.participantId} x={centre.x} y={centre.y} draggable={movable} opacity={hidden ? 0.5 : 1}
      onDragStart={() => onDragStateChange(token.participantId, true)}
      onDragMove={event => {
        const now = performance.now();
        if (now - lastPreview.current < DRAG_PREVIEW_MS) return;
        lastPreview.current = now;
        onDragPreview(token.participantId, toCells({ x: event.target.x(), y: event.target.y() }));
      }}
      onDragEnd={event => {
        onDragStateChange(token.participantId, false);
        // A pinch stopped the drag: the token goes back where it was
        const node: Konva.Node = event.target;
        if (node.getAttr(DRAG_CANCELLED)) {
          node.setAttr(DRAG_CANCELLED, false);
          node.to({ x: centre.x, y: centre.y, duration: 0.08 });
          return;
        }
        const dropped = { x: event.target.x(), y: event.target.y() };
        const cell = anchorFor(geometry, token.size, dropped);
        const fitsThere = fits(geometry.gridType, token.size, cell.x, cell.y, widthCells, heightCells);
        if (fitsThere) onMove(token.participantId, cell, token.size);
        else onMoveRefused();
        // Snaps to where the move lands, or back where it was; the store redraws it at the server's answer
        const snapped = fitsThere ? tokenPlacement(geometry, token.size, cell, token.quarter).centre : centre;
        event.target.to({ x: snapped.x, y: snapped.y, duration: 0.08 });
      }}>
      <Circle radius={radius} fill={fill} perfectDrawEnabled={false} />
      {picture ? (
        <Group clipFunc={clip} listening={false}>
          <KonvaImage image={picture} x={-radius} y={-radius} width={radius * 2} height={radius * 2}
            opacity={dead ? 0.45 : 1} perfectDrawEnabled={false} />
        </Group>
      ) : icon ? (
        <KonvaImage image={icon} x={-radius * 0.62} y={-radius * 0.62} width={radius * 1.24} height={radius * 1.24}
          listening={false} perfectDrawEnabled={false} />
      ) : (
        <Text text={initials(participant.displayName)} fontSize={radius * 0.75} fontStyle="bold" fill={paper}
          width={radius * 2} height={radius * 2} offsetX={radius} offsetY={radius} align="center"
          verticalAlign="middle" listening={false} />
      )}
      {/* The ring, in the token's colour round an image; dashed in ink when hidden, to show on a plain grid's white */}
      <Circle radius={radius} stroke={hidden ? ink : fill} strokeWidth={Math.max(1, radius / 10)}
        dash={hidden ? [radius / 3, radius / 4] : undefined} listening={false} perfectDrawEnabled={false} />
      <Label x={label?.dx ?? 0} y={above ? -(radius + fontSize * 0.25) : radius + fontSize * 0.25} listening={false}>
        <Tag fill={paper} opacity={0.85} cornerRadius={fontSize * 0.25} pointerDirection={above ? 'down' : 'up'}
          pointerWidth={0} pointerHeight={0} />
        <Text text={name} fontSize={fontSize} fill={ink} padding={fontSize * 0.15} fontStyle="bold"
          wrap="none" />
      </Label>
    </Group>
  );
});
