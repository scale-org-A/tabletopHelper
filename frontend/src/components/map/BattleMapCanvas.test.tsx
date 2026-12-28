import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render } from '@testing-library/react';
import type { ReactNode } from 'react';
import { makeMockParticipant } from '../../test/mocks/handlers';
import type { BattleMap } from '../../types/map';
import type { AreaTemplateView } from '../../map/useAreaTargets';
import type { LastingAreaView } from '../../map/lastingAreas';
import BattleMapCanvas, { type BattleMapCanvasProps } from './BattleMapCanvas';

// Konva needs a real canvas, so each react-konva node is an element naming its kind, its name and whether it listens,
// enough to see which layer draws what
vi.mock('konva', () => ({ default: { hitOnDragEnabled: false } }));
vi.mock('react-konva', () => {
  const node = (kind: string) => (props: { children?: ReactNode; name?: string; listening?: boolean; text?: string }) => (
    <div data-konva={kind} data-name={props.name ?? ''} data-listening={String(props.listening ?? true)}>
      {props.text}{props.children}
    </div>
  );
  return {
    Stage: node('Stage'), Layer: node('Layer'), Group: node('Group'), Circle: node('Circle'), Rect: node('Rect'),
    Shape: node('Shape'), Image: node('Image'), Label: node('Label'), Tag: node('Tag'), Text: node('Text'),
  };
});

class FixedResizeObserver {
  private readonly callback: ResizeObserverCallback;
  constructor(callback: ResizeObserverCallback) {
    this.callback = callback;
  }
  observe() {
    this.callback([{ contentRect: { width: 800, height: 600 } } as ResizeObserverEntry], this as never);
  }
  disconnect() {}
}

const wizard = makeMockParticipant('part-wizard', 'Rhea Spark', 'PLAYER', { allegiance: 'party' });
const wolf = makeMockParticipant('part-wolf', 'Wolf 1', 'MONSTER', { allegiance: 'monsters' });

const MAP: BattleMap = {
  encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 10, heightCells: 10, diagonalRule: 'EVERY_FIVE',
  coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0,
  tokens: [
    { participantId: 'part-wizard', x: 2, y: 2, size: 'MEDIUM' },
    { participantId: 'part-wolf', x: 3, y: 2, size: 'MEDIUM' },
  ],
};

const MOONBEAM: LastingAreaView = {
  effectId: 'effect-moonbeam', casterId: 'part-wizard', spell: 'Moonbeam', label: 'Moonbeam (Rhea Spark)',
  cells: [{ x: 3, y: 2 }], outline: { kind: 'circle', centre: { x: 17.5, y: 12.5 }, radius: 5 },
  labelAt: { x: 17.5, y: 7.5 },
};

const TEMPLATE: AreaTemplateView = {
  cells: [{ x: 5, y: 5 }], outline: { kind: 'circle', centre: { x: 27.5, y: 27.5 }, radius: 20 },
  origin: { x: 27.5, y: 27.5 }, mode: 'move', turns: false, handle: null, outOfRange: false,
  place: point => point, moveTo: () => {}, aimAt: () => {},
};

function renderCanvas(overlay: BattleMapCanvasProps['overlay']) {
  const ignore = () => {};
  return render(
    <BattleMapCanvas map={MAP} drags={{}} participants={[wizard, wolf]} backgroundUrl={null} canMove={() => false}
      onMove={ignore} onMoveRefused={ignore} onDragPreview={ignore} onDragStateChange={ignore}
      armedParticipantId={null} onPlace={ignore} overlay={overlay} onTokenTap={ignore} />,
  );
}

describe('BattleMapCanvas layers (review 25)', () => {
  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', FixedResizeObserver);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('draws lasting areas and the range under the tokens, in a layer of their own that ignores the pointer', () => {
    const { container } = renderCanvas({
      areas: [MOONBEAM], range: { normal: [{ x: 4, y: 2 }], long: [], normalFeet: 30, longFeet: null },
      template: TEMPLATE, marks: { 'part-wolf': 'chosen' },
    });

    const layers = [...container.querySelectorAll('[data-konva="Layer"]')];
    expect(layers).toHaveLength(4);
    const [, under, tokens, over] = layers;
    expect(under).toHaveAttribute('data-listening', 'false');
    expect(under.querySelector('[data-name="lasting-areas"]')).not.toBeNull();
    expect(under).toHaveTextContent('Moonbeam (Rhea Spark)');
    expect(tokens.querySelectorAll('[data-name="token"]')).toHaveLength(2);
    // Only the template and the marks are over the tokens, so a drag of the template doesn't redraw the rest
    expect(over.querySelector('[data-name="area-template"]')).not.toBeNull();
    expect(over.querySelector('[data-name="lasting-areas"]')).toBeNull();
    expect(over).not.toHaveTextContent('Moonbeam');
  });
});
