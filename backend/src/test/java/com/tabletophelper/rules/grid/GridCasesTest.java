package com.tabletophelper.rules.grid;

import com.tabletophelper.rules.grid.Footprints.Cell;
import com.tabletophelper.shared.JacksonDefaults;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The shared Battle Map grid cases (D246): the frontend's grid.cases.test.ts runs the same file, so the two grid
 * modules must agree on every distance, range, footprint, covered cell, Self origin and space round a point.
 */
class GridCasesTest {

    private static final JsonNode CASES = read();

    private static JsonNode read() {
        try (InputStream in = GridCasesTest.class.getResourceAsStream("/grid-cases.json")) {
            return JacksonDefaults.mapper().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("grid-cases.json can't be read", e);
        }
    }

    private static Stream<Arguments> cases(String kind) {
        List<Arguments> arguments = new ArrayList<>();
        int i = 0;
        for (JsonNode c : CASES.path(kind)) {
            String name = c.has("name") ? c.path("name").asString() : kind + " " + i + ": " + c.toString();
            arguments.add(Arguments.of(name, c));
            i++;
        }
        return arguments.stream();
    }

    static Stream<Arguments> distance() {
        return cases("distance");
    }

    static Stream<Arguments> range() {
        return cases("range");
    }

    static Stream<Arguments> footprints() {
        return cases("footprints");
    }

    static Stream<Arguments> coverage() {
        return cases("coverage");
    }

    static Stream<Arguments> emanation() {
        return cases("emanation");
    }

    static Stream<Arguments> selfOrigin() {
        return cases("selfOrigin");
    }

    static Stream<Arguments> pointRange() {
        return cases("pointRange");
    }

    static Stream<Arguments> selfPlacement() {
        return cases("selfPlacement");
    }

    static Stream<Arguments> around() {
        return cases("around");
    }

    @Test
    @DisplayName("The file has cases of every kind")
    void everyKind() {
        for (String kind : List.of("distance", "range", "footprints", "coverage", "emanation", "selfOrigin",
                "pointRange", "selfPlacement", "around")) {
            assertThat(CASES.path(kind).size()).as(kind).isPositive();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void distance(String name, JsonNode c) {
        int feet = GridDistance.cellDistanceFeet(grid(c), diagonal(c), cell(c.path("a")), cell(c.path("b")));

        assertThat(feet).isEqualTo(c.path("feet").asInt());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void range(String name, JsonNode c) {
        int feet = GridDistance.rangeFeet(grid(c), diagonal(c), placed(c.path("a")), placed(c.path("b")));

        assertThat(feet).isEqualTo(c.path("feet").asInt());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void footprints(String name, JsonNode c) {
        Cell anchor = cell(c.path("cell"));
        List<Cell> cells = new ArrayList<>(Footprints.cells(grid(c), size(c), anchor.x(), anchor.y()));
        cells.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x));

        assertThat(cells).isEqualTo(cells(c.path("cells")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void coverage(String name, JsonNode c) {
        JsonNode width = c.path("widthFeet");
        AreaCoverage.Template template = new AreaCoverage.Template(AreaShape.valueOf(c.path("shape").asString()),
                c.path("sizeFeet").asDouble(), width.isNull() ? null : width.asDouble(), point(c.path("origin")),
                radians(c.path("directionDegrees").asDouble()));

        List<Cell> covered = AreaCoverage.coveredCells(grid(c), CoverageRule.valueOf(c.path("coverage").asString()),
                template, c.path("width").asInt(), c.path("height").asInt());

        assertThat(covered).isEqualTo(cells(c.path("cells")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void emanation(String name, JsonNode c) {
        List<Cell> cells = AreaCoverage.emanationCells(grid(c), diagonal(c),
                new GridDistance.Placed(size(c), cell(c.path("cell"))), c.path("radiusFeet").asInt(),
                c.path("width").asInt(), c.path("height").asInt());

        assertThat(cells).isEqualTo(cells(c.path("cells")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void selfOrigin(String name, JsonNode c) {
        AreaCoverage.Point point = AreaCoverage.selfOrigin(grid(c), new GridDistance.Placed(size(c),
                cell(c.path("cell"))), radians(c.path("directionDegrees").asDouble()));

        assertThat(point.x()).isCloseTo(c.path("point").path(0).asDouble(), within(1e-9));
        assertThat(point.y()).isCloseTo(c.path("point").path(1).asDouble(), within(1e-9));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void pointRange(String name, JsonNode c) {
        AreaCoverage.Point point = point(c.path("point"));

        assertThat(AreaCoverage.cellsAtPoint(grid(c), point)).isEqualTo(cells(c.path("cells")));
        assertThat(AreaCoverage.pointRangeFeet(grid(c), diagonal(c), new GridDistance.Placed(size(c),
                cell(c.path("cell"))), point)).isEqualTo(c.path("feet").asInt());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void selfPlacement(String name, JsonNode c) {
        GridDistance.Placed caster = new GridDistance.Placed(size(c), cell(c.path("cell")));
        JsonNode width = c.path("widthFeet");
        JsonNode chosen = c.path("chosen");
        AreaCoverage.Template template = new AreaCoverage.Template(AreaShape.valueOf(c.path("shape").asString()),
                c.path("sizeFeet").asDouble(), width.isNull() ? null : width.asDouble(),
                chosen.isNull() ? new AreaCoverage.Point(0, 0) : point(chosen),
                radians(c.path("directionDegrees").asDouble()));

        List<AreaCoverage.Point> origins = AreaCoverage.selfOrigins(grid(c), caster, template);
        AreaCoverage.Point origin = chosen.isNull() ? AreaCoverage.defaultSelfOrigin(grid(c), caster, template)
                : AreaCoverage.placeSelf(grid(c), caster, template);
        List<Cell> covered = AreaCoverage.coveredCells(grid(c), CoverageRule.valueOf(c.path("coverage").asString()),
                template.at(origin), c.path("width").asInt(), c.path("height").asInt());

        assertThat(origins).hasSize(c.path("origins").size());
        for (int i = 0; i < origins.size(); i++) {
            assertClose(origins.get(i), c.path("origins").path(i));
        }
        if (!chosen.isNull()) {
            assertThat(AreaCoverage.selfOriginAllowed(grid(c), caster, template))
                    .isEqualTo(c.path("allowed").asBoolean());
        }
        assertClose(origin, c.path("origin"));
        assertThat(covered).isEqualTo(cells(c.path("cells")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void around(String name, JsonNode c) {
        List<Cell> space = AreaCoverage.spaceAround(grid(c), size(c), point(c.path("point")));

        assertThat(space).isEqualTo(cells(c.path("space")));
        assertThat(AreaCoverage.aroundCells(grid(c), diagonal(c), space, c.path("radiusFeet").asInt(),
                c.path("width").asInt(), c.path("height").asInt())).isEqualTo(cells(c.path("cells")));
    }

    private static void assertClose(AreaCoverage.Point point, JsonNode pair) {
        assertThat(point.x()).isCloseTo(pair.path(0).asDouble(), within(1e-9));
        assertThat(point.y()).isCloseTo(pair.path(1).asDouble(), within(1e-9));
    }

    // As the frontend turns degrees into radians, so both sides start from the same double
    private static double radians(double degrees) {
        return degrees * Math.PI / 180;
    }

    private static GridType grid(JsonNode c) {
        return GridType.valueOf(c.path("grid").asString());
    }

    private static DiagonalRule diagonal(JsonNode c) {
        return DiagonalRule.valueOf(c.path("diagonal").asString());
    }

    private static CreatureSize size(JsonNode c) {
        return CreatureSize.valueOf(c.path("size").asString());
    }

    private static GridDistance.Placed placed(JsonNode creature) {
        return new GridDistance.Placed(size(creature), cell(creature.path("cell")));
    }

    private static Cell cell(JsonNode pair) {
        return new Cell(pair.path(0).asInt(), pair.path(1).asInt());
    }

    private static AreaCoverage.Point point(JsonNode pair) {
        return new AreaCoverage.Point(pair.path(0).asDouble(), pair.path(1).asDouble());
    }

    private static List<Cell> cells(JsonNode pairs) {
        List<Cell> cells = new ArrayList<>();
        for (JsonNode pair : pairs) {
            cells.add(cell(pair));
        }
        return cells;
    }
}
