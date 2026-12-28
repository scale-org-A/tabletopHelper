package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.rules.Dice;
import com.tabletophelper.rules.combat.WeaponRules;
import com.tabletophelper.rules.grid.RangeType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** A weapon's reach and range for the Battle Map (PHB p.147, p.195, D246). */
class WeaponTargetingTest {

    private static WeaponRules.Weapon weapon(boolean ranged, boolean reach, WeaponRules.Range range) {
        return new WeaponRules.Weapon("Test", WeaponRules.Category.MARTIAL, ranged, false, false, false,
                new Dice(1, 8, 0), "piercing", false, reach, null, range);
    }

    @ParameterizedTest(name = "\"{0}\" is {1}/{2}")
    @CsvSource({"80/320, 80, 320", "20/60, 20, 60", "150/600, 150, 600", "25/100 ft., 25, 100", "5/15, 5, 15"})
    @DisplayName("5etools' range reads as normal and long range")
    void parses(String text, int normal, int longRange) {
        assertThat(WeaponRules.Range.parse(text)).contains(new WeaponRules.Range(normal, longRange));
    }

    @ParameterizedTest(name = "\"{0}\" is no range")
    @ValueSource(strings = {"", "80", "320/80", "0/10", "reach"})
    @DisplayName("Anything else is no range")
    void refuses(String text) {
        assertThat(WeaponRules.Range.parse(text)).isEmpty();
    }

    @Test
    @DisplayName("A longbow shoots 150 feet, or 600 with disadvantage")
    void longbow() {
        Targeting targeting = AttackService.targeting(weapon(true, false, new WeaponRules.Range(150, 600)));

        assertThat(targeting).isEqualTo(Targeting.of(RangeType.DISTANCE, 150, 600, null));
    }

    @Test
    @DisplayName("A longsword reaches 5 feet, a glaive 10")
    void melee() {
        assertThat(AttackService.targeting(weapon(false, false, null)))
                .isEqualTo(Targeting.of(RangeType.REACH, null, null, 5));
        assertThat(AttackService.targeting(weapon(false, true, null)))
                .isEqualTo(Targeting.of(RangeType.REACH, null, null, 10));
    }

    @Test
    @DisplayName("A thrown javelin reaches 5 feet in melee and is thrown 30, or 120 with disadvantage")
    void thrown() {
        Targeting targeting = AttackService.targeting(weapon(false, false, new WeaponRules.Range(30, 120)));

        assertThat(targeting).isEqualTo(Targeting.of(RangeType.REACH, 30, 120, 5));
    }

    @Test
    @DisplayName("An unarmed strike reaches 5 feet, and a Shadow Blade is thrown 20/60 (XGE p.164)")
    void unarmedAndShadowBlade() {
        assertThat(AttackService.targeting(WeaponRules.UNARMED_STRIKE))
                .isEqualTo(Targeting.of(RangeType.REACH, null, null, 5));
        assertThat(AttackService.targeting(ShadowBlade.weapon(3)))
                .isEqualTo(Targeting.of(RangeType.REACH, 20, 60, 5));
    }
}
