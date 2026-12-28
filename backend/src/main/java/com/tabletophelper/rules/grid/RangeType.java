package com.tabletophelper.rules.grid;

/**
 * How far a spell, attack or monster action reaches (PHB p.202-203, p.195, D246).
 * <ul>
 *   <li>DISTANCE: a range in feet, a spell's ("150 feet") or a ranged attack's normal range, with a long range for
 *       weapons;</li>
 *   <li>REACH: a melee attack, within the attacker's reach; a thrown weapon or a melee-or-ranged attack also has a
 *       range;</li>
 *   <li>SELF: the caster, alone or as the origin of an area;</li>
 *   <li>TOUCH: a creature the caster touches, within 5 feet;</li>
 *   <li>SIGHT, UNLIMITED and SPECIAL: anything the caster can see, any distance, or what the spell says.</li>
 * </ul>
 */
public enum RangeType {
    DISTANCE,
    REACH,
    SELF,
    TOUCH,
    SIGHT,
    UNLIMITED,
    SPECIAL
}
