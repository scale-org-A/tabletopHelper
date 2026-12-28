package com.tabletophelper.encounter.internal;

import com.tabletophelper.character.state.ClassEntry;
import com.tabletophelper.character.state.ResourcePoolEntry;
import com.tabletophelper.character.state.SpellSlot;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.ParticipantType;
import com.tabletophelper.encounter.dto.AttackRollRequest;
import com.tabletophelper.encounter.dto.CastSpellRequest;
import com.tabletophelper.encounter.dto.UsePoolRequest;
import com.tabletophelper.encounter.state.ConditionEntry;
import com.tabletophelper.rules.Dice;
import com.tabletophelper.rules.combat.AttackRules;
import com.tabletophelper.rules.combat.ChannelDivinity;
import com.tabletophelper.rules.combat.Effect;
import com.tabletophelper.rules.combat.RollMode;
import com.tabletophelper.rules.grid.CreatureSize;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The "Needs a map" rules that read the Battle Map's positions (D246, phase 5, after D199): Pack Tactics' ally within 5
 * feet of the target, the bursts of Ice Knife, Hail of Thorns and Lightning Arrow over every creature near their target,
 * Chaos Bolt's leap within 30 feet, and the turning auras of the ghast, the atropal, the death knight and Lord Soth.
 * With no map, or a token off it, each keeps its earlier behaviour. Squares are 5 ft, every diagonal 5 ft.
 */
class MapRulesTest {

    private static final Map<String, JsonNode> SHIPPED = new HashMap<>();

    private CombatFixture f;

    @BeforeAll
    static void readTemplates() throws IOException {
        try (InputStream in = MapRulesTest.class.getResourceAsStream(
                "/data/spell-effects/spell-effect-definitions.json")) {
            for (JsonNode definition : JacksonDefaults.mapper().readTree(in)) {
                SHIPPED.put(definition.path("spellName").asString(), definition);
            }
        }
    }

    @BeforeEach
    void setUp() {
        f = new CombatFixture();
    }

    private boolean logged(String text) {
        return f.descriptions().stream().anyMatch(line -> line != null && line.contains(text));
    }

    @Nested
    @DisplayName("Pack Tactics (the wolf's, MM p.341): an ally within 5 feet of the target")
    class PackTactics {

        private static final String TRAIT = "[{\"name\": \"Pack Tactics\", \"description\": \"The wolf has advantage "
                + "on an attack roll against a creature if at least one of the wolf's allies is within 5 feet of the "
                + "creature and the ally isn't incapacitated.\"}]";
        private static final Effect BITE = new Effect("Bite", new Effect.Attack(4, RollMode.NORMAL, true, true),
                List.of(new Effect.DamagePart(Dice.parse("2d4"), "piercing")), null, List.of(), false, null);

        private EncounterParticipant fighter;
        private EncounterParticipant wolf;
        private EncounterParticipant packmate;

        @BeforeEach
        void setUp() {
            fighter = f.player("Fighter", 40, 16);
            wolf = wolf("Wolf 1");
            packmate = wolf("Wolf 2");
            f.openMap();
            f.place(fighter, 10, 10);
            f.place(wolf, 9, 10);
        }

        private EncounterParticipant wolf(String name) {
            EncounterParticipant created = f.monster(name, 11, 13);
            created.getMonster().setType("beast");
            created.getMonster().setTraits(TRAIT);
            return created;
        }

        private boolean advantage() {
            return f.stats.target(fighter, BITE, wolf).modifiers().attackSources().stream()
                    .map(AttackRules.Source::reason).anyMatch(CreatureStats.PACK_TACTICS::equals);
        }

        @Test
        @DisplayName("An ally beside the target, diagonals included, gives advantage; one 10 ft from it doesn't")
        void withinFive() {
            f.place(packmate, 11, 11);
            assertThat(advantage()).isTrue();
            f.place(packmate, 12, 10);
            assertThat(advantage()).isFalse();
        }

        @Test
        @DisplayName("The attacker's own place beside the target doesn't count; only another ally's")
        void notTheAttacker() {
            f.place(packmate, 2, 2);
            assertThat(advantage()).isFalse();
        }

        @Test
        @DisplayName("An incapacitated ally beside the target gives none")
        void incapacitatedAlly() {
            f.place(packmate, 10, 11);
            packmate.setActiveConditions(new ArrayList<>(List.of(ConditionEntry.manual("paralyzed", null, 1))));
            assertThat(advantage()).isFalse();
        }

        @Test
        @DisplayName("A Large ally counts from its nearest square: its 2x2 space beside the target gives advantage")
        void largeAlly() {
            // the ally's space is (12,9)-(13,10): its nearest square is next to the fighter's
            f.place(packmate, 12, 9, CreatureSize.LARGE);
            assertThat(advantage()).isFalse();
            f.place(packmate, 11, 9, CreatureSize.LARGE);
            assertThat(advantage()).isTrue();
        }

        @Test
        @DisplayName("An ally off the map, or a target off it, can't be measured, so it counts as before (D199)")
        void unplaced() {
            // the packmate isn't on the map: it counts
            assertThat(advantage()).isTrue();
            f.place(packmate, 30, 30);
            assertThat(advantage()).isFalse();
            // nor is the fighter: nothing can be measured
            f.tokens.removeIf(token -> token.getParticipantId().equals(fighter.getId()));
            assertThat(advantage()).isTrue();
        }

        @Test
        @DisplayName("With no map, any able ally in the fight counts (D199)")
        void noMap() {
            CombatFixture without = new CombatFixture();
            EncounterParticipant target = without.player("Fighter", 40, 16);
            EncounterParticipant attacker = without.monster("Wolf 1", 11, 13);
            attacker.getMonster().setTraits(TRAIT);
            EncounterParticipant ally = without.monster("Wolf 2", 11, 13);
            ally.getMonster().setTraits(TRAIT);
            assertThat(without.stats.target(target, BITE, attacker).modifiers().attackSources())
                    .extracting(AttackRules.Source::reason).contains(CreatureStats.PACK_TACTICS);
        }

        @Test
        @DisplayName("The attack form's preview agrees: Pack Tactics shows only with the ally beside the target")
        void preview() {
            f.place(packmate, 10, 11);
            assertThat(f.attacks.attackRollPreview(f.encounterId(), wolf.getId(), fighter.getId(), true, f.dmUserId)
                    .sources()).anyMatch(source -> source.reason().equals(CreatureStats.PACK_TACTICS));
            f.place(packmate, 20, 20);
            assertThat(f.attacks.attackRollPreview(f.encounterId(), wolf.getId(), fighter.getId(), true, f.dmUserId)
                    .sources()).noneMatch(source -> source.reason().equals(CreatureStats.PACK_TACTICS));
        }
    }

    @Nested
    @DisplayName("Bursts over every creature near the target (Ice Knife, Hail of Thorns, Lightning Arrow)")
    class Bursts {

        private EncounterParticipant aria;
        private EncounterParticipant ogre;
        private EncounterParticipant goblin;
        private EncounterParticipant orc;

        @BeforeEach
        void setUp() {
            aria = f.player("Aria", 40, 15);
            aria.getCharacter().setLevel(5);
            aria.getCharacter().setCharisma(16);
            aria.setSpellSaveDc(13);
            aria.setSpellAttackBonus(5);
            aria.setSpellcastingAbility("CHA");
            ogre = f.monster("Ogre", 60, 11);
            goblin = f.monster("Goblin", 20, 11);
            orc = f.monster("Orc", 15, 11);
            for (String spell : List.of("Ice Knife", "Hail of Thorns", "Lightning Arrow", "Chaos Bolt",
                    "Green-Flame Blade")) {
                JsonNode definition = SHIPPED.get(spell);
                f.spell(spell, definition.path("spellLevel").asInt(), definition.toString());
            }
            f.openMap();
            f.place(aria, 0, 0);
            f.place(ogre, 10, 0);
        }

        private void cast(String spell, int slotLevel, List<EncounterParticipant> targets) {
            f.spellCaster.cast(f.encounter, aria, spell, slotLevel, targets, "CHA", 5, 13, null, "",
                    MetamagicCasting.Plan.NONE, null, null);
        }

        // Aria's ranged attack entered by hand, +5 with 1d8 piercing
        private void shoot(EncounterParticipant target, int... rolls) {
            AttackRollRequest request = new AttackRollRequest();
            request.setTargetId(target.getId());
            request.setAttackBonus(5);
            request.setDamageDice("1d8");
            request.setDamageType("piercing");
            request.setWithin5Ft(false);
            f.dice.script(rolls);
            f.attacks.rollAttack(f.encounterId(), request, aria.getId(), f.dmUserId);
        }

        @Test
        @DisplayName("Ice Knife: the target and each creature within 5 ft of it save, the caster too when it is that "
                + "near; one 15 ft away doesn't (XGE p.157)")
        void iceKnife() {
            f.place(aria, 9, 0);
            f.place(goblin, 11, 1);
            f.place(orc, 13, 0);
            // Aria's ranged spell attack beside the ogre has disadvantage (PHB p.195): 15 and 15 hit, 1d10 6; the burst's
            // 2d6 3 and 3; the ogre's save 5 and Aria's 5 fail, the goblin's 18 succeeds
            f.dice.script(15, 15, 6, 3, 3, 5, 5, 18);
            cast("Ice Knife", 1, List.of(ogre));
            assertEquals(0, f.dice.remaining());
            assertEquals(60 - 6 - 6, ogre.getHpCurrent());
            assertEquals(40 - 6, aria.getHpCurrent());
            assertEquals(20, goblin.getHpCurrent());
            assertEquals(15, orc.getHpCurrent());
        }

        @Test
        @DisplayName("Ice Knife: the DM's pick beyond 5 ft stands as an override, and a creature off the map picked is "
                + "kept")
        void iceKnifeOverride() {
            f.place(orc, 13, 0);
            // goblin off the map, picked; orc on it 15 ft away, picked by the DM; a miss still bursts
            f.dice.script(2, 3, 3, 5, 5, 5);
            cast("Ice Knife", 1, List.of(ogre, goblin, orc));
            assertEquals(0, f.dice.remaining());
            assertEquals(54, ogre.getHpCurrent());
            assertEquals(14, goblin.getHpCurrent());
            assertEquals(9, orc.getHpCurrent());
        }

        @Test
        @DisplayName("Ice Knife: with its target off the map, only the picked creatures join it, as before (D199)")
        void iceKnifeUnplacedTarget() {
            f.tokens.removeIf(token -> token.getParticipantId().equals(ogre.getId()));
            f.place(goblin, 11, 0);
            f.dice.script(15, 6, 3, 3, 5);
            cast("Ice Knife", 1, List.of(ogre));
            assertEquals(0, f.dice.remaining());
            assertEquals(20, goblin.getHpCurrent());
        }

        @Test
        @DisplayName("Hail of Thorns is measured from the creature its ranged attack hits, when it hits, not at the "
                + "cast; the DM's pick at the cast still joins (PHB p.249)")
        void hailOfThorns() {
            f.place(goblin, 30, 30);
            f.place(orc, 40, 40);
            cast("Hail of Thorns", 1, List.of(orc));
            // the goblin walks up to the ogre after the cast
            f.place(goblin, 11, 0);
            // 15 hits, 1d8 3; the thorns' 1d10 8; the ogre's save 5 fails, the orc's 18 and the goblin's 18 halve
            shoot(ogre, 15, 3, 8, 5, 18, 18);
            assertEquals(0, f.dice.remaining());
            assertEquals(60 - 3 - 8, ogre.getHpCurrent());
            assertEquals(20 - 4, goblin.getHpCurrent());
            assertEquals(15 - 4, orc.getHpCurrent());
        }

        @Test
        @DisplayName("Lightning Arrow: each creature within 10 ft of the target saves, hit or miss; one 15 ft away "
                + "doesn't, and the target takes the bolt alone (PHB p.255)")
        void lightningArrow() {
            f.place(goblin, 12, 0);
            f.place(orc, 13, 0);
            cast("Lightning Arrow", 3, List.of());
            // 2 misses; the 4d8 rolls 4s, 16 halved to 8; the goblin's 2d8 2 and 2, its save 2 fails
            shoot(ogre, 2, 4, 4, 4, 4, 2, 2, 2);
            assertEquals(0, f.dice.remaining());
            assertEquals(52, ogre.getHpCurrent());
            assertEquals(16, goblin.getHpCurrent());
            assertEquals(15, orc.getHpCurrent());
        }

        @Test
        @DisplayName("Chaos Bolt leaps to the first creature picked within 30 ft of the one it struck (XGE p.151)")
        void chaosBoltLeap() {
            f.place(goblin, 30, 0);
            f.place(orc, 12, 0);
            // the ogre: 15 hits, d8s 2 and 2 (cold), d6 3, so it leaps; the orc: 15 hits, d8s 1 and 6, d6 2
            f.dice.script(15, 2, 2, 3, 15, 1, 6, 2);
            cast("Chaos Bolt", 1, List.of(ogre, goblin, orc));
            assertEquals(0, f.dice.remaining());
            assertThat(logged("Chaos Bolt leaps from Ogre to Orc")).isTrue();
            assertEquals(20, goblin.getHpCurrent());
            assertEquals(15 - 9, orc.getHpCurrent());
        }

        @Test
        @DisplayName("Chaos Bolt with no creature picked names those within 30 ft on the map for the DM")
        void chaosBoltUnpicked() {
            f.place(goblin, 12, 0);
            f.place(orc, 30, 0);
            f.dice.script(15, 2, 2, 3);
            cast("Chaos Bolt", 1, List.of(ogre));
            assertThat(logged("the DM resolves it, as none was picked (within 30 feet on the map: Goblin).")).isTrue();
        }

        @Test
        @DisplayName("Chaos Bolt with no creature picked doesn't name a hidden creature within 30 feet (D245)")
        void chaosBoltUnpickedHidden() {
            f.place(goblin, 12, 0);
            goblin.setIsVisibleToPlayers(false);
            f.dice.script(15, 2, 2, 3);
            cast("Chaos Bolt", 1, List.of(ogre));
            assertThat(logged("the DM resolves it, as none was picked.")).isTrue();
        }

        @Nested
        @DisplayName("A player's cast")
        class PlayersCast {

            private UUID player;

            @BeforeEach
            void setUp() {
                player = f.playerControlling(aria);
                f.turnOf(aria);
                aria.setSpellSlotsCurrent(Map.of("1", new SpellSlot(4, 0)));
                f.spell("Hail of Thorns", 1, SHIPPED.get("Hail of Thorns").toString())
                        .setRangeDistance("Self");
                f.knows(aria, "Hail of Thorns");
            }

            private void hail(EncounterParticipant... picked) {
                CastSpellRequest request = new CastSpellRequest();
                request.setSpellName("Hail of Thorns");
                request.setSlotLevel(1);
                request.setTargetIds(java.util.Arrays.stream(picked).map(EncounterParticipant::getId).toList());
                f.spellcasting.castSpell(f.encounterId(), request, aria.getId(), player);
            }

            @Test
            @DisplayName("can't pick a creature on the map for Hail of Thorns, which the map finds when it hits; one "
                    + "off the map can be")
            void picksOffTheMap() {
                f.place(goblin, 11, 0);
                ConflictException refused = assertThrows(ConflictException.class, () -> hail(goblin));
                assertEquals("Goblin is on the Battle Map, which finds the creatures within 5 ft of the creature Hail "
                        + "of Thorns's attack reaches when it does: pick only creatures off the map",
                        refused.getMessage());
                assertThat(f.log).isEmpty();
                hail(orc);
                assertThat(logged("Aria casts Hail of Thorns")).isTrue();
            }
        }
    }

    @Nested
    @DisplayName("Turning auras (Turn Defiance, Turn Resistance Aura, Marshal Undead)")
    class TurningAuras {

        private static final String CLERIC_CD = "class:cleric-channel-divinity";

        private EncounterParticipant cleric;

        @BeforeEach
        void setUp() {
            cleric = f.player("Tam", 30, 16);
            cleric.getCharacter().setWisdom(16);
            cleric.getCharacter().setMulticlassEntries(List.of(new ClassEntry(UUID.randomUUID(), "Cleric",
                    UUID.randomUUID(), "Life Domain", 2)));
            cleric.getCharacter().setLevel(2);
            cleric.setResourcePoolsCurrent(new ArrayList<>(List.of(new ResourcePoolEntry(CLERIC_CD, "Channel Divinity",
                    "CLASS", null, 1, "1", 1, "shortRest", null, null, "ACTION", "sun",
                    Map.of("effect", "channel-divinity")))));
            f.turnOf(cleric);
        }

        private EncounterParticipant undead(String name, String traitName, String words) {
            EncounterParticipant creature = f.monster(name, 30, 12);
            creature.getMonster().setType("undead");
            if (traitName != null) {
                creature.getMonster().setTraits("[{\"name\": \"" + traitName + "\", \"description\": \"" + words
                        + "\"}]");
            }
            return creature;
        }

        private EncounterParticipant ghast() {
            return undead("Ghast", "Turn Defiance", "The ghast and any ghouls within 30 feet of it have advantage on "
                    + "saving throws against effects that turn undead.");
        }

        private EncounterParticipant soth() {
            return undead("Lord Soth", "Marshal Undead", "Unless Soth is incapacitated, he and Undead creatures of his "
                    + "choice within 60 feet of him are immune to features that turn Undead.");
        }

        private void turn(EncounterParticipant... targets) {
            f.poolUse.usePool(f.encounterId(), new UsePoolRequest(cleric.getId(), CLERIC_CD, null, "turn-undead",
                    java.util.Arrays.stream(targets).map(EncounterParticipant::getId).toList()), f.dmUserId);
        }

        @Test
        @DisplayName("A player's Turn Undead reaches only undead within 30 ft on the map; the DM's isn't refused (PHB "
                + "p.59)")
        void turnUndeadRange() {
            f.openMap();
            UUID player = f.playerControlling(cleric);
            EncounterParticipant zombie = undead("Zombie", null, null);
            f.place(cleric, 0, 0);
            f.place(zombie, 7, 0);

            assertThrows(ConflictException.class, () -> f.poolUse.usePool(f.encounterId(), new UsePoolRequest(
                    cleric.getId(), CLERIC_CD, null, "turn-undead", List.of(zombie.getId())), player));
            assertEquals(0, f.dice.remaining());

            f.place(zombie, 6, 0);
            f.dice.script(2);
            f.poolUse.usePool(f.encounterId(), new UsePoolRequest(cleric.getId(), CLERIC_CD, null, "turn-undead",
                    List.of(zombie.getId())), player);
            assertThat(CombatFixture.conditionNames(zombie)).contains(ChannelDivinity.TURNED);
        }

        @Test
        @DisplayName("A ghoul within 30 ft of a ghast saves with advantage; a zombie beside it doesn't, being no ghoul")
        void turnDefiance() {
            f.openMap();
            EncounterParticipant ghast = ghast();
            EncounterParticipant ghoul = undead("Ghoul", null, null);
            EncounterParticipant zombie = undead("Zombie", null, null);
            f.place(ghast, 10, 10);
            f.place(ghoul, 16, 10);
            f.place(zombie, 11, 10);
            // the ghoul rolls two d20s, the zombie one
            f.dice.script(2, 2, 2);
            turn(ghoul, zombie);
            assertEquals(0, f.dice.remaining());
            assertThat(CombatFixture.conditionNames(ghoul)).contains(ChannelDivinity.TURNED);
        }

        @Test
        @DisplayName("A ghoul 35 ft from the ghast, off the map, or in a fight with no map has no advantage; the "
                + "ghast itself always has it")
        void turnDefianceOutOfRange() {
            f.openMap();
            EncounterParticipant ghast = ghast();
            EncounterParticipant ghoul = undead("Ghoul", null, null);
            f.place(ghast, 10, 10);
            f.place(ghoul, 17, 10);
            f.dice.script(2, 2, 2, 2);
            turn(ghoul, ghast);
            assertEquals(1, f.dice.remaining());

            CombatFixture without = new CombatFixture();
            f = without;
            setUp();
            ghast();
            EncounterParticipant far = undead("Ghoul", null, null);
            f.dice.script(2, 2);
            turn(far);
            assertEquals(1, f.dice.remaining());
        }

        @Test
        @DisplayName("Lord Soth's allied undead within 60 ft are immune, unless he is incapacitated; a party's undead "
                + "isn't his choice (DSotDQ p.206)")
        void marshalUndead() {
            f.openMap();
            EncounterParticipant soth = soth();
            EncounterParticipant zombie = undead("Zombie", null, null);
            EncounterParticipant summoned = undead("Skeleton", null, null);
            summoned.setParticipantType(ParticipantType.COMPANION);
            summoned.setSummonedByParticipantId(cleric.getId());
            f.place(soth, 10, 10);
            f.place(zombie, 20, 10);
            f.place(summoned, 12, 10);
            f.dice.script(2);
            turn(zombie, summoned);
            assertEquals(0, f.dice.remaining());
            assertThat(logged("Zombie is immune to being turned (Marshal Undead).")).isTrue();
            assertThat(CombatFixture.conditionNames(summoned)).contains(ChannelDivinity.TURNED);
        }

        @Test
        @DisplayName("Lord Soth stunned shields no one, and a zombie beyond 60 ft never was")
        void marshalUndeadIncapacitated() {
            f.openMap();
            EncounterParticipant soth = soth();
            EncounterParticipant near = undead("Zombie", null, null);
            EncounterParticipant far = undead("Ghoul", null, null);
            f.place(soth, 10, 10);
            f.place(near, 11, 10);
            f.place(far, 23, 10);
            soth.setActiveConditions(new ArrayList<>(List.of(ConditionEntry.manual("stunned", null, 1))));
            f.dice.script(2, 2);
            turn(near, far);
            assertEquals(0, f.dice.remaining());
            assertThat(CombatFixture.conditionNames(near)).contains(ChannelDivinity.TURNED);
            assertThat(CombatFixture.conditionNames(far)).contains(ChannelDivinity.TURNED);
        }

        @Test
        @DisplayName("The atropal's aura gives any other undead within 30 ft advantage; a death knight's own Marshal "
                + "Undead gives it advantage with no map")
        void atropalAndDeathKnight() {
            f.openMap();
            EncounterParticipant atropal = undead("Atropal", "Turn Resistance Aura", "The atropal and any other undead "
                    + "creature within 30 feet of it has advantage on saving throws against any effect that turns "
                    + "undead.");
            EncounterParticipant zombie = undead("Zombie", null, null);
            f.place(atropal, 0, 0);
            f.place(zombie, 6, 0);
            f.dice.script(2, 2);
            turn(zombie);
            assertEquals(0, f.dice.remaining());

            f = new CombatFixture();
            setUp();
            EncounterParticipant knight = undead("Death Knight", "Marshal Undead", "Unless the death knight is "
                    + "incapacitated, it and undead creatures of its choice within 60 feet of it have advantage on "
                    + "saving throws against features that turn undead.");
            f.dice.script(2, 2);
            turn(knight);
            assertEquals(0, f.dice.remaining());
        }
    }

    @Nested
    @DisplayName("Reading the words")
    class Words {

        @Test
        @DisplayName("Turning auras: their distance, immunity or advantage, whom they cover and the incapacitation "
                + "they stop at; Turn Resistance alone reaches no one else")
        void auras() {
            assertThat(ChannelDivinity.turningAura("Turn Defiance", "The ghast and any ghouls within 30 feet of it "
                    + "have advantage on saving throws against effects that turn undead.")).contains(
                    new ChannelDivinity.TurningAura("Turn Defiance", 30, false, ChannelDivinity.AuraCovers.GHOULS,
                            false));
            assertThat(ChannelDivinity.turningAura("Marshal Undead", "Unless Soth is incapacitated, he and Undead "
                    + "creatures of his choice within 60 feet of him are immune to features that turn Undead."))
                    .contains(new ChannelDivinity.TurningAura("Marshal Undead", 60, true,
                            ChannelDivinity.AuraCovers.CHOSEN_UNDEAD, true));
            assertThat(ChannelDivinity.turningAura("Turn Resistance Aura", "The atropal and any other undead creature "
                    + "within 30 feet of it has advantage on saving throws against any effect that turns undead."))
                    .contains(new ChannelDivinity.TurningAura("Turn Resistance Aura", 30, false,
                            ChannelDivinity.AuraCovers.UNDEAD, false));
            assertThat(ChannelDivinity.turningAura("Turn Resistance", "The vampire spawn has advantage on saving "
                    + "throws against effects that turn undead.")).isEmpty();
            assertThat(ChannelDivinity.ghoul("Ghoul")).isTrue();
            assertThat(ChannelDivinity.ghoul("Ghast")).isFalse();
        }

        private JsonNode save(String description) {
            return JacksonDefaults.mapper().readTree(description == null
                    ? "{\"name\": \"Frightful Presence\", \"deliveryMethod\": \"SAVING_THROW\"}"
                    : "{\"name\": \"X\", \"deliveryMethod\": \"SAVING_THROW\", \"description\": \""
                    + description.replace("\"", "\\\"") + "\"}");
        }

        @Test
        @DisplayName("\"Each creature of its choice within N feet\" of the monster gives N, from the stat block when "
                + "the template has no words; one creature, a few, or creatures near its target give none")
        void choiceWithin() {
            assertThat(MonsterTargeting.choiceWithinFeet(save(null), () -> "Each creature of the dragon's choice that "
                    + "is within 120 feet of the dragon and aware of it must succeed on a DC 19 Wisdom saving throw"))
                    .isEqualTo(120);
            assertThat(MonsterTargeting.choiceWithinFeet(save("The elder brain magically emits psychic energy. "
                    + "Creatures of the elder brain's choice within 60 feet of it must succeed"), null)).isEqualTo(60);
            assertThat(MonsterTargeting.choiceWithinFeet(save("Each creature of the abishai's choice that is within "
                    + "120 feet and aware of it must succeed"), null)).isEqualTo(120);
            assertThat(MonsterTargeting.choiceWithinFeet(save("One creature of the quasit's choice within 20 feet of "
                    + "it must succeed"), null)).isNull();
            assertThat(MonsterTargeting.choiceWithinFeet(save("This wind engulfs up to three creatures of the ghost's "
                    + "choice that it can see within 60 feet of it."), null)).isNull();
            assertThat(MonsterTargeting.choiceWithinFeet(save("The lightning jumps from the target to each creature "
                    + "of the fluxcharger's choice within 30 feet of the target."), null)).isNull();
            assertThat(MonsterTargeting.choiceWithinFeet(JacksonDefaults.mapper().readTree(
                    "{\"name\": \"Battle Cry\", \"description\": \"Each creature of the war chief's choice that is "
                            + "within 30 feet of it gains advantage\"}"), null)).isNull();
        }

        @Test
        @DisplayName("A stat block entry is found by its name whatever its case and bracketed recharge")
        void statBlockWords() {
            String actions = "[{\"name\": \"Bite\", \"description\": \"Melee.\"}, "
                    + "{\"name\": \"Mind Blast (Recharge 5-6)\", \"description\": \"Creatures of its choice.\"}]";
            assertThat(MonsterTargeting.statBlockWords(JacksonDefaults.mapper(), "mind blast", null, actions))
                    .isEqualTo("Creatures of its choice.");
            assertThat(MonsterTargeting.statBlockWords(JacksonDefaults.mapper(), "Tail", actions)).isNull();
        }
    }
}
