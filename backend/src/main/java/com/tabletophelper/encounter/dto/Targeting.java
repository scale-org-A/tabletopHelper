package com.tabletophelper.encounter.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.RangeType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * What a spell, weapon attack or monster action can reach and whom it may target, for the Battle Map's range display
 * and tap-to-target (D246). Distances are in feet; a range in miles is given in feet (5,280 to the mile).
 *
 * @param rangeType     how it reaches: a distance, a melee reach, Self, Touch, Sight, Unlimited or Special
 * @param rangeFeet     the range, a ranged attack's normal range; null when it has none, as a melee-only attack, Self,
 *                      Touch, Sight, Unlimited or Special
 * @param longRangeFeet a ranged or thrown attack's long range, attacked at with disadvantage (PHB p.195); null otherwise
 * @param reachFeet     a melee attack's reach, 5 feet or 10 for a reach weapon (PHB p.147); null for none
 * @param area          its area of effect, with its origin; null for none
 * @param targetTypes   the creature types it can target alone, as Hold Person's humanoid (PHB p.251); empty for any
 * @param noEffectOn    the creature types it has no effect on, as Hold Monster's undead (PHB p.251); empty for none
 * @param affectsOnly   the creature types its area alone affects, as Calm Emotions' humanoids (PHB p.221): others in
 *                      it are unaffected, never refused; empty for any
 * @param areaOnCast    false when the cast isn't aimed with this area's single template: the area belongs to a later
 *                      use, as Dragon's Breath's exhalation (XGE p.154), or the cast places several areas, as Meteor
 *                      Swarm's four spheres (PHB p.259); null means true
 * @param spellAttack   MELEE or RANGED for a spell that makes a spell attack, so a ranged one made next to a hostile
 *                      creature is shown with disadvantage (PHB p.195), as a weapon's is; null for any other
 * @param areaTargets   which creatures in its area the cast affects: null for every one covered, as Fireball's; CHOSEN
 *                      for those its caster chooses there, as Destructive Wave's (PHB p.231), its foes ticked first;
 *                      NONE when the cast itself affects nobody, as Guardian of Faith's (PHB p.246), Spike
 *                      Growth's (PHB p.277) or Cloud of Daggers' (PHB p.222), its area acting only on a creature that
 *                      enters it or starts or ends its turn there, and given too for such a spell without an area, as
 *                      Flaming Sphere (PHB p.242); ALLIES for an area cast for its caster's side, as Mass Cure Wounds'
 *                      (PHB p.258), its friendly creatures ticked first
 */
public record Targeting(
        @Schema(requiredMode = REQUIRED) RangeType rangeType,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer rangeFeet,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer longRangeFeet,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer reachFeet,
        @JsonInclude(JsonInclude.Include.NON_NULL) Area area,
        @Schema(requiredMode = REQUIRED) List<String> targetTypes,
        @Schema(requiredMode = REQUIRED) List<String> noEffectOn,
        @Schema(requiredMode = REQUIRED) List<String> affectsOnly,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean areaOnCast,
        @JsonInclude(JsonInclude.Include.NON_NULL) String spellAttack,
        @JsonInclude(JsonInclude.Include.NON_NULL) String areaTargets
) {

    public Targeting {
        targetTypes = targetTypes != null ? List.copyOf(targetTypes) : List.of();
        noEffectOn = noEffectOn != null ? List.copyOf(noEffectOn) : List.of();
        affectsOnly = affectsOnly != null ? List.copyOf(affectsOnly) : List.of();
    }

    /** Reach and range alone, with no area and no creature-type limit. */
    public static Targeting of(RangeType rangeType, Integer rangeFeet, Integer longRangeFeet, Integer reachFeet) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, null, List.of(), List.of(), List.of(),
                null, null, null);
    }

    /** The same reach and range with an area of effect. */
    public Targeting withArea(Area newArea) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, newArea, targetTypes, noEffectOn,
                affectsOnly, areaOnCast, spellAttack, areaTargets);
    }

    /** The same reach, range and area with these creature-type limits. */
    public Targeting withTypes(List<String> onlyTypes, List<String> unaffectedTypes) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, area, onlyTypes, unaffectedTypes,
                affectsOnly, areaOnCast, spellAttack, areaTargets);
    }

    /** The same with the creature types its area alone affects (D246). */
    public Targeting withAffectsOnly(List<String> types) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, area, targetTypes, noEffectOn, types,
                areaOnCast, spellAttack, areaTargets);
    }

    /** The same with whether the cast is aimed with its area's one template (D246); null for true. */
    public Targeting withAreaOnCast(Boolean onCast) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, area, targetTypes, noEffectOn,
                affectsOnly, onCast, spellAttack, areaTargets);
    }

    /** The same with the spell attack it makes, MELEE or RANGED; null for none. */
    public Targeting withSpellAttack(String attack) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, area, targetTypes, noEffectOn,
                affectsOnly, areaOnCast, attack, areaTargets);
    }

    /** The same reaching this far, as a feature that extends a spell's range has it (D246). */
    public Targeting withRange(RangeType type, Integer feet) {
        return new Targeting(type, feet, longRangeFeet, reachFeet, area, targetTypes, noEffectOn, affectsOnly,
                areaOnCast, spellAttack, areaTargets);
    }

    /** The same with which creatures in its area the cast affects (D246); null for every one covered. */
    public Targeting withAreaTargets(String targets) {
        return new Targeting(rangeType, rangeFeet, longRangeFeet, reachFeet, area, targetTypes, noEffectOn,
                affectsOnly, areaOnCast, spellAttack, targets);
    }

    /** Whether the cast or action is aimed with its area's one template: it has an area, and areaOnCast isn't false. */
    public boolean placesArea() {
        return area != null && !Boolean.FALSE.equals(areaOnCast);
    }
}
