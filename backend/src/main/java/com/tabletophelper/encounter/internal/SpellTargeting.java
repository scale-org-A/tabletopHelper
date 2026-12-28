package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.reference.SpellTemplate;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.RangeType;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A spell's {@link Targeting} for the Battle Map (D246): its range read from the spells table's wording, which
 * SpellLoader writes from 5etools' numbers ("60 feet", "1 mile", "Self (15-foot cone)", "Touch", "Sight", "Unlimited",
 * "Special"), with its template's area and creature-type limits.
 */
final class SpellTargeting {

    static final int FEET_PER_MILE = 5280;

    private static final Pattern DISTANCE = Pattern.compile("(\\d+) (foot|feet|mile|miles)");

    private static final Pattern SELF_RADIUS = Pattern.compile("Self \\((\\d+)-foot radius\\)");

    private SpellTargeting() {
    }

    /**
     * The spell's targeting: its range from the spells table's wording, the template's area, its targetTypes,
     * noEffectOn and affectsOnly, areaOnCast when its cast isn't aimed with its area, and which creatures in its area the cast affects; null when the range is missing or reads as none of the PHB's.
     *
     * @param rangeText the spells table's range, as "150 feet" or "Self (60-foot cone)"
     * @param template  its effect template, or null for none
     */
    static Targeting of(String rangeText, SpellTemplate template) {
        Targeting range = range(rangeText);
        if (range == null) {
            return null;
        }
        if (template == null || template.unreadable() != null) {
            return range;
        }
        Area area = template.area();
        // A radius around the caster that isn't an area is how far its target may be, as Green-Flame Blade's "creature
        // within the spell's range" (TCE p.107) or Lightning Lure's 15 feet (TCE p.107, D246)
        if (area == null && range.rangeType() == RangeType.SELF) {
            Matcher radius = SELF_RADIUS.matcher(rangeText.trim());
            if (radius.matches()) {
                range = Targeting.of(RangeType.DISTANCE, Integer.parseInt(radius.group(1)), null, null);
            }
        }
        // A cast that affects nobody says so with or without an area, as Flaming Sphere's sphere appearing in an
        // unoccupied space (PHB p.242), so the cast screen asks for no targets (D246)
        return range.withArea(area).withTypes(template.targetTypes(), template.noEffectOn())
                .withAffectsOnly(template.affectsOnly())
                .withAreaOnCast(template.areaOnCast() ? null : Boolean.FALSE)
                .withAreaTargets(area != null ? template.areaTargetsOnCast()
                        : template.castResolves() ? null : SpellTemplate.AREA_TARGETS_NONE);
    }

    /**
     * The range alone. "Self (15-foot cone)" is Self: the area's own size is the template's, which a data test checks
     * against this wording. A distance in miles is given in feet.
     */
    static Targeting range(String rangeText) {
        if (rangeText == null || rangeText.isBlank()) {
            return null;
        }
        String text = rangeText.trim();
        if (text.startsWith("Self")) {
            return Targeting.of(RangeType.SELF, null, null, null);
        }
        switch (text) {
            case "Touch":
                return Targeting.of(RangeType.TOUCH, null, null, null);
            case "Sight":
                return Targeting.of(RangeType.SIGHT, null, null, null);
            case "Unlimited":
                return Targeting.of(RangeType.UNLIMITED, null, null, null);
            case "Special":
            case "special":
                return Targeting.of(RangeType.SPECIAL, null, null, null);
            default:
                break;
        }
        Matcher distance = DISTANCE.matcher(text);
        if (!distance.matches()) {
            return null;
        }
        int amount = Integer.parseInt(distance.group(1));
        int feet = distance.group(2).startsWith("mile") ? amount * FEET_PER_MILE : amount;
        return Targeting.of(RangeType.DISTANCE, feet, null, null);
    }
}
