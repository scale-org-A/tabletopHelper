package com.tabletophelper.encounter;

import com.tabletophelper.character.state.KnownSpell;
import com.tabletophelper.character.state.ResourcePoolEntry;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.dto.CastSpellResponse;
import com.tabletophelper.encounter.dto.CombatLogResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.ParticipantResponse;
import com.tabletophelper.encounter.dto.EncounterResponse.TurnResponse;
import com.tabletophelper.encounter.dto.EncounterResponse;
import com.tabletophelper.encounter.dto.MonsterActionResponse;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.encounter.state.EndRule;
import com.tabletophelper.encounter.state.ReactionOffer;
import com.tabletophelper.encounter.state.RemovedParticipant;
import com.tabletophelper.encounter.state.SpellEffectEntry;
import com.tabletophelper.encounter.state.TurnEconomy;
import com.tabletophelper.encounter.state.WeaponHit;
import com.tabletophelper.reference.dto.RepeatCost;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class EncounterViewsTest {

    private final UUID dmId = UUID.randomUUID();
    private final UUID playerId = UUID.randomUUID();

    private final UUID goblinId = UUID.randomUUID();
    private final UUID bugbearId = UUID.randomUUID();
    private final UUID gimliId = UUID.randomUUID();

    private static final List<ConditionEntry> PRONE = List.of(ConditionEntry.manual("prone", null, 1));

    // An action, bonus action and reaction spent (D174)
    private static final TurnEconomy SPENT = new TurnEconomy(1, 1, true, 0, true, true, false, false, false, false, false, false);

    private ParticipantResponse goblin(int hpCurrent) {
        return ParticipantResponse.builder()
                .id(goblinId)
                .participantType("MONSTER")
                .monsterId(UUID.randomUUID())
                .displayName("Goblin")
                .hpMax(7)
                .hpCurrent(hpCurrent)
                .hpTemp(2)
                .armourClass(15)
                .initiative(14)
                .initiativeModifier(2)
                .activeConditions(PRONE)
                .isVisibleToPlayers(true)
                .lifeState(hpCurrent > 0 ? "ALIVE" : "DEAD")
                .notes("Carries the key to the cellar")
                .spellsKnown(List.of(KnownSpell.monster(UUID.randomUUID(), "Shield", 1)))
                .spellSlotsCurrent(Map.of("1", new SpellSlot(2, 1)))
                .spellAttackBonus(4)
                .spellSaveDc(12)
                .spellcastingAbility("INT")
                .resourcePoolsCurrent(List.of(new ResourcePoolEntry("monster:legendary-resistance",
                        "Legendary Resistance", "MONSTER", "Goblin", 3, null, 3, "longRest", null, null, "FREE",
                        "shield", Map.of())))
                .turnEconomy(SPENT)
                .attacksPerAction(1)
                .speed(Map.of("walk", 30))
                .concentrationSlotLevel(5)
                .activeEffects(List.of(EncounterResponse.SpellEffectResponse.builder().id(UUID.randomUUID())
                        .spell("Spiritual Weapon").slotLevel(4).startedRound(1).durationRounds(10)
                        .directedCost(RepeatCost.BONUS_ACTION).directedResolves(true).triggers(List.of()).build()))
                .build();
    }

    private ParticipantResponse bugbear(Boolean visible) {
        return ParticipantResponse.builder()
                .id(bugbearId)
                .participantType("MONSTER")
                .displayName("Bugbear")
                .hpMax(27)
                .hpCurrent(27)
                .isVisibleToPlayers(visible)
                .build();
    }

    private ParticipantResponse gimli() {
        return ParticipantResponse.builder()
                .id(gimliId)
                .participantType("PLAYER")
                .characterClass("Fighter")
                .displayName("Gimli")
                .hpMax(30)
                .hpCurrent(12)
                .hpTemp(5)
                .armourClass(18)
                .initiativeModifier(1)
                .isVisibleToPlayers(true)
                .controlledByUserId(playerId)
                .notes("Owes the innkeeper")
                .spellsKnown(List.of())
                .spellSlotsCurrent(Map.of())
                .spellAttackBonus(5)
                .spellSaveDc(13)
                .spellcastingAbility("WIS")
                .resourcePoolsCurrent(List.of())
                .turnEconomy(SPENT)
                .attacksPerAction(2)
                .speed(Map.of("walk", 25))
                .build();
    }

    private EncounterResponse encounter(boolean showExactMonsterHp, ParticipantResponse... participants) {
        return EncounterResponse.builder()
                .id(UUID.randomUUID())
                .name("Goblin Ambush")
                .status("ACTIVE")
                .roundNumber(2)
                .participants(List.of(participants))
                .dmUserId(dmId)
                .showExactMonsterHp(showExactMonsterHp)
                .build();
    }

    private static ParticipantResponse find(EncounterResponse view, UUID id) {
        return view.getParticipants().stream()
                .filter(p -> p.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Participant " + id + " is not in the view"));
    }

    @Nested
    @DisplayName("playerView")
    class PlayerView {

        @Test
        @DisplayName("Keeps each participant's side, and its creature type without the stat block's tags (D246)")
        void sideAndType() {
            ParticipantResponse demon = goblin(7).toBuilder().allegiance("monsters").creatureType("fiend (demon, "
                    + "shapechanger)").build();
            ParticipantResponse fighter = gimli().toBuilder().allegiance("party").creatureType("humanoid").build();

            EncounterResponse view = EncounterViews.playerView(encounter(false, demon, fighter));

            assertEquals("monsters", find(view, goblinId).getAllegiance());
            assertEquals("fiend", find(view, goblinId).getCreatureType());
            assertEquals("party", find(view, gimliId).getAllegiance());
            assertEquals("humanoid", find(view, gimliId).getCreatureType());
            assertEquals("fiend (demon, shapechanger)", EncounterViews.forUser(encounter(false, demon), dmId)
                    .getParticipants().getFirst().getCreatureType());
            assertNull(EncounterViews.typeOnly(null));
        }

        @Test
        @DisplayName("Names a side of its own by an opaque value that allies share, never by an ID (D246)")
        void publicAllegiance() {
            UUID effect = UUID.randomUUID();
            String demons = EncounterService.publicAllegiance("demons:" + effect);

            assertEquals("party", EncounterService.publicAllegiance("party"));
            assertEquals("monsters", EncounterService.publicAllegiance("monsters"));
            assertTrue(demons.startsWith("other:"));
            assertFalse(demons.contains(effect.toString()));
            assertEquals(demons, EncounterService.publicAllegiance("demons:" + effect));
            assertNotEquals(demons, EncounterService.publicAllegiance("alone:" + effect));
        }

        @Test
        @DisplayName("The Battle Map's prompts are the DM's; a hidden caster's lasting area never reaches players, and a "
                + "shown one names no hidden creature it leaves alone (D246 phase 5)")
        void lastingAreasAndPrompts() {
            var area = EncounterResponse.LastingAreaResponse.builder()
                    .shape(com.tabletophelper.rules.grid.AreaShape.SPHERE)
                    .origin(com.tabletophelper.rules.grid.AreaOrigin.SELF).sizeFeet(15)
                    .unaffectedIds(List.of(gimliId, bugbearId)).build();
            var guardians = EncounterResponse.SpellEffectResponse.builder().id(UUID.randomUUID())
                    .spell("Spirit Guardians").startedRound(1).triggers(List.of()).area(area).build();
            var hiddenCaster = bugbear(false).toBuilder().activeEffects(List.of(guardians)).build();
            var shownCaster = gimli().toBuilder().activeEffects(List.of(guardians)).build();
            var prompt = new com.tabletophelper.encounter.state.AreaPrompt(UUID.randomUUID(),
                    com.tabletophelper.encounter.state.AreaPrompt.Kind.SPELL_AREA,
                    com.tabletophelper.encounter.state.AreaPrompt.Moment.ENTER, List.of(gimliId), bugbearId,
                    guardians.getId(), "Spirit Guardians", null, 2, null, null);
            var dmView = encounter(false, goblin(7), hiddenCaster, shownCaster).toBuilder()
                    .areaPrompts(List.of(prompt)).build();

            var view = EncounterViews.playerView(dmView);
            assertEquals(List.of(), view.getAreaPrompts());
            assertTrue(view.getParticipants().stream().noneMatch(p -> p.getId().equals(bugbearId)));
            assertEquals(List.of(gimliId), find(view, gimliId).getActiveEffects().getFirst().getArea()
                    .getUnaffectedIds());
            // The DM's own view keeps both
            assertEquals(List.of(prompt), EncounterViews.forUser(dmView, dmId).getAreaPrompts());
        }

        @Test
        @DisplayName("Leaves out hidden participants and keeps those whose flag is true or null")
        void leavesOutHiddenParticipants() {
            var dmView = encounter(false, goblin(7), bugbear(false), gimli());
            var nullFlag = encounter(false, bugbear(null));

            assertEquals(List.of(goblinId, gimliId),
                    EncounterViews.playerView(dmView).getParticipants().stream().map(ParticipantResponse::getId).toList());
            assertEquals(1, EncounterViews.playerView(nullFlag).getParticipants().size());
        }

        @Test
        @DisplayName("Removes a monster's notes, spells, spell slots, spellcasting numbers, resource pools, turn economy, attacks per action, its Spell Effects' slot levels and bestiary entry")
        void removesMonsterDetails() {
            var goblin = find(EncounterViews.playerView(encounter(true, goblin(7))), goblinId);

            assertNull(goblin.getNotes());
            assertNull(goblin.getSpellsKnown());
            assertNull(goblin.getSpellSlotsCurrent());
            assertNull(goblin.getSpellAttackBonus());
            assertNull(goblin.getSpellSaveDc());
            assertNull(goblin.getSpellcastingAbility());
            assertNull(goblin.getResourcePoolsCurrent());
            assertNull(goblin.getMonsterId());
            // Q8, D157: the monster's turn economy is the DM's (D174)
            assertNull(goblin.getTurnEconomy());
            assertNull(goblin.getAttacksPerAction());
            // Its AC, initiative modifier and speed are the DM's (D235)
            assertNull(goblin.getArmourClass());
            assertNull(goblin.getInitiativeModifier());
            assertNull(goblin.getSpeed());
            // What the table can see stays, its rolled initiative included, as the turn order shows it
            assertEquals("Goblin", goblin.getDisplayName());
            assertEquals(14, goblin.getInitiative());
            assertEquals(PRONE, goblin.getActiveConditions());
            // Its Spell Effects show, without the slot level that says what it spent (M15)
            assertEquals("Spiritual Weapon", goblin.getActiveEffects().getFirst().getSpell());
            assertNull(goblin.getActiveEffects().getFirst().getSlotLevel());
            assertEquals(10, goblin.getActiveEffects().getFirst().getDurationRounds());
            // Nor the slot its concentration spell was cast at
            assertNull(goblin.getConcentrationSlotLevel());
        }

        @Test
        @DisplayName("Replaces monster HP with a Health Status while the campaign hides exact HP")
        void replacesMonsterHpWithHealthStatus() {
            var goblin = find(EncounterViews.playerView(encounter(false, goblin(5))), goblinId);

            assertNull(goblin.getHpCurrent());
            assertNull(goblin.getHpMax());
            assertNull(goblin.getHpTemp());
            assertEquals("INJURED", goblin.getHealthStatus());
        }

        @Test
        @DisplayName("Keeps exact monster HP, with no Health Status, when the campaign shows it")
        void keepsExactHpWhenTheCampaignShowsIt() {
            var goblin = find(EncounterViews.playerView(encounter(true, goblin(5))), goblinId);

            assertEquals(5, goblin.getHpCurrent());
            assertEquals(7, goblin.getHpMax());
            assertEquals(2, goblin.getHpTemp());
            assertNull(goblin.getHealthStatus());
        }

        @Test
        @DisplayName("A player character's records of a hidden monster's turn read \"<round>:hidden\", and its melee hit "
                + "on a hidden monster is left out (M17, D157)")
        void hidesHiddenTurnsInTurnEconomies() {
            String hiddenTurn = "2:" + bugbearId;
            TurnEconomy economy = TurnEconomy.fresh().withSneakAttackTurn(hiddenTurn)
                    .withLastMeleeHit(WeaponHit.of(hiddenTurn, UUID.randomUUID(), bugbearId, "Rapier", false, false,
                            false));
            EncounterResponse dmView = encounter(false, gimli().toBuilder().turnEconomy(economy).build(),
                    bugbear(false)).toBuilder().turnStamp(hiddenTurn).build();

            EncounterResponse view = EncounterViews.playerView(dmView);

            assertEquals("2:hidden", view.getTurnStamp());
            assertEquals("2:hidden", find(view, gimliId).getTurnEconomy().sneakAttackTurn());
            assertNull(find(view, gimliId).getTurnEconomy().lastMeleeHit());
            assertEquals(hiddenTurn, find(dmView, gimliId).getTurnEconomy().sneakAttackTurn());

            // A hit on a visible goblin on the hidden bugbear's turn stays, its turn masked
            TurnEconomy onGoblin = economy.withLastMeleeHit(WeaponHit.of(hiddenTurn, null, goblinId, "Rapier", true,
                    false, false));
            EncounterResponse withGoblin = encounter(false, gimli().toBuilder().turnEconomy(onGoblin).build(),
                    goblin(7), bugbear(false));
            assertEquals("2:hidden", find(EncounterViews.playerView(withGoblin), gimliId).getTurnEconomy()
                    .lastMeleeHit().turn());
        }

        @Test
        @DisplayName("Leaves player characters exactly as the DM sees them, their class included")
        void leavesPlayerCharactersAlone() {
            var dmGimli = gimli();

            ParticipantResponse playerGimli = find(EncounterViews.playerView(encounter(false, dmGimli)), gimliId);

            assertEquals(dmGimli, playerGimli);
            assertEquals("Fighter", playerGimli.getCharacterClass());
            assertEquals(SPENT, playerGimli.getTurnEconomy());
            assertEquals(2, playerGimli.getAttacksPerAction());
        }

        @Test
        @DisplayName("Returns a copy and leaves the DM View unchanged")
        void leavesTheDmViewUnchanged() {
            var dmView = encounter(false, goblin(5), bugbear(false));

            EncounterViews.playerView(dmView);

            assertEquals(2, dmView.getParticipants().size());
            assertEquals(5, find(dmView, goblinId).getHpCurrent());
            assertEquals("Carries the key to the cellar", find(dmView, goblinId).getNotes());
            assertNull(find(dmView, goblinId).getHealthStatus());
        }
    }

    @Nested
    @DisplayName("playerView's turn order (D157, D163)")
    class PlayerTurnOrder {

        private TurnResponse turn(ParticipantResponse participant, boolean current) {
            return TurnResponse.builder().participantId(participant.getId()).name(participant.getDisplayName())
                    .initiative(10).current(current).tieGroup(0).build();
        }

        private TurnResponse lair(boolean current) {
            return TurnResponse.builder().name("Lair Actions").initiative(20).lair(true).current(current).build();
        }

        // The DM View of Gimli, the hidden bugbear, the Lair and the goblin, in that order, on the given turn
        private EncounterResponse fight(int current, List<UUID> inLair) {
            var gimli = gimli().toBuilder().sortOrder(0).isCurrentTurn(current == 0).build();
            var bugbear = bugbear(false).toBuilder().sortOrder(1).isCurrentTurn(current == 1).build();
            var goblin = goblin(7).toBuilder().sortOrder(3).isCurrentTurn(current == 3).build();
            return encounter(false, gimli, bugbear, goblin).toBuilder()
                    .turnOrder(List.of(turn(gimli, current == 0), turn(bugbear, current == 1), lair(current == 2),
                            turn(goblin, current == 3)))
                    .currentTurnIndex(current)
                    .monstersInLair(inLair)
                    .build();
        }

        @Test
        @DisplayName("Numbers sortOrder and currentTurnIndex over the turns players can see")
        void renumbersTheVisibleTurns() {
            var view = EncounterViews.playerView(fight(3, List.of(goblinId)));

            assertEquals(List.of("Gimli", "Lair Actions", "Goblin"),
                    view.getTurnOrder().stream().map(TurnResponse::getName).toList());
            assertEquals(2, view.getCurrentTurnIndex());
            assertEquals(0, find(view, gimliId).getSortOrder());
            assertEquals(2, find(view, goblinId).getSortOrder());
            assertTrue(find(view, goblinId).getIsCurrentTurn());
            assertTrue(view.getTurnOrder().stream().allMatch(turn -> turn.getTieGroup() == null));
        }

        @Test
        @DisplayName("Shows no current turn while a hidden participant acts")
        void noCurrentTurnWhileHiddenActs() {
            var dmView = fight(1, List.of());

            var view = EncounterViews.playerView(dmView);

            assertNull(view.getCurrentTurnIndex());
            assertTrue(view.getTurnOrder().stream().noneMatch(TurnResponse::isCurrent));
            assertTrue(view.getParticipants().stream().noneMatch(ParticipantResponse::getIsCurrentTurn));
            assertEquals(1, dmView.getCurrentTurnIndex(), "The DM View keeps its own numbers");
        }

        @Test
        @DisplayName("Shows the Lair's turn only while players can see a monster in its lair")
        void lairOnlyWithAVisibleLairMonster() {
            var hiddenLair = EncounterViews.playerView(fight(2, List.of(bugbearId)));
            var visibleLair = EncounterViews.playerView(fight(2, List.of(bugbearId, goblinId)));

            assertEquals(List.of("Gimli", "Goblin"),
                    hiddenLair.getTurnOrder().stream().map(TurnResponse::getName).toList());
            assertNull(hiddenLair.getCurrentTurnIndex());
            assertEquals(List.of(), hiddenLair.getMonstersInLair());
            assertEquals(1, find(hiddenLair, goblinId).getSortOrder());

            assertEquals(1, visibleLair.getCurrentTurnIndex());
            assertTrue(visibleLair.getTurnOrder().get(1).isLair());
            assertEquals(List.of(goblinId), visibleLair.getMonstersInLair());
        }
    }

    @Nested
    @DisplayName("Health Status")
    class HealthStatusRules {

        @Test
        @DisplayName("Unharmed at full HP, Injured above half, Bloodied at half or less, Down at 0")
        void thresholds() {
            assertEquals(HealthStatus.UNHARMED, HealthStatus.of(7, 7));
            assertEquals(HealthStatus.INJURED, HealthStatus.of(6, 7));
            assertEquals(HealthStatus.INJURED, HealthStatus.of(4, 7));
            assertEquals(HealthStatus.BLOODIED, HealthStatus.of(3, 7));
            assertEquals(HealthStatus.BLOODIED, HealthStatus.of(5, 10));
            assertEquals(HealthStatus.BLOODIED, HealthStatus.of(1, 7));
            assertEquals(HealthStatus.DOWN, HealthStatus.of(0, 7));
        }

        @Test
        @DisplayName("Has no Health Status when HP is missing")
        void missingHp() {
            assertNull(HealthStatus.of(null, 7));
            assertNull(HealthStatus.of(7, null));
        }

        @Test
        @DisplayName("A dead monster in the Player View is Down")
        void deadMonsterIsDown() {
            assertEquals("DOWN", find(EncounterViews.playerView(encounter(false, goblin(0))), goblinId).getHealthStatus());
        }
    }

    @Nested
    @DisplayName("forUser")
    class ForUser {

        @Test
        @DisplayName("The campaign's DM gets the DM View itself")
        void dmGetsTheDmView() {
            var dmView = encounter(false, goblin(5), bugbear(false));

            assertSame(dmView, EncounterViews.forUser(dmView, dmId));
        }

        @Test
        @DisplayName("Anyone else gets the Player View")
        void playerGetsThePlayerView() {
            var view = EncounterViews.forUser(encounter(false, goblin(5), bugbear(false)), playerId);

            assertEquals(List.of(goblinId), view.getParticipants().stream().map(ParticipantResponse::getId).toList());
            assertEquals("INJURED", find(view, goblinId).getHealthStatus());
        }

        @Test
        @DisplayName("Without a known DM, everyone gets the Player View")
        void unknownDmMeansPlayerView() {
            var dmView = encounter(false, bugbear(false)).toBuilder().dmUserId(null).build();

            assertTrue(EncounterViews.forUser(dmView, dmId).getParticipants().isEmpty());
        }

        @Test
        @DisplayName("A player gets only the reaction offers for creatures they control, the DM every offer (D216)")
        void playerGetsOnlyTheirOwnOffers() {
            UUID otherPlayerId = UUID.randomUUID();
            ParticipantResponse legolas = gimli().toBuilder().id(UUID.randomUUID()).displayName("Legolas")
                    .controlledByUserId(otherPlayerId).build();
            var gimlis = offer(gimliId, "Gimli");
            var legolases = offer(legolas.getId(), "Legolas");
            var dmView = encounter(false, gimli(), legolas, goblin(5)).toBuilder()
                    .reactionOffers(List.of(gimlis, legolases, offer(goblinId, "Goblin")))
                    .build();

            assertEquals(List.of(gimlis.id()), EncounterViews.forUser(dmView, playerId).getReactionOffers().stream()
                    .map(com.tabletophelper.encounter.state.ReactionOffer::id).toList());
            assertEquals(List.of(legolases.id()), EncounterViews.forUser(dmView, otherPlayerId).getReactionOffers()
                    .stream().map(com.tabletophelper.encounter.state.ReactionOffer::id).toList());
            assertEquals(3, EncounterViews.forUser(dmView, dmId).getReactionOffers().size());
            // The players' shared topic carries every player-side offer; each page shows its own
            assertEquals(2, EncounterViews.playerView(dmView).getReactionOffers().size());
        }

        private com.tabletophelper.encounter.state.ReactionOffer offer(UUID reactorId, String name) {
            return new com.tabletophelper.encounter.state.ReactionOffer(UUID.randomUUID(), null, reactorId, name,
                    com.tabletophelper.encounter.state.ReactionOffer.Trigger.ATTACK_HIT, goblinId, "Goblin", 15, 12,
                    false, 3, List.of("slashing"), null, null, List.of(
                            com.tabletophelper.encounter.state.ReactionOffer.ReactionOption.spell("Shield", "Shield",
                                    null, List.of(1), null, List.of(reactorId), true, null)));
        }

        @Test
        @DisplayName("A spell result carries the caller's view of the encounter and keeps everything else")
        void spellResultCarriesTheCallersView() {
            var result = CastSpellResponse.builder()
                    .encounterState(encounter(false, goblin(5), bugbear(false)))
                    .spellName("Fire Bolt")
                    .resultSummary("Fire Bolt hits Goblin for 2 fire damage.")
                    .build();

            var forPlayer = EncounterViews.forUser(result, playerId);
            var forDm = EncounterViews.forUser(result, dmId);

            assertEquals(1, forPlayer.getEncounterState().getParticipants().size());
            assertEquals("Fire Bolt hits Goblin for 2 fire damage.", forPlayer.getResultSummary());
            assertEquals(2, forDm.getEncounterState().getParticipants().size());
            assertEquals(2, result.getEncounterState().getParticipants().size());
        }

        @Test
        @DisplayName("A player's spell summary and monster action description give no AC; the DM's keep them (D235)")
        void resultTextsGiveNoArmourClassToPlayers() {
            String text = "Aria casts Fire Bolt at Goblin: d20(15) +5 = 20 vs AC 15 — hit, 7 fire damage.";
            var spell = CastSpellResponse.builder()
                    .encounterState(encounter(false, goblin(5), gimli()))
                    .spellName("Fire Bolt")
                    .resultSummary(text)
                    .build();
            var action = new MonsterActionResponse(true, text, 7, 0, List.of(), false, null, List.of(), false, 0,
                    encounter(false, goblin(5), gimli()));

            String withoutAc = "Aria casts Fire Bolt at Goblin: d20(15) +5 = 20 — hit, 7 fire damage.";
            assertEquals(withoutAc, EncounterViews.forUser(spell, playerId).getResultSummary());
            assertEquals(text, EncounterViews.forUser(spell, dmId).getResultSummary());
            assertEquals(withoutAc, EncounterViews.forUser(action, playerId).description());
            assertEquals(text, EncounterViews.forUser(action, dmId).description());
            assertNull(find(EncounterViews.forUser(action, playerId).encounterState(), goblinId).getArmourClass());
        }
    }

    @Nested
    @DisplayName("playerLog")
    class PlayerLog {

        private final Map<UUID, String> hidden = Map.of(bugbearId, "Bugbear");

        private CombatLogResponse entry(String description, UUID actorId, UUID targetId) {
            return CombatLogResponse.builder()
                    .id(UUID.randomUUID())
                    .roundNumber(1)
                    .actorId(actorId)
                    .targetId(targetId)
                    .actionType("ATTACK")
                    .description(description)
                    .turnParticipantName("Gimli")
                    .build();
        }

        private List<String> descriptions(List<CombatLogResponse> log) {
            return log.stream().map(CombatLogResponse::getDescription).toList();
        }

        @Test
        @DisplayName("Leaves out entries whose actor or target is hidden")
        void leavesOutEntriesAboutHiddenParticipants() {
            var log = List.of(
                    entry("Gimli attacks Goblin", gimliId, goblinId),
                    entry("Bugbear attacks Gimli", bugbearId, gimliId),
                    entry("Gimli attacks Bugbear", gimliId, bugbearId),
                    entry("Round 2 begins", null, null));

            assertEquals(List.of("Gimli attacks Goblin", "Round 2 begins"),
                    descriptions(EncounterViews.playerLog(log, hidden, Set.of())));
        }

        @Test
        @DisplayName("Leaves out an entry whose Legendary Resistance target is hidden")
        void leavesOutEntriesWithAHiddenLegendaryResistanceTarget() {
            var log = List.of(entry("Hold Person", gimliId, null).toBuilder()
                    .legendaryResistanceEligible(true)
                    .lrTargetId(bugbearId)
                    .build());

            assertTrue(EncounterViews.playerLog(log, hidden, Set.of()).isEmpty());
        }

        @Test
        @DisplayName("Removes the Legendary Resistance fields from every entry")
        void removesLegendaryResistanceFields() {
            var log = List.of(entry("Goblin fails its save", gimliId, goblinId).toBuilder()
                    .legendaryResistanceEligible(true)
                    .lrTargetId(goblinId)
                    .lrDamageDealt(8)
                    .lrConditionsApplied("paralyzed")
                    .lrResolved(false)
                    .build());

            var playerEntry = EncounterViews.playerLog(log, hidden, Set.of()).getFirst();

            assertNull(playerEntry.getLegendaryResistanceEligible());
            assertNull(playerEntry.getLrTargetId());
            assertNull(playerEntry.getLrDamageDealt());
            assertNull(playerEntry.getLrConditionsApplied());
            assertNull(playerEntry.getLrResolved());
            assertEquals("Goblin fails its save", playerEntry.getDescription());
            assertEquals(8, log.getFirst().getLrDamageDealt());
        }

        @Test
        @DisplayName("Keeps an entry from a hidden participant's turn but drops that participant's name")
        void dropsAHiddenParticipantsTurnName() {
            var log = List.of(
                    entry("DM deals 4 damage to Gimli", null, gimliId).toBuilder().turnParticipantName("Bugbear").build(),
                    entry("Gimli attacks Goblin", gimliId, goblinId));

            var playerLog = EncounterViews.playerLog(log, hidden, Set.of());

            assertEquals(2, playerLog.size());
            assertNull(playerLog.get(0).getTurnParticipantName());
            assertEquals("Gimli", playerLog.get(1).getTurnParticipantName());
        }

        @Test
        @DisplayName("Keeps the DM's edit of a monster's turn economy without its changes, and a character's whole")
        void reducesAMonstersTurnEconomyEdit() {
            var log = List.of(
                    entry("The DM sets Goblin's turn economy: reaction used no → yes", null, goblinId).toBuilder()
                            .actionType("TURN_ECONOMY_SET").targetName("Goblin").build(),
                    entry("The DM sets Gimli's turn economy: actions 1 → 2", null, gimliId).toBuilder()
                            .actionType("TURN_ECONOMY_SET").targetName("Gimli").build(),
                    entry("Gimli attacks Goblin", gimliId, goblinId).toBuilder().targetName("Goblin").build());

            var playerLog = EncounterViews.playerLog(log, hidden, Set.of(goblinId, bugbearId));

            assertEquals(List.of("The DM adjusts Goblin's turn.", "The DM sets Gimli's turn economy: actions 1 → 2",
                    "Gimli attacks Goblin"), descriptions(playerLog));
            assertEquals("The DM sets Goblin's turn economy: reaction used no → yes", log.getFirst().getDescription());
        }

        @Test
        @DisplayName("Keeps a monster's pool, slot and Legendary Resistance uses without what it has left, and a "
                + "character's whole (D157)")
        void hidesWhatAMonsterHasLeft() {
            var log = List.of(
                    entry("Goblin uses Legendary Actions ×2; 1/3 left", goblinId, null).toBuilder()
                            .actionType("POOL_USE").build(),
                    entry("Goblin uses Psionic Recovery (bonus action) and regains a use of Psionic Energy Dice (4/4); "
                            + "unlimited", goblinId, null).toBuilder().actionType("POOL_USE").build(),
                    entry("Goblin uses a level 3 spell slot (1/2 remaining)", null, goblinId).toBuilder()
                            .actionType("SPELL_SLOT_USE").build(),
                    entry("Goblin uses an innate use of Darkness (0/1 remaining)", null, goblinId).toBuilder()
                            .actionType("SPELL_SLOT_USE").build(),
                    entry("Goblin restores a level 1 spell slot (2/4 remaining)", null, goblinId).toBuilder()
                            .actionType("SPELL_SLOT_RESTORE").build(),
                    entry("Goblin uses Legendary Resistance and succeeds on the save instead: loses paralyzed "
                            + "(2 remaining)", goblinId, goblinId).toBuilder()
                            .actionType("LEGENDARY_RESISTANCE_USED").build(),
                    entry("Gimli uses Second Wind (bonus action); 0/1 left", gimliId, null).toBuilder()
                            .actionType("POOL_USE").build(),
                    entry("Gimli uses a level 1 spell slot (3/4 remaining)", null, gimliId).toBuilder()
                            .actionType("SPELL_SLOT_USE").build());

            var playerLog = EncounterViews.playerLog(log, Map.of(), Set.of(goblinId));

            assertEquals(List.of("Goblin uses Legendary Actions ×2",
                    "Goblin uses Psionic Recovery (bonus action) and regains a use of Psionic Energy Dice",
                    "Goblin uses a level 3 spell slot",
                    "Goblin uses an innate use of Darkness",
                    "Goblin restores a level 1 spell slot",
                    "Goblin uses Legendary Resistance and succeeds on the save instead: loses paralyzed",
                    "Gimli uses Second Wind (bonus action); 0/1 left",
                    "Gimli uses a level 1 spell slot (3/4 remaining)"), descriptions(playerLog));
            assertEquals("Goblin uses Legendary Actions ×2; 1/3 left", log.getFirst().getDescription());
        }

        @Test
        @DisplayName("Gives no AC of a monster an entry is about: attack rolls, Mirror Image duplicates, spell forms, "
                + "reverts and Shield (D235)")
        void hidesAMonstersArmourClass() {
            var log = List.of(
                    entry("Gimli attacks Goblin with Longsword: d20(15) +5 = 20 vs AC 15 — hit, 9 slashing damage.",
                            gimliId, goblinId),
                    entry("Gimli attacks Goblin with Longsword: d20(1) +5 = 6 vs AC 15 — natural 1, miss.",
                            gimliId, goblinId),
                    entry("Gimli attacks Goblin with Longsword (advantage: target prone): d20(19, 20) +5 = 25 vs AC 15 — "
                            + "critical hit, 18 slashing damage.", gimliId, goblinId),
                    entry("Mirror Image: d20(14) against 8+ with 3 duplicates - the attack targets a duplicate (AC 12) "
                            + "with 20 and destroys it; 2 left.", gimliId, goblinId),
                    entry("Goblin becomes a Giant Ape (CR 7, 157/157 HP, AC 12) through Aria's Polymorph.", gimliId,
                            goblinId).toBuilder().actionType("CONDITION_ADD").build(),
                    entry("Goblin reverts from Giant Ape form to normal form (dropped to 0 HP), with 5/7 HP and AC 15",
                            null, goblinId).toBuilder().actionType("CONDITION_REMOVE").build(),
                    entry("Shield raises Goblin's AC to 20 against Gimli's attack roll of 18, which takes back the hit.",
                            goblinId, null).toBuilder().actionType("SPELL_CAST").build(),
                    entry("Goblin's new phrasing names AC 15", gimliId, goblinId));

            var playerLog = EncounterViews.playerLog(log, hidden, Set.of(goblinId, bugbearId));

            assertEquals(List.of(
                    "Gimli attacks Goblin with Longsword: d20(15) +5 = 20 — hit, 9 slashing damage.",
                    "Gimli attacks Goblin with Longsword: d20(1) +5 = 6 — natural 1, miss.",
                    "Gimli attacks Goblin with Longsword (advantage: target prone): d20(19, 20) +5 = 25 — critical hit, "
                            + "18 slashing damage.",
                    "Mirror Image: d20(14) against 8+ with 3 duplicates - the attack targets a duplicate with 20 and "
                            + "destroys it; 2 left.",
                    "Goblin becomes a Giant Ape (CR 7) through Aria's Polymorph.",
                    "Goblin reverts from Giant Ape form to normal form (dropped to 0 HP)",
                    "Shield raises Goblin's AC against Gimli's attack roll of 18, which takes back the hit.",
                    "Goblin's new phrasing names AC"), descriptions(playerLog));
            assertEquals("Gimli attacks Goblin with Longsword: d20(15) +5 = 20 vs AC 15 — hit, 9 slashing damage.",
                    log.getFirst().getDescription());
        }

        @Test
        @DisplayName("Keeps the AC of a creature on the players' side: a monster's attack on a character, its Mirror "
                + "Image, form and Shield (D235)")
        void keepsACharactersArmourClass() {
            var log = List.of(
                    entry("Goblin attacks Gimli with Scimitar: d20(12) +4 = 16 vs AC 18 — miss.", goblinId, gimliId),
                    entry("Mirror Image: d20(14) against 8+ with 3 duplicates - the attack targets a duplicate (AC 11) "
                            + "with 16 and misses.", goblinId, gimliId),
                    entry("Gimli becomes a Giant Ape (CR 7, 157/157 HP, AC 12) through Aria's Polymorph.", null,
                            gimliId),
                    entry("Shield raises Gimli's AC to 23 against Goblin's attack roll of 20, which takes back the hit.",
                            gimliId, null));

            assertEquals(descriptions(log), descriptions(EncounterViews.playerLog(log, hidden, Set.of(goblinId))));
        }

        @Test
        @DisplayName("With nothing hidden, every entry stays")
        void nothingHidden() {
            var log = List.of(entry("Gimli attacks Goblin", gimliId, goblinId), entry("Round 2 begins", null, null));

            assertEquals(2, EncounterViews.playerLog(log, Map.of(), Set.of()).size());
        }
    }

    @Nested
    @DisplayName("playerLog from the encounter's participant rows")
    class PlayerLogFromRows {

        private EncounterParticipant row(UUID id, String name, ParticipantType type, Boolean visible) {
            return EncounterParticipant.builder()
                    .id(id).displayName(name).participantType(type).isVisibleToPlayers(visible).build();
        }

        private CombatLogResponse logEntry(String description, UUID actorId, UUID targetId, UUID commandId) {
            return CombatLogResponse.builder().id(UUID.randomUUID()).roundNumber(1).actionType("ATTACK")
                    .actorId(actorId).targetId(targetId).commandId(commandId).description(description).build();
        }

        private List<String> descriptions(List<CombatLogResponse> log) {
            return log.stream().map(CombatLogResponse::getDescription).toList();
        }

        @Test
        @DisplayName("Leaves out the entries about a hidden participant's row, though the DM View no longer lists it, "
                + "as a dismissed summon; a null flag counts as visible")
        void hiddenRowsAreLeftOut() {
            UUID dretchId = UUID.randomUUID();
            Encounter encounter = Encounter.builder().participants(List.of(
                    row(gimliId, "Gimli", ParticipantType.PLAYER, true),
                    row(goblinId, "Goblin", ParticipantType.MONSTER, null),
                    row(dretchId, "Dretch", ParticipantType.COMPANION, false))).build();
            var log = List.of(
                    logEntry("Gimli attacks Goblin", gimliId, goblinId, null),
                    logEntry("Dretch hits Gimli", dretchId, gimliId, null));

            assertEquals(List.of("Gimli attacks Goblin"), descriptions(EncounterViews.playerLog(log, encounter)));
        }

        @Test
        @DisplayName("Leaves out the entries of a hidden participant the DM removed, whose row is gone, and its name "
                + "from other entries; a removed visible one's stay (D245)")
        void removedHiddenParticipantsStayHidden() {
            UUID shadeId = UUID.randomUUID();
            UUID wolfId = UUID.randomUUID();
            Encounter encounter = Encounter.builder()
                    .participants(List.of(row(gimliId, "Gimli", ParticipantType.PLAYER, true)))
                    .removedParticipants(Map.of(
                            shadeId, new RemovedParticipant("Sneaky Shade", true, true),
                            wolfId, new RemovedParticipant("Wolf", false, true)))
                    .build();
            var log = List.of(
                    logEntry("Sneaky Shade hits Gimli", shadeId, gimliId, null),
                    logEntry("Gimli is frightened of Sneaky Shade", gimliId, gimliId, null),
                    logEntry("Wolf bites Gimli", wolfId, gimliId, null));

            assertEquals(List.of("Gimli is frightened of a hidden creature", "Wolf bites Gimli"),
                    descriptions(EncounterViews.playerLog(log, encounter)));
        }

        @Test
        @DisplayName("A visible creature's command aimed only at hidden ones leaves no trace, not even its line without a "
                + "target; one that also reaches a visible target keeps it (D245)")
        void commandAtHiddenOnlyLeavesNoTrace() {
            UUID bugbearId = UUID.randomUUID();
            UUID javelin = UUID.randomUUID();
            UUID fireball = UUID.randomUUID();
            Encounter encounter = Encounter.builder().participants(List.of(
                    row(gimliId, "Gimli", ParticipantType.PLAYER, true),
                    row(goblinId, "Goblin", ParticipantType.MONSTER, true),
                    row(bugbearId, "Bugbear", ParticipantType.MONSTER, false))).build();
            var log = List.of(
                    logEntry("Goblin uses Javelin.", goblinId, null, javelin),
                    logEntry("Goblin uses Javelin on Bugbear: hit", goblinId, bugbearId, javelin),
                    logEntry("Goblin casts Fireball.", goblinId, null, fireball),
                    logEntry("Fireball: Bugbear fails", goblinId, bugbearId, fireball),
                    logEntry("Fireball: Gimli succeeds", goblinId, gimliId, fireball),
                    logEntry("Goblin uses Multiattack.", goblinId, null, UUID.randomUUID()));

            assertEquals(List.of("Goblin casts Fireball.", "Fireball: Gimli succeeds", "Goblin uses Multiattack."),
                    descriptions(EncounterViews.playerLog(log, encounter)));
        }
    }

    @Nested
    @DisplayName("Summoned companions (D182)")
    class Companions {

        private ParticipantResponse companion(UUID id, UUID controller) {
            return ParticipantResponse.builder()
                    .id(id)
                    .participantType("COMPANION")
                    .monsterId(UUID.randomUUID())
                    .displayName("Dretch 1")
                    .hpMax(18)
                    .hpCurrent(9)
                    .isVisibleToPlayers(true)
                    .controlledByUserId(controller)
                    .turnEconomy(SPENT)
                    .armourClass(13)
                    .speed(Map.of("walk", 20))
                    .build();
        }

        @Test
        @DisplayName("A companion the DM controls, as Summon Lesser Demons' demons, is seen as a monster")
        void dmControlled_hidesNumbers() {
            UUID dretch = UUID.randomUUID();
            var view = EncounterViews.playerView(encounter(false, companion(dretch, null), gimli()));

            ParticipantResponse seen = find(view, dretch);
            assertNull(seen.getHpCurrent());
            assertNull(seen.getMonsterId());
            assertNull(seen.getTurnEconomy());
            assertEquals("BLOODIED", seen.getHealthStatus());
            assertNull(seen.getArmourClass());
            assertNull(seen.getSpeed());
            assertTrue(EncounterViews.numbersHidden(companion(dretch, null)));
        }

        @Test
        @DisplayName("A companion a player controls, as a druid's wolves, is seen as a player character is")
        void playerControlled_showsNumbers() {
            UUID wolf = UUID.randomUUID();
            var view = EncounterViews.playerView(encounter(false, companion(wolf, playerId)));

            ParticipantResponse seen = find(view, wolf);
            assertEquals(9, seen.getHpCurrent());
            assertEquals(SPENT, seen.getTurnEconomy());
            assertEquals(13, seen.getArmourClass());
            assertEquals(Map.of("walk", 20), seen.getSpeed());
            assertFalse(EncounterViews.numbersHidden(companion(wolf, playerId)));
        }
    }

    @Nested
    @DisplayName("A hidden creature leaves no trace in the Player View (D245)")
    class NoTraceOfTheHidden {

        // Gimli and the goblin are visible; the bugbear is hidden from players
        private EncounterResponse dmView(ParticipantResponse gimli) {
            return encounter(false, gimli, goblin(7), bugbear(false));
        }

        private EncounterResponse.SpellEffectResponse effect() {
            return EncounterResponse.SpellEffectResponse.builder().id(UUID.randomUUID()).spell("Dominate Person")
                    .startedRound(1).triggers(List.of()).repeatableTriggers(List.of())
                    .summonedParticipantIds(List.of(goblinId, bugbearId))
                    .affectedIds(List.of(goblinId, bugbearId))
                    .controlledIds(List.of(bugbearId, goblinId))
                    .risingIds(List.of(goblinId, bugbearId))
                    .usableByIds(List.of(bugbearId, goblinId))
                    .tallies(List.of(new SpellEffectEntry.Tally(bugbearId, 1, 0, false),
                            new SpellEffectEntry.Tally(goblinId, 0, 2, false)))
                    .delayed(List.of())
                    .build();
        }

        @Test
        @DisplayName("A condition whose source is hidden stays, without its source's ID, its name or its turn; a visible "
                + "source's is kept")
        void conditionSources() {
            var grappled = ConditionEntry.fromEffect("grappled", null, 1, "Bugbear", bugbearId, null);
            var restrained = new ConditionEntry(UUID.randomUUID(), "restrained", 1, 1, "Bugbear", bugbearId, null, null,
                    EndRule.endOfTurn(bugbearId), null);
            var held = ConditionEntry.fromEffect("paralyzed", 10, 1, "Hold Person", bugbearId, null);
            var prone = ConditionEntry.fromEffect("prone", null, 1, "Goblin", goblinId, null);
            var dm = dmView(gimli().toBuilder().activeConditions(List.of(grappled, restrained, held, prone)).build());

            List<ConditionEntry> seen = find(EncounterViews.playerView(dm), gimliId).getActiveConditions();

            assertEquals(List.of("grappled", "restrained", "paralyzed", "prone"),
                    seen.stream().map(ConditionEntry::name).toList());
            assertNull(seen.get(0).sourceParticipantId());
            assertNull(seen.get(0).sourceSpellName());
            assertEquals(grappled.id(), seen.get(0).id());
            assertNull(seen.get(1).sourceParticipantId());
            assertEquals(new EndRule(EndRule.Type.END_OF_TURN, null), seen.get(1).endRule());
            // A spell's name stays; its caster and the caster's turn its duration counts on go
            assertEquals("Hold Person", seen.get(2).sourceSpellName());
            assertNull(seen.get(2).sourceParticipantId());
            assertEquals(new EndRule(EndRule.Type.AFTER_ROUNDS, null), seen.get(2).endRule());
            assertSame(prone, seen.get(3));
            // The DM's view keeps every source
            assertEquals(bugbearId, find(dm, gimliId).getActiveConditions().get(0).sourceParticipantId());
        }

        @Test
        @DisplayName("A summoned creature's caster is blank when hidden, kept when visible")
        void summonedBy() {
            UUID wolfId = UUID.randomUUID();
            UUID hawkId = UUID.randomUUID();
            var wolf = bugbear(true).toBuilder().id(wolfId).displayName("Wolf").participantType("COMPANION")
                    .summonedByParticipantId(bugbearId).build();
            var hawk = bugbear(true).toBuilder().id(hawkId).displayName("Hawk").participantType("COMPANION")
                    .summonedByParticipantId(gimliId).build();

            var view = EncounterViews.playerView(encounter(false, gimli(), wolf, hawk, bugbear(false)));

            assertNull(find(view, wolfId).getSummonedByParticipantId());
            assertEquals(gimliId, find(view, hawkId).getSummonedByParticipantId());
        }

        @Test
        @DisplayName("A Spell Effect's lists of creatures and its tallies leave out the hidden and keep the visible")
        void spellEffectLists() {
            var dm = dmView(gimli().toBuilder().activeEffects(List.of(effect())).build());

            var seen = find(EncounterViews.playerView(dm), gimliId).getActiveEffects().getFirst();

            assertEquals(List.of(goblinId), seen.getSummonedParticipantIds());
            assertEquals(List.of(goblinId), seen.getAffectedIds());
            assertEquals(List.of(goblinId), seen.getControlledIds());
            assertEquals(List.of(goblinId), seen.getRisingIds());
            assertEquals(List.of(goblinId), seen.getUsableByIds());
            assertEquals(List.of(goblinId), seen.getTallies().stream().map(SpellEffectEntry.Tally::creature).toList());
            assertEquals(2, find(dm, gimliId).getActiveEffects().getFirst().getTallies().size());
        }

        @Test
        @DisplayName("A chip from a hidden monster's effect names neither its caster nor the monster")
        void chipFromAHiddenMonster() {
            var drain = EncounterResponse.SpellModifierResponse.builder().effectId(UUID.randomUUID())
                    .casterId(bugbearId).spell("Bugbear's Life Drain").label("Bugbear's Life Drain")
                    .modifiers(List.of("-5 HP maximum")).hinders(true).build();
            var bless = EncounterResponse.SpellModifierResponse.builder().effectId(UUID.randomUUID())
                    .casterId(goblinId).spell("Bless").label("Bless").modifiers(List.of()).build();
            var dm = dmView(gimli().toBuilder().spellModifiers(List.of(drain, bless)).build());

            var chips = find(EncounterViews.playerView(dm), gimliId).getSpellModifiers();

            assertNull(chips.get(0).getCasterId());
            assertEquals("A hidden creature's Life Drain", chips.get(0).getLabel());
            assertEquals("A hidden creature's Life Drain", chips.get(0).getSpell());
            assertEquals(goblinId, chips.get(1).getCasterId());
        }

        @Test
        @DisplayName("A reaction offer's option aimed at a hidden creature goes, one aimed at a visible one stays")
        void reactionOfferTargets() {
            var atBugbear = ReactionOffer.ReactionOption.spell("Hellish Rebuke", "Hellish Rebuke", null, List.of(1),
                    null, List.of(bugbearId), true, "2d10 fire at Bugbear");
            var atGoblin = ReactionOffer.ReactionOption.spell("Hellish Rebuke", "Hellish Rebuke", null, List.of(1),
                    null, List.of(goblinId), true, "2d10 fire at Goblin");
            var offer = new ReactionOffer(UUID.randomUUID(), null, gimliId, "Gimli", ReactionOffer.Trigger.DAMAGE,
                    goblinId, "Goblin", null, null, false, 3, List.of("fire"), null, null, List.of(atBugbear, atGoblin));
            var dm = dmView(gimli()).toBuilder().reactionOffers(List.of(offer)).build();

            var seen = EncounterViews.playerView(dm).getReactionOffers().getFirst();

            assertEquals(List.of(List.of(goblinId)), seen.options().stream()
                    .map(ReactionOffer.ReactionOption::targetIds).toList());
            assertEquals("2d10 fire at Goblin", seen.options().getFirst().note());
            assertEquals(2, EncounterViews.forUser(dm, dmId).getReactionOffers().getFirst().options().size());
        }

        @Test
        @DisplayName("A player's spell result leaves out a hidden target and its name; the DM's keeps them")
        void spellResultTargets() {
            var result = CastSpellResponse.builder()
                    .encounterState(dmView(gimli()))
                    .spellName("Fireball")
                    .resultSummary("Gimli casts Fireball at Goblin and Bugbear.")
                    .targets(List.of(
                            CastSpellResponse.TargetOutcome.builder().targetId(goblinId).targetName("Goblin")
                                    .outcome("FAILED_SAVE").conditionsApplied(List.of()).build(),
                            CastSpellResponse.TargetOutcome.builder().targetId(bugbearId).targetName("Bugbear")
                                    .outcome("FAILED_SAVE").conditionsApplied(List.of()).build()))
                    .build();

            var forPlayer = EncounterViews.forUser(result, playerId);
            var forDm = EncounterViews.forUser(result, dmId);

            assertEquals(List.of(goblinId), forPlayer.getTargets().stream()
                    .map(CastSpellResponse.TargetOutcome::getTargetId).toList());
            assertEquals("Gimli casts Fireball at Goblin and a hidden creature.", forPlayer.getResultSummary());
            assertEquals(2, forDm.getTargets().size());
            assertEquals("Gimli casts Fireball at Goblin and Bugbear.", forDm.getResultSummary());
        }

        @Test
        @DisplayName("A player's monster action result leaves out a hidden target, with what it took from the totals")
        void monsterActionTargets() {
            var onGoblin = new MonsterActionResponse.TargetResult(goblinId, "Goblin", 4, 0, false, List.of("prone"),
                    "HIT", 15, 18, "slashing", false, 0, List.of());
            var onBugbear = new MonsterActionResponse.TargetResult(bugbearId, "Bugbear", 6, 0, false,
                    List.of("grappled"), "HIT", 15, 18, "slashing", true, 2, List.of());
            var action = new MonsterActionResponse(true, "Wolf bites Goblin and Bugbear.", 10, 0,
                    List.of(onGoblin, onBugbear), false, null, List.of("prone", "grappled"), true, 2, dmView(gimli()));

            var forPlayer = EncounterViews.forUser(action, playerId);
            var forDm = EncounterViews.forUser(action, dmId);

            assertEquals(List.of(onGoblin), forPlayer.targetResults());
            assertEquals(4, forPlayer.totalDamage());
            assertEquals(List.of("prone"), forPlayer.conditionsInflicted());
            assertFalse(forPlayer.legendaryResistanceAvailable());
            assertEquals(0, forPlayer.legendaryResistanceRemaining());
            assertEquals("Wolf bites Goblin and a hidden creature.", forPlayer.description());
            assertEquals(2, forDm.targetResults().size());
            assertEquals(10, forDm.totalDamage());
        }

        @Test
        @DisplayName("A kept log entry names no hidden creature, but a name players see that holds one stays")
        void logTextNamesNoHiddenCreature() {
            var frightened = CombatLogResponse.builder().id(UUID.randomUUID()).roundNumber(1).targetId(gimliId)
                    .targetName("Gimli").actionType("CONDITION_ADD")
                    .description("Gimli gains condition: frightened of Bugbear").build();
            UUID chiefId = UUID.randomUUID();
            var chief = CombatLogResponse.builder().id(UUID.randomUUID()).roundNumber(1).targetId(chiefId)
                    .targetName("Bugbear Chief").actionType("DAMAGE")
                    .description("DM deals 2 damage to Bugbear Chief").build();
            var startsWith = CombatLogResponse.builder().id(UUID.randomUUID()).roundNumber(1).targetId(gimliId)
                    .targetName("Gimli").actionType("CONDITION_REMOVE")
                    .description("Bugbear's grapple on Gimli ends").build();

            List<CombatLogResponse> log = EncounterViews.playerLog(List.of(frightened, chief, startsWith),
                    Map.of(bugbearId, "Bugbear"), Set.of(bugbearId, chiefId));

            assertEquals(List.of("Gimli gains condition: frightened of a hidden creature",
                            "DM deals 2 damage to Bugbear Chief", "A hidden creature's grapple on Gimli ends"),
                    log.stream().map(CombatLogResponse::getDescription).toList());
        }
    }
}
