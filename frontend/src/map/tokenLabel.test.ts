import { describe, expect, it } from 'vitest';
import { labelBox, labelFontSize, labelLetters, labelWidth, labelZoom, layoutLabels, truncateLabel } from './tokenLabel';

describe('labelFontSize', () => {
  it('is about 11 px on screen at the zoom the map is at', () => {
    expect(labelFontSize(70, 1)).toBe(11);
    expect(labelFontSize(70, 0.5)).toBe(22);
  });

  it('stays between a seventh and two fifths of a cell', () => {
    expect(labelFontSize(70, 8)).toBeCloseTo(70 * 0.14);
    expect(labelFontSize(70, 0.05)).toBeCloseTo(70 * 0.4);
  });
});

describe('truncateLabel', () => {
  it('leaves a name that fits as it is', () => {
    expect(truncateLabel('Aria', 10)).toBe('Aria');
  });

  it('cuts a long name with an ellipsis', () => {
    expect(truncateLabel('Bartholomew the Bold', 10)).toBe('Bartholom…');
  });

  it('keeps the number of a numbered monster, so same-named tokens still differ', () => {
    expect(truncateLabel('Hobgoblin Devastator 3', 12)).toBe('Hobgoblin… 3');
  });

  it('works out how many letters fit, never fewer than four', () => {
    expect(labelLetters(105, 11)).toBe(17);
    expect(labelLetters(10, 11)).toBe(4);
  });
});

describe('labelWidth', () => {
  it('runs two and a half cells, or a large token\'s own width', () => {
    expect(labelWidth(70, 30)).toBe(175);
    expect(labelWidth(70, 140)).toBe(280);
  });

  it('fits "Goblin Boss" whole at the largest label a cell allows (phase 2 follow-up)', () => {
    const fontSize = labelFontSize(70, 0.05);
    expect(truncateLabel('Goblin Boss', labelLetters(labelWidth(70, 30), fontSize))).toBe('Goblin Boss');
  });
});

describe('labelZoom', () => {
  it('follows the zoom in quarter-doubling steps', () => {
    expect(labelZoom(1)).toBe(1);
    expect(labelZoom(1.05)).toBe(1);
    expect(labelZoom(2)).toBe(2);
    expect(labelZoom(0.5)).toBe(0.5);
  });
});

describe('layoutLabels (review 25)', () => {
  const spot = (id: string, name: string, x: number, y = 35) => ({ id, name, x, y, radius: 30 });

  // At the zoom a map opens at on a phone, where a name is as big as two fifths of a cell
  const FITTED = 28;

  it('puts the names of tokens side by side one under and one above, so they never run together', () => {
    const layouts = layoutLabels([spot('rhea', 'Rhea Spark', 35), spot('wolf', 'Wolf 1', 105)], 70, FITTED);

    expect(layouts.get('rhea')).toEqual({ text: 'Rhea Spark', above: false, dx: 0 });
    expect(layouts.get('wolf')).toEqual({ text: 'Wolf 1', above: true, dx: 0 });
  });

  it('cuts a name shorter, keeping its number, and shifts it where neither side is free, as in a row of three', () => {
    const layouts = layoutLabels([
      spot('a', 'Goblin Skirmisher 1', 35), spot('b', 'Goblin Skirmisher 2', 105), spot('c', 'Goblin Skirmisher 3', 175),
    ], 70, FITTED);

    expect(layouts.get('a')).toEqual({ text: 'Goblin S… 1', above: false, dx: 0 });
    expect(layouts.get('b')).toEqual({ text: 'Goblin S… 2', above: true, dx: 0 });
    // Shifted half a cell clear of the second's name rather than cut to "Go… 3"
    expect(layouts.get('c')).toEqual({ text: 'Goblin… 3', above: false, dx: 35 });
  });

  it('leaves far apart tokens their names under them, in full as far as they fit', () => {
    const layouts = layoutLabels([spot('a', 'Ghast', 35), spot('b', 'Oren Vale', 350)], 70, FITTED);

    expect([...layouts.values()]).toEqual([
      { text: 'Ghast', above: false, dx: 0 }, { text: 'Oren Vale', above: false, dx: 0 },
    ]);
  });

  describe('clear of the neighbouring tokens drawn over them (review 25 recheck L-N3)', () => {
    // The DM's fitted view at half size: 70-pixel cells, tokens of radius 30, names 11 px on screen (22 on the map)
    const FONT = 22;
    const at = (id: string, name: string, cx: number, cy: number) => ({ id, name, x: cx * 70 + 35, y: cy * 70 + 35, radius: 30 });
    const hiddenBy = (spots: ReturnType<typeof at>[], layouts: ReturnType<typeof layoutLabels>, id: string) => {
      const index = spots.findIndex(s => s.id === id);
      const box = labelBox(spots[index], layouts.get(id)!, FONT);
      // The later tokens are drawn over it: any whose circle reaches into the name's box hides part of it
      return spots.slice(index + 1).filter(other => {
        const nearX = Math.max(box.left, Math.min(other.x, box.right));
        const nearY = Math.max(box.top, Math.min(other.y, box.bottom));
        return Math.hypot(other.x - nearX, other.y - nearY) < other.radius - FONT * 0.15;
      }).map(other => other.id);
    };

    it("keeps Goblin 1's number in view beside Goblin 2 a square down and right", () => {
      const spots = [at('g1', 'Goblin 1', 10, 6), at('g2', 'Goblin 2', 11, 7)];
      const layouts = layoutLabels(spots, 70, FONT);

      expect(layouts.get('g1')!.text).toBe('Goblin 1');
      expect(hiddenBy(spots, layouts, 'g1')).toEqual([]);
      expect(layouts.get('g2')!.text).toBe('Goblin 2');
    });

    it("keeps Rhea Spark's name whole beside Oren's token, in a cluster of four", () => {
      const spots = [at('rhea', 'Rhea Spark', 3, 3), at('oren', 'Oren Vale', 4, 4), at('lys', 'Lys Fernwood', 2, 4),
        at('ivo', 'Ivo Arrow', 4, 3)];
      const layouts = layoutLabels(spots, 70, FONT);

      expect(layouts.get('rhea')!.text).toBe('Rhea Spark');
      for (const spot of spots) expect(hiddenBy(spots, layouts, spot.id)).toEqual([]);
    });
  });
});
