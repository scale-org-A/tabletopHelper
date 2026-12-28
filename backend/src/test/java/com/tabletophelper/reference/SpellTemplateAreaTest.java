package com.tabletophelper.reference;

import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** A template's area as the Battle Map reads it (D246), and an area that makes the template unreadable. */
class SpellTemplateAreaTest {

    @Test
    @DisplayName("A cylinder's radius and height, as Flame Strike's 10-foot radius and 40 feet high (PHB p.242)")
    void cylinder() {
        SpellTemplate template = SpellTemplate.parse("""
                {"area": {"shape": "CYLINDER", "origin": "POINT", "sizeFeet": 10, "heightFeet": 40}}""");

        assertNull(template.unreadable());
        assertEquals(new Area(AreaShape.CYLINDER, AreaOrigin.POINT, 10, null, 40), template.area());
    }

    @Test
    @DisplayName("A line's width as given, as Gust of Wind's 10 feet (PHB p.248), and 5 feet when it gives none")
    void lineWidth() {
        assertEquals(new Area(AreaShape.LINE, AreaOrigin.SELF, 60, 10, null), SpellTemplate.parse("""
                {"area": {"shape": "LINE", "origin": "SELF", "sizeFeet": 60, "widthFeet": 10}}""").area());
        assertEquals(new Area(AreaShape.LINE, AreaOrigin.SELF, 100, 5, null), SpellTemplate.parse("""
                {"area": {"shape": "LINE", "origin": "SELF", "sizeFeet": 100}}""").area());
    }

    @Test
    @DisplayName("A cone from its caster and a cylinder with no height given, as Spike Growth's circle (PHB p.277)")
    void coneAndCircle() {
        assertEquals(Area.of(AreaShape.CONE, AreaOrigin.SELF, 15), SpellTemplate.parse("""
                {"area": {"shape": "CONE", "origin": "SELF", "sizeFeet": 15}}""").area());
        Area circle = SpellTemplate.parse("""
                {"area": {"shape": "CYLINDER", "origin": "POINT", "sizeFeet": 20}}""").area();
        assertEquals(20, circle.sizeFeet());
        assertNull(circle.heightFeet());
    }

    @Test
    @DisplayName("No area, or a null one, is null and leaves the template readable")
    void none() {
        assertNull(SpellTemplate.parse("{\"aoeShape\": \"wall\", \"aoeSize\": 60}").area());
        SpellTemplate nullArea = SpellTemplate.parse("{\"area\": null}");
        assertNull(nullArea.unreadable());
        assertNull(nullArea.area());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"shape\": \"WALL\", \"origin\": \"POINT\", \"sizeFeet\": 60}",
            "{\"shape\": \"sphere\", \"origin\": \"POINT\", \"sizeFeet\": 20}",
            "{\"origin\": \"POINT\", \"sizeFeet\": 20}",
            "{\"shape\": \"SPHERE\", \"origin\": \"TARGET\", \"sizeFeet\": 20}",
            "{\"shape\": \"SPHERE\", \"sizeFeet\": 20}",
            "{\"shape\": \"SPHERE\", \"origin\": \"POINT\"}",
            "{\"shape\": \"SPHERE\", \"origin\": \"POINT\", \"sizeFeet\": 0}",
            "{\"shape\": \"SPHERE\", \"origin\": \"POINT\", \"sizeFeet\": -5}",
            "{\"shape\": \"SPHERE\", \"origin\": \"POINT\", \"sizeFeet\": \"20\"}",
            "{\"shape\": \"SPHERE\", \"origin\": \"POINT\", \"sizeFeet\": 7.5}",
            "{\"shape\": \"LINE\", \"origin\": \"SELF\", \"sizeFeet\": 30, \"widthFeet\": 0}",
            "{\"shape\": \"CYLINDER\", \"origin\": \"POINT\", \"sizeFeet\": 20, \"heightFeet\": \"tall\"}",
            "\"SPHERE\"",
            "[20]"})
    @DisplayName("An unknown shape or origin, a missing one, or a size that isn't a whole number of feet above 0 makes "
            + "the template unreadable")
    void unreadable(String area) {
        SpellTemplate template = SpellTemplate.parse("{\"spellLevel\": 3, \"area\": " + area + "}");

        assertNotNull(template.unreadable(), area);
        assertNull(template.spellLevel());
    }
}
