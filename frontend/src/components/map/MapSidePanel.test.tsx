import { describe, expect, it, beforeEach, vi } from 'vitest';
import { screen } from '@testing-library/react';
import { render, setupAuthToken } from '../../test/test-utils';
import { makeMockEncounter, makeMockParticipant } from '../../test/mocks/handlers';
import MapSidePanel from './MapSidePanel';

describe('MapSidePanel swatches (review 25 L7)', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it("colours each creature as its token is filled: a companion in the party's colour, a monster in the monsters'", () => {
    const companion = makeMockParticipant('part-wolf', 'Faithful Wolf', 'MONSTER', { controlledByUserId: 'user-1' });
    const goblin = makeMockParticipant('part-goblin', 'Goblin', 'MONSTER');
    render(
      <MapSidePanel encounter={makeMockEncounter({ participants: [companion, goblin] })}
        tokens={[{ participantId: 'part-goblin', x: 1, y: 1, size: 'MEDIUM' }]} armedId={null} onArm={vi.fn()}
        onRemove={vi.fn()} cellWord="square" />,
    );

    const swatch = (name: string) => screen.getByText(name).parentElement?.querySelector('[data-colour]');
    expect(swatch('Faithful Wolf')).toHaveAttribute('data-colour', 'var(--color-buff)');
    expect(swatch('Goblin')).not.toHaveAttribute('data-colour', 'var(--color-buff)');
  });
});
