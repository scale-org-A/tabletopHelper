import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockCastSpellResponse, makeMockEncounter, makeMockParticipant } from '../../test/mocks/handlers';
import type { AreaPrompt } from '../../types/encounter';
import { EncounterProvider } from '../../context/EncounterContext';
import { queryKeys } from '../../queries/keys';
import AreaPromptList from './AreaPromptList';
import { effectLine, promptLine } from '../../utils/areaPrompts';

const mira = makeMockParticipant('part-mira', 'Mira', 'PLAYER');
const goblin = makeMockParticipant('part-goblin', 'Test Goblin', 'MONSTER');
const ghast = makeMockParticipant('part-ghast', 'Ghast', 'MONSTER');
const participants = [mira, goblin, ghast];
const names = new Map(participants.map(p => [p.id, p.displayName]));

const beam: AreaPrompt = {
  id: 'prompt-beam', kind: 'SPELL_AREA', moment: 'ENTER', creatureIds: ['part-goblin'], sourceId: 'part-mira',
  effectId: 'effect-moonbeam', name: 'Moonbeam', round: 2,
};
const stench: AreaPrompt = {
  id: 'prompt-stench', kind: 'AURA', moment: 'START_OF_TURN', creatureIds: ['part-mira'], sourceId: 'part-ghast',
  name: 'Stench', round: 2, text: 'Any creature that starts its turn within 5 feet...',
  effect: { saveAbility: 'CON', saveDc: 10, halfOnSave: false, conditions: ['poisoned'], untilNextTurnStart: true },
};
const lethargy: AreaPrompt = {
  id: 'prompt-lethargy', kind: 'AURA', moment: 'START_OF_TURN', creatureIds: ['part-mira'], sourceId: 'part-ghast',
  name: 'Stony Lethargy', round: 2, text: 'The spirit can force it to make a Wisdom saving throw.',
};

function requests(path: string, response: unknown) {
  const seen: { body: unknown; actorId: string | null; url: string }[] = [];
  server.use(http.post(`/api/encounters/:id/combat/${path}`, async ({ request }) => {
    seen.push({ body: await request.json(), actorId: new URL(request.url).searchParams.get('actorId'), url: request.url });
    return HttpResponse.json(response as Record<string, unknown>);
  }));
  return seen;
}

async function renderList(prompts: AreaPrompt[], onAdjust = vi.fn()) {
  const { queryClient } = render(
    <EncounterProvider encounterId="enc-001">
      <AreaPromptList prompts={prompts} participants={participants} onAdjust={onAdjust} />
    </EncounterProvider>,
  );
  await waitFor(() => expect(queryClient.getQueryData(queryKeys.encounters.detail('enc-001', 'player'))).toBeDefined());
  return { user: userEvent.setup(), onAdjust };
}

describe('Battle Map prompts in words (D246, phase 5)', () => {
  it('names who was reached, by what and when', () => {
    expect(promptLine(beam, names)).toBe('Test Goblin entered Moonbeam (Mira)');
    expect(promptLine({ ...beam, moment: 'START_OF_TURN' }, names)).toBe("Test Goblin's turn started in Moonbeam (Mira)");
    expect(promptLine({ ...beam, name: 'Spike Growth', uses: 3 }, names)).toBe('Test Goblin entered Spike Growth (Mira), 15 ft');
    expect(promptLine(stench, names)).toBe("Mira's turn started in Ghast's Stench");
    expect(promptLine({ ...stench, kind: 'DEATH', moment: 'DEATH', name: 'Death Throes', creatureIds: ['part-mira', 'part-goblin'] }, names))
      .toBe('Ghast died: Death Throes reaches Mira and Test Goblin');
    expect(effectLine(stench.effect!)).toBe('DC 10 CON save; poisoned until the start of its next turn');
    expect(effectLine({ halfOnSave: true, saveAbility: 'DEX', saveDc: 13, damageDice: '2d10', damageType: 'FIRE', conditions: [], untilNextTurnStart: false }))
      .toBe('DC 13 DEX save; 2d10 fire, half on a save');
  });
});

describe('AreaPromptList', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it('shows nothing without prompts', async () => {
    await renderList([]);
    expect(screen.queryByRole('region', { name: 'Battle map prompts' })).not.toBeInTheDocument();
  });

  it("applies a Spell Effect's prompt through its trigger, as its caster, naming the prompt", async () => {
    const seen = requests('repeat-spell-effect', makeMockCastSpellResponse({ encounterState: makeMockEncounter() }));
    const { user } = await renderList([beam]);

    await user.click(screen.getByRole('button', { name: 'Apply: Test Goblin entered Moonbeam (Mira)' }));

    await waitFor(() => expect(seen).toHaveLength(1));
    expect(seen[0].actorId).toBe('part-mira');
    expect(seen[0].body).toEqual({
      targetIds: ['part-goblin'], effectId: 'effect-moonbeam', trigger: 'ENTER', promptId: 'prompt-beam',
    });
  });

  it("sends Spike Growth's 5-foot moves as its uses, and Adjust opens the pop-up instead", async () => {
    const seen = requests('repeat-spell-effect', makeMockCastSpellResponse({ encounterState: makeMockEncounter() }));
    const spikes = { ...beam, name: 'Spike Growth', uses: 3 };
    const { user, onAdjust } = await renderList([spikes]);

    await user.click(screen.getByRole('button', { name: 'Adjust' }));
    expect(onAdjust).toHaveBeenCalledWith(spikes);
    await user.click(screen.getByRole('button', { name: /^Apply/ }));
    await waitFor(() => expect(seen).toHaveLength(1));
    expect(seen[0].body).toMatchObject({ uses: 3 });
  });

  it("applies an aura with one click, and a reminder the server can't express is shown and marked done", async () => {
    const applied = requests('area-prompts/:promptId/apply', makeMockEncounter());
    const dismissed = requests('area-prompts/dismiss', makeMockEncounter());
    const { user } = await renderList([stench, lethargy]);

    expect(screen.getByText('DC 10 CON save; poisoned until the start of its next turn')).toBeInTheDocument();
    expect(screen.getByText('Apply it by hand: what it says')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: "Apply: Mira's turn started in Ghast's Stench" }));
    await waitFor(() => expect(applied).toHaveLength(1));
    expect(applied[0].url).toContain('/area-prompts/prompt-stench/apply');

    await user.click(screen.getByRole('button', { name: "Done: Mira's turn started in Ghast's Stony Lethargy" }));
    await waitFor(() => expect(dismissed).toHaveLength(1));
    expect(dismissed[0].body).toEqual({ promptId: 'prompt-lethargy' });

    await user.click(screen.getByRole('button', { name: 'Dismiss all' }));
    await waitFor(() => expect(dismissed).toHaveLength(2));
    expect(dismissed[1].body).toEqual({});
  });

  it('shows why a click failed', async () => {
    server.use(http.post('/api/encounters/:id/combat/area-prompts/:promptId/apply',
      () => HttpResponse.json({ error: 'That prompt has already been answered' }, { status: 409 })));
    const { user } = await renderList([stench]);
    await user.click(screen.getByRole('button', { name: /^Apply/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('That prompt has already been answered');
  });
});
