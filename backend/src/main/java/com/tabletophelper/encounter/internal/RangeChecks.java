package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.rules.combat.ActionEconomy;
import com.tabletophelper.rules.combat.AttackRules;
import com.tabletophelper.rules.combat.LifeState;
import com.tabletophelper.rules.combat.RollMode;
import com.tabletophelper.shared.ConflictException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The server's own range checks on a Battle Map (D246). The browser greys what is out of range, and the server checks a
 * player's request again before anything is charged: a target beyond a spell's, a weapon's or a monster action's
 * range is a 409 that names the distance. The DM is never refused, and a token that isn't on the map is never measured.
 * A spell or action with an area isn't checked here but against the area placed for it ({@link AreaChecks}), except a
 * spell whose area is centred on its main target, as Ice Knife's burst (XGE p.157), whose main target still is.
 */
final class RangeChecks {

    /** How far a Touch spell reaches: a creature next to the caster (PHB p.203). */
    static final int TOUCH_FEET = 5;

    /** Within this the ranged attacks of a creature next to a hostile one have disadvantage (PHB p.195). */
    static final int CLOSE_COMBAT_FEET = 5;

    /** The disadvantage beyond a ranged weapon's normal range (PHB p.147), as the attack names it. */
    static final String LONG_RANGE = "long range";

    /** The disadvantage of a ranged attack made next to a hostile creature (PHB p.195), as the attack names it. */
    static final String CLOSE_COMBAT = "hostile creature within 5 ft";

    /** The feat that takes away close combat's disadvantage (PHB p.165). */
    static final String CROSSBOW_EXPERT = "Crossbow Expert";

    /*
     * The Spell Effects whose later uses reach only as far as the spell from its caster, in feet: Witch Bolt's and
     * Enervation's end "if the target is ever outside the spell's range" (PHB p.289, XGE p.155), Telekinesis acts on "one
     * creature or object that you can see within range" each round (PHB p.280), and Eyebite each turn targets another
     * creature "within 60 feet of you" (PHB p.238). Others move with what they made, as Spiritual Weapon's weapon (PHB
     * p.278), so they aren't measured from the caster.
     */
    private static final Map<String, Integer> DIRECTED_FROM_CASTER = Map.of(
            "witch bolt", 30, "enervation", 60, "telekinesis", 60, "eyebite", 60);

    /*
     * Chaos Bolt leaps "to a different creature of your choice within 30 feet of" the one it struck (XGE p.151): each
     * picked creature is measured from the one before it, the first from the main target.
     */
    private static final String CHAOS_BOLT = "chaos bolt";

    /** The feat whose spell attacks reach twice as far (PHB p.170). */
    static final String SPELL_SNIPER = "Spell Sniper";

    /** The invocation that gives Eldritch Blast a range of 300 feet (PHB p.111). */
    static final String ELDRITCH_SPEAR = "Eldritch Spear";

    /** The feat whose ranged weapon attacks have no disadvantage at long range (PHB p.170). */
    static final String SHARPSHOOTER = "Sharpshooter";

    // Distant Spell makes a Touch spell's range 30 feet (PHB p.102)
    private static final int DISTANT_TOUCH_FEET = 30;

    private RangeChecks() {
    }

    /**
     * A spell's range as its caster casts it (D246): Eldritch Spear makes Eldritch Blast's 300 feet (PHB p.111), Spell
     * Sniper doubles the range of a spell that makes an attack roll (PHB p.170), and Distant Spell doubles a range of 5
     * feet or more and makes Touch 30 feet (PHB p.102). Each applies to the range the one before it gave. A spell whose
     * range is Self, Sight, Unlimited or Special is as it was.
     *
     * @param distant the cast spends Distant Spell, which the caster chooses as it casts
     */
    static Targeting extended(Targeting targeting, EncounterParticipant caster, String spellName, boolean distant) {
        if (targeting == null) {
            return null;
        }
        Targeting result = targeting;
        com.tabletophelper.character.PlayerCharacter character = caster != null ? caster.getCharacter() : null;
        if (character != null && "eldritch blast".equalsIgnoreCase(spellName)
                && FeatureEffects.hasFeature(character, ELDRITCH_SPEAR)) {
            result = result.withRange(com.tabletophelper.rules.grid.RangeType.DISTANCE, 300);
        }
        if (character != null && result.spellAttack() != null && result.rangeFeet() != null
                && result.rangeType() == com.tabletophelper.rules.grid.RangeType.DISTANCE
                && com.tabletophelper.character.DmAdjustments.hasFeat(character, SPELL_SNIPER)) {
            result = result.withRange(result.rangeType(), result.rangeFeet() * 2);
        }
        if (distant) {
            if (result.rangeType() == com.tabletophelper.rules.grid.RangeType.TOUCH) {
                result = result.withRange(com.tabletophelper.rules.grid.RangeType.DISTANCE, DISTANT_TOUCH_FEET);
            } else if (result.rangeType() == com.tabletophelper.rules.grid.RangeType.DISTANCE
                    && result.rangeFeet() != null && result.rangeFeet() >= TOUCH_FEET) {
                result = result.withRange(result.rangeType(), result.rangeFeet() * 2);
            }
        }
        return result;
    }

    /** Whether the attacker's ranged weapon attacks have no disadvantage at long range: it has Sharpshooter. */
    static boolean ignoresLongRange(EncounterParticipant attacker) {
        return attacker != null && attacker.getCharacter() != null
                && com.tabletophelper.character.DmAdjustments.hasFeat(attacker.getCharacter(), SHARPSHOOTER);
    }

    /**
     * Refuses a spell's target out of its range (D246).
     *
     * @param mains        the spell's own targets, measured from the caster
     * @param picked       the creatures picked for what follows it (D200), measured from the main targets; empty for none
     * @param pickedWithin how far from a main target a picked creature may be; null when the spell picks none
     * @param roles        whether the spell has main and picked targets, so an area centred on its main target doesn't
     *                     keep the main target from being measured
     * @param selfOnly     whether the spell affects only its caster when its range is Self
     * @param familiars    the caster's familiars, any of which may deliver a Touch spell as if it had cast it, while
     *                     within 100 feet of the caster (Find Familiar, PHB p.240); empty for none
     */
    static void requireSpellRange(MapPositions.Board board, EncounterParticipant caster, String spellName,
                                  Targeting targeting, List<EncounterParticipant> mains,
                                  List<EncounterParticipant> picked, Integer pickedWithin, boolean roles,
                                  boolean selfOnly, List<EncounterParticipant> familiars) {
        if (targeting != null && (targeting.area() == null || roles)) {
            for (EncounterParticipant target : mains) {
                if (targeting.rangeType() == com.tabletophelper.rules.grid.RangeType.TOUCH
                        && deliveredByFamiliar(board, caster, target, familiars)) {
                    continue;
                }
                requireSpellTarget(board, caster, spellName, targeting, target, selfOnly && pickedWithin == null);
            }
        }
        if (pickedWithin == null || mains.isEmpty()) {
            return;
        }
        boolean chain = CHAOS_BOLT.equals(spellName.toLowerCase(Locale.ROOT));
        for (int i = 0; i < picked.size(); i++) {
            EncounterParticipant creature = picked.get(i);
            List<EncounterParticipant> from = chain && i > 0 ? List.of(picked.get(i - 1)) : mains;
            EncounterParticipant nearest = null;
            int distance = Integer.MAX_VALUE;
            for (EncounterParticipant main : from) {
                OptionalInt feet = board.rangeFeet(main.getId(), creature.getId());
                if (feet.isEmpty()) {
                    // A main target or the creature off the map: nothing to measure
                    nearest = null;
                    break;
                }
                if (feet.getAsInt() < distance) {
                    distance = feet.getAsInt();
                    nearest = main;
                }
            }
            if (nearest != null && distance > pickedWithin) {
                throw new ConflictException(creature.getDisplayName() + " is " + distance + " ft from "
                        + nearest.getDisplayName() + ", beyond the " + pickedWithin + " ft " + spellName
                        + " reaches from it");
            }
        }
    }

    /**
     * Refuses a player's pick of a creature on the Battle Map for a rider whose burst reaches every creature near the
     * creature its next attack reaches, as Hail of Thorns' 5 feet (PHB p.249) and Lightning Arrow's 10 (PHB p.255): the
     * map finds those when the rider fires, measured from the creature attacked, so only a creature off the map can be
     * picked at the cast (D246, phase 5). The DM isn't refused, and their pick stands as an override.
     */
    static void requirePicksOffMap(MapPositions.Board board, String spellName, int splashFeet,
                                   List<EncounterParticipant> picked) {
        for (EncounterParticipant creature : picked) {
            if (board.isPlaced(creature.getId())) {
                throw new ConflictException(creature.getDisplayName() + " is on the Battle Map, which finds the "
                        + "creatures within " + splashFeet + " ft of the creature " + spellName + "'s attack reaches "
                        + "when it does: pick only creatures off the map");
            }
        }
    }

    // The most a familiar delivering a touch spell may be from its caster (PHB p.240)
    private static final int FAMILIAR_DELIVERY_FEET = 100;

    // Whether a familiar of the caster's, within 100 feet of it, is within reach of a touch on the target (PHB p.240)
    private static boolean deliveredByFamiliar(MapPositions.Board board, EncounterParticipant caster,
                                               EncounterParticipant target, List<EncounterParticipant> familiars) {
        return familiars.stream().anyMatch(familiar -> board.within(familiar.getId(), caster.getId(),
                FAMILIAR_DELIVERY_FEET) && board.within(familiar.getId(), target.getId(), TOUCH_FEET));
    }

    private static void requireSpellTarget(MapPositions.Board board, EncounterParticipant caster, String spellName,
                                           Targeting targeting, EncounterParticipant target, boolean selfOnly) {
        boolean self = target.getId().equals(caster.getId());
        switch (targeting.rangeType()) {
            case SELF -> {
                if (selfOnly && !self) {
                    throw new ConflictException(spellName + "'s range is Self, so it affects only "
                            + caster.getDisplayName() + ", not " + target.getDisplayName());
                }
            }
            case DISTANCE -> {
                if (targeting.rangeFeet() != null) {
                    requireWithin(board, caster, target, targeting.rangeFeet(),
                            "beyond " + spellName + "'s range of " + targeting.rangeFeet() + " ft");
                }
            }
            case TOUCH -> requireWithin(board, caster, target, TOUCH_FEET,
                    "and " + spellName + " needs a touch, within " + TOUCH_FEET + " ft");
            default -> {
                // Sight, Unlimited and Special aren't measured on the map
            }
        }
    }

    /**
     * Refuses a directed use of a Spell Effect whose reach is measured from its caster, as Witch Bolt's (PHB p.289),
     * against a target beyond it; any other effect's use isn't measured (D246).
     */
    static void requireDirectedRange(MapPositions.Board board, EncounterParticipant caster, String spellName,
                                     List<EncounterParticipant> targets) {
        Integer feet = DIRECTED_FROM_CASTER.get(spellName.toLowerCase(Locale.ROOT));
        if (feet == null) {
            return;
        }
        for (EncounterParticipant target : targets) {
            requireWithin(board, caster, target, feet, "beyond " + spellName + "'s range of " + feet + " ft");
        }
    }

    /**
     * Refuses a weapon attack beyond what the weapon reaches (D246): its reach for a melee weapon, and its long range
     * for a ranged or thrown one (PHB p.147). A weapon with neither isn't measured.
     *
     * @param distance the range between the attacker and the target in feet
     */
    static void requireWeaponRange(EncounterParticipant attacker, EncounterParticipant target, String weaponName,
                                   Targeting targeting, int distance) {
        if (targeting == null) {
            return;
        }
        Integer furthestRange = targeting.longRangeFeet() != null ? targeting.longRangeFeet() : targeting.rangeFeet();
        int reach = targeting.reachFeet() != null ? targeting.reachFeet() : 0;
        int furthest = Math.max(reach, furthestRange != null ? furthestRange : 0);
        if (furthest > 0 && distance > furthest) {
            throw new ConflictException(target.getDisplayName() + " is " + distance + " ft from "
                    + attacker.getDisplayName() + ", beyond the " + weaponName + "'s "
                    + (furthestRange != null && furthestRange >= reach
                            ? (targeting.longRangeFeet() != null ? "long range" : "range") + " of " + furthestRange
                            : "reach of " + reach) + " ft");
        }
    }

    /**
     * Refuses a monster action's target beyond its reach or range (D246): a melee attack's reach, or its range when it
     * may be thrown; a ranged attack's long range, or its range without one; a touch's 5 ft. An action with an area,
     * a Self, Sight or Special one, or one whose data gives no distance isn't measured.
     */
    static void requireActionRange(EncounterParticipant monster, EncounterParticipant target, String actionName,
                                   Targeting targeting, int distance) {
        if (targeting == null || targeting.area() != null) {
            return;
        }
        Integer furthestRange = targeting.longRangeFeet() != null ? targeting.longRangeFeet() : targeting.rangeFeet();
        int furthest;
        String what;
        switch (targeting.rangeType()) {
            case REACH -> {
                int reach = targeting.reachFeet() != null ? targeting.reachFeet() : 0;
                furthest = Math.max(reach, furthestRange != null ? furthestRange : 0);
                what = furthestRange != null && furthestRange >= reach ? "range of " + rangeText(targeting)
                        : "reach of " + reach + " ft";
            }
            case DISTANCE -> {
                furthest = furthestRange != null ? furthestRange : 0;
                what = "range of " + rangeText(targeting);
            }
            case TOUCH -> {
                furthest = TOUCH_FEET;
                what = "touch, within " + TOUCH_FEET + " ft";
            }
            default -> {
                return;
            }
        }
        if (furthest > 0 && distance > furthest) {
            throw new ConflictException(target.getDisplayName() + " is " + distance + " ft from "
                    + monster.getDisplayName() + ", beyond " + actionName + "'s " + what);
        }
    }

    // "80/320 ft" or "60 ft"
    private static String rangeText(Targeting targeting) {
        return (targeting.rangeFeet() != null ? targeting.rangeFeet() : "")
                + (targeting.longRangeFeet() != null ? (targeting.rangeFeet() != null ? "/" : "")
                        + targeting.longRangeFeet() : "") + " ft";
    }

    /**
     * Whether a ranged attack at this distance is at long range, beyond the weapon's normal range, which gives it
     * disadvantage (PHB p.147).
     */
    static boolean longRange(Targeting targeting, int distance) {
        return targeting != null && targeting.rangeFeet() != null && distance > targeting.rangeFeet();
    }

    /**
     * Whether a monster's attack with this targeting is a ranged attack at this distance (D246): one whose action reaches
     * by distance, as a longbow's or a ranged spell attack's, or a melee attack thrown at a creature beyond its reach,
     * as a spear's beyond 5 feet (PHB p.147, p.195). A melee attack within its reach, 5 feet when the data gives none,
     * is a melee one.
     */
    static boolean rangedAction(Targeting targeting, int distance) {
        if (targeting == null) {
            return false;
        }
        return switch (targeting.rangeType()) {
            case DISTANCE -> true;
            case REACH -> targeting.rangeFeet() != null
                    && distance > (targeting.reachFeet() != null ? targeting.reachFeet() : CLOSE_COMBAT_FEET);
            default -> false;
        };
    }

    /**
     * The disadvantages where a monster and its target stand give its ranged attack (D246), as a character's weapon gets
     * them: beyond the action's normal range (PHB p.147), and next to a hostile creature that isn't incapacitated (PHB
     * p.195). Monsters have no Crossbow Expert. A melee attack, or one whose tokens aren't both on the map, gets
     * neither.
     */
    static List<AttackRules.Source> actionSources(MapPositions.Board board, Encounter encounter,
                                                  EncounterParticipant monster, EncounterParticipant target,
                                                  Targeting targeting) {
        OptionalInt distance = board.rangeFeet(monster.getId(), target.getId());
        if (distance.isEmpty() || !rangedAction(targeting, distance.getAsInt())) {
            return List.of();
        }
        List<AttackRules.Source> sources = new ArrayList<>();
        if (longRange(targeting, distance.getAsInt())) {
            sources.add(new AttackRules.Source(RollMode.DISADVANTAGE, LONG_RANGE));
        }
        if (hostileWithinFive(board, encounter, monster)) {
            sources.add(new AttackRules.Source(RollMode.DISADVANTAGE, CLOSE_COMBAT));
        }
        return sources;
    }

    /**
     * Whether a hostile creature that isn't incapacitated stands within 5 feet of the attacker, which gives its ranged
     * attacks disadvantage (PHB p.195, "Ranged Attacks in Close Combat"). Hostile is another side than the attacker's
     * ({@link CreatureStats#allegiance}); whether it can see the attacker isn't known, so the DM overrides by hand. A
     * creature hidden from players isn't counted, so the roll gives none away (D245), nor is a dead, banished or
     * dismissed one, or one off the map.
     */
    static boolean hostileWithinFive(MapPositions.Board board, Encounter encounter, EncounterParticipant attacker) {
        String side = CreatureStats.allegiance(attacker);
        for (EncounterParticipant other : encounter.getParticipants()) {
            if (other == null || other.getId().equals(attacker.getId()) || EncounterTurns.dismissed(other)
                    || Boolean.FALSE.equals(other.getIsVisibleToPlayers())
                    || other.getLifeState() == LifeState.DEAD || CombatAccess.banished(other)
                    || side.equals(CreatureStats.allegiance(other))
                    || ActionEconomy.incapacitated(CreatureStats.conditionNames(other))) {
                continue;
            }
            OptionalInt feet = board.rangeFeet(attacker.getId(), other.getId());
            if (feet.isPresent() && feet.getAsInt() <= CLOSE_COMBAT_FEET) {
                return true;
            }
        }
        return false;
    }

    // A 409 when both tokens are on the map and the target is farther than feet from the actor
    private static void requireWithin(MapPositions.Board board, EncounterParticipant actor,
                                      EncounterParticipant target, int feet, String why) {
        OptionalInt distance = board.rangeFeet(actor.getId(), target.getId());
        if (distance.isPresent() && distance.getAsInt() > feet) {
            throw new ConflictException(target.getDisplayName() + " is " + distance.getAsInt() + " ft from "
                    + actor.getDisplayName() + ", " + why);
        }
    }
}
