import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import type { ComponentProps } from 'react';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockAttackOption, makeMockCondition, makeMockEncounter, makeMockParticipant, makeMockSpellEffect } from '../../test/mocks/handlers';
import type { EncounterParticipant } from '../../types/encounter';
import { EncounterProvider } from '../../context/EncounterContext';
import { queryKeys } from '../../queries/keys';
import WeaponAttackForm from './WeaponAttackForm';

const FRESH = {
  actions: 1, actionsUsed: 0, attackActionTaken: false, attacksLeft: 0, bonusActionUsed: false,
  reactionUsed: false, objectInteractionUsed: false, bonusActionSpellCast: false, otherSpellCast: false,
  dashed: false, disengaged: false,
};

const rogue = (overrides: Partial<EncounterParticipant> = {}) =>
  makeMockParticipant('part-rogue', 'Vex', 'PLAYER', { isCurrentTurn: true, controlledByUserId: 'user-001', ...overrides });
const goblin = makeMockParticipant('part-goblin', 'Test Goblin', 'MONSTER', { armourClass: 15 });

/** Records each attack request, answering with the encounter, or with the response given. */
function attackRequests(answer?: () => Response) {
  const bodies: unknown[] = [];
  server.use(http.post('/api/encounters/:id/combat/attack', async ({ request }) => {
    bodies.push(await request.json());
    return answer ? answer() : HttpResponse.json(makeMockEncounter());
  }));
  return bodies;
}

async function renderForm(props: Partial<ComponentProps<typeof WeaponAttackForm>> = {}) {
  const onDone = vi.fn();
  const { queryClient } = render(
    <EncounterProvider encounterId="enc-001">
      <WeaponAttackForm attacker={rogue()} target={goblin} allowManualModifiers={false} onDone={onDone} {...props} />
    </EncounterProvider>,
  );
  await waitFor(() => expect(queryClient.getQueryData(queryKeys.encounters.detail('enc-001', 'player'))).toBeDefined());
  return { onDone, user: userEvent.setup() };
}

describe('WeaponAttackForm', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it('makes an attack of the Attack action by default, leaving the cost out (D174)', async () => {
    const bodies = attackRequests();
    const { onDone, user } = await renderForm();

    expect(await screen.findByLabelText('Cost')).toHaveValue('ACTION');
    expect(screen.getByRole('option', { name: 'Off-hand (bonus action)' })).toBeInTheDocument();
    expect(screen.getByRole('option', { name: 'Opportunity attack (reaction)' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    await waitFor(() => expect(onDone).toHaveBeenCalled());
    expect(bodies).toHaveLength(1);
    expect(bodies[0]).not.toHaveProperty('cost');
  });

  it("shows the advantage and disadvantage both sides' conditions add, for the attacker and target, and keeps the "
    + "player's own choice to send", async () => {
    const asked: string[] = [];
    server.use(http.get('/api/encounters/:id/combat/attack-roll-preview', ({ request }) => {
      asked.push(new URL(request.url).search);
      return HttpResponse.json({
        rollMode: 'NORMAL',
        sources: [{ mode: 'ADVANTAGE', reason: 'target restrained' }, { mode: 'DISADVANTAGE', reason: 'attacker poisoned' }],
        hitIsCritical: false,
      });
    }));
    const bodies = attackRequests();
    const { onDone, user } = await renderForm({
      attacker: rogue({ activeConditions: [makeMockCondition('poisoned')] }),
      target: { ...goblin, activeConditions: [makeMockCondition('restrained')] },
    });

    const note = await screen.findByRole('note', { name: 'Automatic advantage and disadvantage' });
    expect(note).toHaveTextContent('Advantage: target restrained; Disadvantage: attacker poisoned (they cancel)');
    expect(asked[0]).toBe('?attackerId=part-rogue&targetId=part-goblin&withinFiveFeet=true');
    await user.click(screen.getByRole('button', { name: 'Adv' }));
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    await waitFor(() => expect(onDone).toHaveBeenCalled());
    expect(bodies[0]).toMatchObject({ advantage: true, within5Ft: true });
  });

  it('shows nothing when no condition changes the roll', async () => {
    await renderForm();

    expect(await screen.findByLabelText('Cost')).toBeInTheDocument();
    expect(screen.queryByRole('note', { name: 'Automatic advantage and disadvantage' })).not.toBeInTheDocument();
  });

  it('sends an off-hand attack as a bonus action', async () => {
    const bodies = attackRequests();
    const { onDone, user } = await renderForm({
      attacker: rogue({ turnEconomy: { ...FRESH, actionsUsed: 1, attackActionTaken: true } }),
    });

    await user.selectOptions(await screen.findByLabelText('Cost'), 'BONUS_ACTION');
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    await waitFor(() => expect(onDone).toHaveBeenCalled());
    expect(bodies[0]).toMatchObject({ targetId: 'part-goblin', weapon: 'Longsword', cost: 'BONUS_ACTION' });
  });

  it('starts from the cost it is given, as an opportunity attack off the player\'s turn', async () => {
    const bodies = attackRequests();
    const { onDone, user } = await renderForm({ attacker: rogue({ isCurrentTurn: false }), defaultCost: 'REACTION' });

    expect(await screen.findByLabelText('Cost')).toHaveValue('REACTION');
    expect(screen.queryByText(/Not this creature's turn/)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    await waitFor(() => expect(onDone).toHaveBeenCalled());
    expect(bodies[0]).toMatchObject({ cost: 'REACTION' });
  });

  it('says why the turn can\'t pay for the chosen cost before it is sent', async () => {
    await renderForm();

    await userEvent.setup().selectOptions(await screen.findByLabelText('Cost'), 'BONUS_ACTION');

    expect(screen.getByText('An off-hand attack needs the Attack action first this turn')).toBeInTheDocument();
  });

  it('shows the server\'s reason when it refuses the attack over the action economy', async () => {
    attackRequests(() => HttpResponse.json(
      { error: 'It has already taken its bonus action this turn' }, { status: 409 }));
    const { onDone, user } = await renderForm();

    await user.selectOptions(await screen.findByLabelText('Cost'), 'BONUS_ACTION');
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('It has already taken its bonus action this turn');
    expect(onDone).not.toHaveBeenCalled();
  });
  describe('the default cost (D174)', () => {
    const SPENT_ATTACK = { ...FRESH, actionsUsed: 1, attackActionTaken: true, attacksLeft: 0 };

    it('starts on an off-hand attack once the Attack action has no attacks or actions left and the bonus action is free', async () => {
      const bodies = attackRequests();
      const { onDone, user } = await renderForm({ attacker: rogue({ turnEconomy: SPENT_ATTACK }) });

      expect(await screen.findByLabelText('Cost')).toHaveValue('BONUS_ACTION');
      expect(screen.queryByText(/No attacks left/)).not.toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ cost: 'BONUS_ACTION' });
    });

    it('keeps the Attack action while an attack of it is left', async () => {
      await renderForm({ attacker: rogue({ turnEconomy: { ...SPENT_ATTACK, attacksLeft: 1 } }) });

      expect(await screen.findByLabelText('Cost')).toHaveValue('ACTION');
    });

    it('stays on Attack, with the reason, when nothing on the turn can pay', async () => {
      await renderForm({ attacker: rogue({ turnEconomy: { ...SPENT_ATTACK, bonusActionUsed: true } }) });

      expect(await screen.findByLabelText('Cost')).toHaveValue('ACTION');
      expect(screen.getByText('No attacks left in the Attack action and no action left this turn')).toBeInTheDocument();
    });

    it("starts on an opportunity attack off the attacker's turn", async () => {
      await renderForm({ attacker: rogue({ isCurrentTurn: false }) });

      expect(await screen.findByLabelText('Cost')).toHaveValue('REACTION');
    });

    it('follows the turn as it is spent, but never overrides a cost the player picked', async () => {
      const ui = (attacker: EncounterParticipant) => (
        <EncounterProvider encounterId="enc-001">
          <WeaponAttackForm attacker={attacker} target={goblin} allowManualModifiers={false} onDone={vi.fn()} />
        </EncounterProvider>
      );
      const { rerender } = render(ui(rogue({ turnEconomy: FRESH })));
      const user = userEvent.setup();
      expect(await screen.findByLabelText('Cost')).toHaveValue('ACTION');

      rerender(ui(rogue({ turnEconomy: SPENT_ATTACK })));
      expect(screen.getByLabelText('Cost')).toHaveValue('BONUS_ACTION');

      await user.selectOptions(screen.getByLabelText('Cost'), 'ACTION');
      rerender(ui(rogue({ turnEconomy: { ...SPENT_ATTACK, actionsUsed: 0, attackActionTaken: false } })));
      rerender(ui(rogue({ turnEconomy: SPENT_ATTACK })));
      expect(screen.getByLabelText('Cost')).toHaveValue('ACTION');
    });
  });

  describe('Reckless Attack (PHB p.48)', () => {
    const barbarianOptions = () => server.use(http.get('/api/encounters/:id/combat/attack-options', () =>
      HttpResponse.json([makeMockAttackOption('Greataxe', { recklessAttack: true }), makeMockAttackOption('Rapier')])));

    it('offers the toggle only where the server does, and sends it with the first attack', async () => {
      barbarianOptions();
      const bodies = attackRequests();
      const { user } = await renderForm({ attacker: rogue({ turnEconomy: FRESH }) });

      await user.click(await screen.findByRole('button', { name: 'Reckless' }));
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(bodies).toHaveLength(1));
      expect(bodies[0]).toMatchObject({ weapon: 'Greataxe', recklessAttack: true });
      await user.selectOptions(screen.getByLabelText('Weapon'), 'Rapier');
      expect(screen.queryByRole('button', { name: 'Reckless' })).not.toBeInTheDocument();
    });

    it("greys the toggle once the turn's first attack is made", async () => {
      barbarianOptions();
      await renderForm({ attacker: rogue({ turnEconomy: { ...FRESH, attackActionTaken: true, attacksLeft: 1 } }) });
      expect(await screen.findByRole('button', { name: 'Reckless' })).toBeDisabled();
    });

    it('shows the advantage a reckless barbarian already has this turn', async () => {
      barbarianOptions();
      await renderForm({ attacker: rogue({
        turnEconomy: { ...FRESH, attackActionTaken: true, attacksLeft: 1 },
        activeConditions: [makeMockCondition('reckless')],
      }) });
      expect(await screen.findByText('Reckless: advantage')).toBeInTheDocument();
    });
  });

  describe('class features on the attack (M17)', () => {
    function serveOptions(...options: ReturnType<typeof makeMockAttackOption>[]) {
      server.use(http.get('/api/encounters/:id/combat/attack-options', () => HttpResponse.json(options)));
    }

    it('sends a versatile weapon held in two hands, showing its two-handed damage', async () => {
      serveOptions(makeMockAttackOption('Longsword', { versatileDamage: '1d10 + 3', features: ['Dueling +2'], damage: '1d8 + 5' }));
      const bodies = attackRequests();
      const { onDone, user } = await renderForm();

      expect(await screen.findByText(/1d8 \+ 5 slashing \(Dueling \+2\)/)).toBeInTheDocument();
      await user.selectOptions(screen.getByLabelText('Grip'), 'TWO_HANDED');
      expect(screen.getByText(/1d10 \+ 3 slashing/)).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ weapon: 'Longsword', grip: 'TWO_HANDED' });
    });

    it('leaves Sneak Attack to the roll by default, and sends a claim of an ally next to the target', async () => {
      serveOptions(makeMockAttackOption('Rapier', { sneakAttack: '2d6' }));
      const bodies = attackRequests();
      const { onDone, user } = await renderForm();

      await user.click(await screen.findByRole('button', { name: 'Roll Attack' }));
      await waitFor(() => expect(onDone).toHaveBeenCalledTimes(1));
      expect(bodies[0]).not.toHaveProperty('sneakAttack');

      await user.selectOptions(screen.getByLabelText('Sneak Attack 2d6'), 'claim');
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));
      await waitFor(() => expect(onDone).toHaveBeenCalledTimes(2));
      expect(bodies[1]).toMatchObject({ weapon: 'Rapier', sneakAttack: true });
    });

    it('sends a held Bardic Inspiration die and Guided Strike, to add only if the roll would miss (M17)', async () => {
      serveOptions(makeMockAttackOption('Rapier'));
      const bodies = attackRequests();
      const warCleric = rogue({
        activeConditions: [makeMockCondition('inspired', { heldDie: { sides: 8, onFailedSave: false } })],
        channelDivinityOptions: ['turn-undead', 'guided-strike'],
        resourcePoolsCurrent: [{ poolId: 'class:cleric-channel-divinity', displayName: 'Channel Divinity',
          sourceType: 'CLASS', currentUses: 1, maxUses: 1, spendActionType: 'ACTION' }],
      });
      const { onDone, user } = await renderForm({ attacker: warCleric });

      await user.click(await screen.findByRole('button', { name: 'Inspiration d8' }));
      await user.click(screen.getByRole('button', { name: 'Guided Strike' }));
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ weapon: 'Rapier', useInspiration: true, guidedStrike: true });
    });

    it('offers neither without a held die or Guided Strike', async () => {
      serveOptions(makeMockAttackOption('Rapier'));
      await renderForm();

      expect(await screen.findByRole('button', { name: 'Roll Attack' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /Inspiration d/ })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Guided Strike' })).not.toBeInTheDocument();
    });

    it('says Sneak Attack was already dealt on this turn', async () => {
      serveOptions(makeMockAttackOption('Rapier', { sneakAttack: '2d6' }));
      server.use(http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ turnStamp: '1:part-rogue' }))));
      await renderForm({ attacker: rogue({ turnEconomy: { ...FRESH, sneakAttackTurn: '1:part-rogue' } }) });

      expect(await screen.findByText('Already dealt this turn')).toBeInTheDocument();
    });

    it('offers a monk Martial Arts and Flurry of Blows, which strike unarmed, and says when they must wait', async () => {
      serveOptions(makeMockAttackOption('Quarterstaff'), makeMockAttackOption('Unarmed Strike', { martialArts: true }));
      const bodies = attackRequests();
      const monk = rogue({
        turnEconomy: { ...FRESH, actionsUsed: 1, attackActionTaken: true, martialArtsAttack: true },
        resourcePoolsCurrent: [{ poolId: 'class:monk-ki', displayName: 'Ki Points', sourceType: 'CLASS', currentUses: 5,
          maxUses: 5, spendActionType: 'FREE' }],
      });
      const { onDone, user } = await renderForm({ attacker: monk });

      await user.selectOptions(await screen.findByLabelText('Cost'), 'FLURRY_OF_BLOWS');
      expect(screen.getByLabelText('Weapon')).toHaveValue('Unarmed Strike');
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ weapon: 'Unarmed Strike', cost: 'FLURRY_OF_BLOWS' });
    });

    it("sends Unerring Accuracy with a monk weapon on the monk's turn, to reroll only a miss (XGE p.35)", async () => {
      serveOptions(makeMockAttackOption('Longsword', { unerringAccuracy: true, kenseiWeapon: true }));
      const bodies = attackRequests();
      const { onDone, user } = await renderForm();

      const toggle = await screen.findByRole('button', { name: 'Unerring Accuracy' });
      expect(toggle).toHaveClass('min-h-11');
      await user.click(toggle);
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ weapon: 'Longsword', unerringAccuracy: true });
    });

    it('offers no Unerring Accuracy once used this turn', async () => {
      serveOptions(makeMockAttackOption('Longsword', { unerringAccuracy: true }));
      await renderForm({ attacker: rogue({ turnEconomy: { ...FRESH, unerringAccuracyUsed: true } }) });
      expect(await screen.findByRole('button', { name: 'Roll Attack' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Unerring Accuracy' })).not.toBeInTheDocument();
    });

    it("offers no Unerring Accuracy with a weapon that isn't a monk weapon for the character", async () => {
      serveOptions(makeMockAttackOption('Longsword'));
      await renderForm();
      expect(await screen.findByRole('button', { name: 'Roll Attack' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Unerring Accuracy' })).not.toBeInTheDocument();
    });

    it("sends Genie's Wrath on the warlock's turn unless declined, for the server to add to the turn's first hit (TCE)",
      async () => {
        serveOptions(makeMockAttackOption('Dagger', { geniesWrath: '+2 fire' }));
        const bodies = attackRequests();
        const { onDone, user } = await renderForm();

        const toggle = await screen.findByRole('button', { name: "Genie's Wrath +2 fire" });
        expect(toggle).toHaveAttribute('aria-pressed', 'true');
        await user.click(screen.getByRole('button', { name: 'Roll Attack' }));
        await waitFor(() => expect(onDone).toHaveBeenCalled());
        expect(bodies[0]).toMatchObject({ weapon: 'Dagger', geniesWrath: true });
      });

    it("leaves Genie's Wrath out when declined", async () => {
      serveOptions(makeMockAttackOption('Dagger', { geniesWrath: '+2 fire' }));
      const bodies = attackRequests();
      const { onDone, user } = await renderForm();
      await user.click(await screen.findByRole('button', { name: "Genie's Wrath +2 fire" }));
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));
      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).not.toHaveProperty('geniesWrath');
    });

    it("offers no Genie's Wrath once dealt this turn", async () => {
      serveOptions(makeMockAttackOption('Dagger', { geniesWrath: '+2 fire' }));
      await renderForm({ attacker: rogue({ turnEconomy: { ...FRESH, geniesWrathUsed: true } }) });
      expect(await screen.findByRole('button', { name: 'Roll Attack' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /Genie's Wrath/ })).not.toBeInTheDocument();
    });

    it('offers no monk strikes to a character without Martial Arts or ki', async () => {
      await renderForm();
      expect(await screen.findByLabelText('Cost')).toBeInTheDocument();
      expect(screen.queryByRole('option', { name: /Martial Arts/ })).not.toBeInTheDocument();
      expect(screen.queryByRole('option', { name: /Flurry of Blows/ })).not.toBeInTheDocument();
    });
  });
});

describe('WeaponAttackForm on the Battle Map (D246)', () => {
  const LONGBOW = makeMockAttackOption('Longbow', {
    ranged: true, damageType: 'piercing',
    targeting: { rangeType: 'DISTANCE', rangeFeet: 150, longRangeFeet: 600, targetTypes: [], affectsOnly: [], noEffectOn: [] },
  });
  const LONGSWORD = makeMockAttackOption('Longsword', {
    targeting: { rangeType: 'REACH', reachFeet: 5, targetTypes: [], affectsOnly: [], noEffectOn: [] },
  });
  const archer = rogue({ allegiance: 'party' });
  const ogre = makeMockParticipant('part-ogre', 'Ogre', 'MONSTER', { allegiance: 'monsters' });
  const kobold = makeMockParticipant('part-kobold', 'Kobold', 'MONSTER', { allegiance: 'monsters' });

  beforeEach(() => {
    setupAuthToken();
  });

  async function renderOnMap(option: typeof LONGBOW, tokens: [string, number][], view: 'dm' | 'player' = 'player',
    defaultCost?: ComponentProps<typeof WeaponAttackForm>['defaultCost'], participants = [archer, ogre, kobold]) {
    server.use(
      http.get('/api/encounters/:id/combat/attack-options', () => HttpResponse.json([option])),
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants }))),
      http.get('/api/encounters/:id/map', () => HttpResponse.json({
        encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 130, heightCells: 5, diagonalRule: 'EVERY_FIVE',
        coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version: 1,
        tokens: tokens.map(([participantId, x]) => ({ participantId, x, y: 0, size: 'MEDIUM', version: 1 })),
      })),
    );
    const onDone = vi.fn();
    render(
      <EncounterProvider encounterId="enc-001" view={view} withMap>
        <WeaponAttackForm attacker={archer} target={ogre} allowManualModifiers={false} onDone={onDone}
          defaultCost={defaultCost} />
      </EncounterProvider>,
    );
    return { onDone, user: userEvent.setup() };
  }

  it('shows the distance and long range, measures within 5 ft and leaves it to the server', async () => {
    const bodies = attackRequests();
    const { onDone, user } = await renderOnMap(LONGBOW, [['part-rogue', 0], ['part-ogre', 35]]);

    const range = await screen.findByRole('status', { name: 'Range 1' });
    expect(range).toHaveTextContent('Ogre is 175 ft away · at long range (150/600 ft)');
    expect(range).toHaveTextContent('long range: disadvantage');
    expect(screen.getByRole('button', { name: 'Within 5 ft' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

    await waitFor(() => expect(onDone).toHaveBeenCalled());
    expect(bodies[0]).not.toHaveProperty('within5Ft');
  });

  it('warns of a hostile creature next to an archer (PHB p.195)', async () => {
    await renderOnMap(LONGBOW, [['part-rogue', 0], ['part-kobold', 1], ['part-ogre', 10]]);

    expect(await screen.findByText(/Kobold is within 5 ft of you: disadvantage/)).toBeInTheDocument();
  });

  it("won't let a player swing at a creature beyond the weapon's reach", async () => {
    await renderOnMap(LONGSWORD, [['part-rogue', 0], ['part-ogre', 3]]);

    expect(await screen.findByRole('status', { name: 'Range 1' })).toHaveTextContent('15 ft away · out of range (5 ft)');
    expect(screen.getByRole('button', { name: 'Roll Attack' })).toBeDisabled();
  });

  it("lets a player make an opportunity attack after the leaving creature's token has moved past reach (review 25 H3)",
    async () => {
      const bodies = attackRequests();
      const { onDone, user } = await renderOnMap(LONGSWORD, [['part-rogue', 0], ['part-ogre', 6]], 'player', 'REACTION');

      const range = await screen.findByRole('status', { name: 'Range 1' });
      expect(range).toHaveTextContent('out of reach now (5 ft): an opportunity attack is made as it leaves your reach');
      await user.click(screen.getByRole('button', { name: 'Roll Attack' }));

      await waitFor(() => expect(onDone).toHaveBeenCalled());
      expect(bodies[0]).toMatchObject({ cost: 'REACTION', weapon: 'Longsword' });
    });

  it("gives a melee weapon that can't be thrown no ranged-attack notes beyond reach (review 25 browser L8)", async () => {
    await renderOnMap(LONGSWORD, [['part-rogue', 0], ['part-kobold', 1], ['part-ogre', 34]]);

    const range = await screen.findByRole('status', { name: 'Range 1' });
    expect(range).toHaveTextContent('out of range (5 ft)');
    expect(range).not.toHaveTextContent(/within 5 ft of you/);
  });

  it('warns of a hostile creature next to a thrower beyond 5 ft, and of long range unless Sharpshooter', async () => {
    const handaxe = makeMockAttackOption('Handaxe', {
      targeting: { rangeType: 'REACH', reachFeet: 5, rangeFeet: 20, longRangeFeet: 60, targetTypes: [], affectsOnly: [], noEffectOn: [] },
    });
    await renderOnMap(handaxe, [['part-rogue', 0], ['part-kobold', 1], ['part-ogre', 6]]);

    const range = await screen.findByRole('status', { name: 'Range 1' });
    expect(range).toHaveTextContent('Kobold is within 5 ft of you: disadvantage');
    expect(range).toHaveTextContent('long range: disadvantage, unless you have Sharpshooter');
  });

  it("leaves long range's disadvantage out for a Sharpshooter's ranged weapon (PHB p.170, review 25 rules H2)", async () => {
    const sharpshooterBow = makeMockAttackOption('Longbow', {
      ...LONGBOW, powerAttack: { feat: 'Sharpshooter', attackBonus: 2, damage: '1d8+13' },
    });
    await renderOnMap(sharpshooterBow, [['part-rogue', 0], ['part-ogre', 35]]);

    const range = await screen.findByRole('status', { name: 'Range 1' });
    expect(range).toHaveTextContent('at long range (150/600 ft)');
    expect(range).not.toHaveTextContent('long range: disadvantage');
  });

  it('counts no banished creature as a hostile creature next to an archer (review 25 L8)', async () => {
    const banished = { ...kobold, activeConditions: [makeMockCondition('Banished')] };
    await renderOnMap(LONGBOW, [['part-rogue', 0], ['part-kobold', 1], ['part-ogre', 10]], 'player', undefined,
      [archer, ogre, banished]);

    expect(await screen.findByRole('status', { name: 'Range 1' })).not.toHaveTextContent(/Kobold is within 5 ft/);
  });

  it('lets the DM attack beyond reach, as an override', async () => {
    await renderOnMap(LONGSWORD, [['part-rogue', 0], ['part-ogre', 3]], 'dm');

    expect(await screen.findByRole('status', { name: 'Range 1' })).toHaveTextContent('out of range (5 ft): DM override');
    expect(screen.getByRole('button', { name: 'Roll Attack' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Within 5 ft' })).toBeEnabled();
  });
});

describe("WeaponAttackForm's rider burst on the Battle Map (D246, phase 5)", () => {
  const LONGBOW = makeMockAttackOption('Longbow', {
    ranged: true, damageType: 'piercing',
    targeting: { rangeType: 'DISTANCE', rangeFeet: 150, longRangeFeet: 600, targetTypes: [], affectsOnly: [], noEffectOn: [] },
  });
  const ogre = makeMockParticipant('part-ogre', 'Ogre', 'MONSTER', { allegiance: 'monsters' });
  const kobold = makeMockParticipant('part-kobold', 'Kobold', 'MONSTER', { allegiance: 'monsters' });
  const goblin2 = makeMockParticipant('part-goblin', 'Goblin', 'MONSTER', { allegiance: 'monsters' });

  beforeEach(() => {
    setupAuthToken();
  });

  async function renderWith(spell: string) {
    const ranger = rogue({ allegiance: 'party', activeEffects: [makeMockSpellEffect(spell)] });
    server.use(
      http.get('/api/encounters/:id/combat/attack-options', () => HttpResponse.json([LONGBOW])),
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants: [ranger, ogre, kobold, goblin2] }))),
      http.get('/api/encounters/:id/map', () => HttpResponse.json({
        encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 5, diagonalRule: 'EVERY_FIVE',
        coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version: 1,
        tokens: [['part-rogue', 0], ['part-ogre', 10], ['part-kobold', 11], ['part-goblin', 12]]
          .map(([participantId, x]) => ({ participantId, x, y: 0, size: 'MEDIUM', version: 1 })),
      })),
    );
    render(
      <EncounterProvider encounterId="enc-001" view="player" withMap>
        <WeaponAttackForm attacker={ranger} target={ogre} allowManualModifiers={false} onDone={vi.fn()} />
      </EncounterProvider>,
    );
  }

  it('names the creatures within 5 ft of the target that Hail of Thorns reaches on a hit (PHB p.249)', async () => {
    await renderWith('Hail of Thorns');
    expect(await screen.findByRole('status', { name: 'Range 1' }))
      .toHaveTextContent('Hail of Thorns on a hit: Ogre and the creatures within 5 ft of it save (Kobold)');
  });

  it('names the creatures within 10 ft of the target that Lightning Arrow reaches, hit or miss (PHB p.255)', async () => {
    await renderWith('Lightning Arrow');
    expect(await screen.findByRole('status', { name: 'Range 1' }))
      .toHaveTextContent('Lightning Arrow, hit or miss: the creatures within 10 ft of Ogre save (Kobold, Goblin)');
  });
});
