package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.EncounterParticipant;
import com.tabletophelper.encounter.dto.Targeting;
import com.tabletophelper.encounter.state.AreaPlacement;
import com.tabletophelper.rules.grid.Area;
import com.tabletophelper.rules.grid.AreaCoverage;
import com.tabletophelper.rules.grid.AreaOrigin;
import com.tabletophelper.rules.grid.AreaShape;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import com.tabletophelper.shared.ConflictException;
import com.tabletophelper.shared.ValidationException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The server's own check of a player's Area Template on a Battle Map (D246). The browser highlights the creatures a
 * placed template covers and sends them as targets with its placement; the server works out the cells the area covers
 * again, from the spell's or action's own shape and size and the map's Coverage Rule, and refuses a target outside
 * them, or a point of origin beyond the range, with a 409 before anything is charged. Only the placement's point and
 * direction are the client's. The DM is never refused, a token off the map is never measured, a creature in the area
 * that isn't a target is never a reason to refuse, and neither is a type the area doesn't affect (Calm Emotions'
 * non-humanoids are unaffected, not refused).
 * <p>
 * Where an area starts (PHB p.204): a Self sphere or cylinder surrounds its caster ({@link AreaCoverage#emanationCells},
 * counted as range is), a Self cone, cube or line starts where the placement puts it on the edge of its caster's space,
 * extending away from it ({@link AreaCoverage#selfOriginAllowed}; a player's elsewhere is a 409), and an area on a
 * point starts where the placement puts it, within the range.
 */
final class AreaChecks {

    private AreaChecks() {
    }

    /**
     * Refuses a placement sent with a spell or action that has no area to place (D246): none at all, or one its cast
     * isn't aimed with (areaOnCast false, as Dragon's Breath's), and a placement whose numbers aren't usable. For a
     * player's request only; the DM's placement is ignored.
     *
     * @throws ValidationException for such a placement
     */
    static void requirePlaceable(String name, Targeting targeting, AreaPlacement placement) {
        if (placement == null) {
            return;
        }
        if (targeting == null || !targeting.placesArea()) {
            throw new ValidationException(name + " has no area to place");
        }
        placement.requireValid();
    }

    /**
     * Refuses a player's target outside the area placed for the spell or action, or an area placed on a point beyond
     * its range (D246). Nothing is checked for a spell or action not aimed with one area, or for a Self area whose
     * caster isn't on the map. A placement is needed for an area on a point, or a Self cone, cube or line, once a
     * target is on the map.
     *
     * @param actor     the caster or the acting creature
     * @param name      the spell's or action's name, as the refusal names it
     * @param targeting the spell's or action's own targeting, whose area's shape, size and origin are used
     * @param placement where the player put the template; null for none
     * @param targets   the request's targets; those off the map aren't measured
     * @throws ConflictException for a target outside the area, an origin out of range, a Self cone's, cube's or
     *                           line's origin off its caster's edge or covering its space, or a placement missing
     */
    static void requireAreaHits(MapPositions.Board board, EncounterParticipant actor, String name, Targeting targeting,
                                AreaPlacement placement, List<EncounterParticipant> targets) {
        if (targeting == null || !targeting.placesArea()) {
            return;
        }
        Area area = targeting.area();
        GridDistance.Placed actorPlaced = board.token(actor.getId());
        if (area.origin() == AreaOrigin.SELF && actorPlaced == null) {
            return;
        }
        if (needsPlacement(area) && placement == null) {
            if (targets.stream().anyMatch(target -> board.isPlaced(target.getId()))) {
                throw new ConflictException("Place " + name + "'s area on the Battle Map first");
            }
            return;
        }
        if (placement != null) {
            placement.requireValid();
        }
        if (area.origin() == AreaOrigin.POINT && actorPlaced != null) {
            requireOriginInRange(board, actor, name, targeting, actorPlaced, placement);
        }
        if (area.origin() == AreaOrigin.SELF && needsPlacement(area)
                && !AreaCoverage.selfOriginAllowed(board.grid(), actorPlaced, template(area, placement))) {
            throw new ConflictException(name + "'s area must start at the edge of " + actor.getDisplayName()
                    + "'s space and extend away from it");
        }
        Set<Footprints.Cell> covered = coveredCells(board, actorPlaced, area, placement).orElseThrow();
        for (EncounterParticipant target : targets) {
            GridDistance.Placed placed = board.token(target.getId());
            if (placed == null) {
                continue;
            }
            boolean inside = Footprints.cells(board.grid(), placed.size(), placed.cell().x(), placed.cell().y())
                    .stream().anyMatch(covered::contains);
            if (!inside) {
                throw new ConflictException(target.getDisplayName() + " is outside " + name + "'s area");
            }
        }
    }

    /**
     * The cells an area covers on the board, from where it starts (D246): a Self sphere or cylinder the cells within
     * its radius of the actor's space; a Self cone, cube or line from the point on the actor's edge the placement chose,
     * or the default one for its direction when that point isn't allowed (the actor has moved since, or the DM's
     * placement chose none: {@link AreaCoverage#placeSelf}); a sphere or cylinder round an object, as Guardian of
     * Faith's, the cells within its radius of the object's space at the placement's point; any other area on a point
     * from the placement's point. Empty when it can't be worked out: a Self area whose actor isn't on the map, or an
     * area that needs a placement without one.
     *
     * @param actorPlaced the caster's or acting creature's token; null when it isn't on the map
     * @param area        the spell's or action's own area
     * @param placement   where the template was put; null for none
     */
    static Optional<Set<Footprints.Cell>> coveredCells(MapPositions.Board board, GridDistance.Placed actorPlaced,
                                                       Area area, AreaPlacement placement) {
        boolean round = area.shape() == AreaShape.SPHERE || area.shape() == AreaShape.CYLINDER;
        if (area.origin() == AreaOrigin.SELF && actorPlaced == null || needsPlacement(area) && placement == null) {
            return Optional.empty();
        }
        if (area.origin() == AreaOrigin.SELF && round) {
            return Optional.of(new HashSet<>(AreaCoverage.emanationCells(board.grid(), board.diagonalRule(),
                    actorPlaced, area.sizeFeet(), board.widthCells(), board.heightCells())));
        }
        if (area.around() != null) {
            return Optional.of(new HashSet<>(AreaCoverage.aroundCells(board.grid(), board.diagonalRule(),
                    AreaCoverage.spaceAround(board.grid(), area.around(),
                            new AreaCoverage.Point(placement.x(), placement.y())),
                    area.sizeFeet(), board.widthCells(), board.heightCells())));
        }
        AreaCoverage.Template template = template(area, placement);
        if (area.origin() == AreaOrigin.SELF) {
            template = template.at(AreaCoverage.placeSelf(board.grid(), actorPlaced, template));
        }
        return Optional.of(new HashSet<>(AreaCoverage.coveredCells(board.grid(), board.coverageRule(), template,
                board.widthCells(), board.heightCells())));
    }

    // The area's template at the placement's point and direction
    private static AreaCoverage.Template template(Area area, AreaPlacement placement) {
        return new AreaCoverage.Template(area.shape(), area.sizeFeet(),
                area.widthFeet() != null ? Double.valueOf(area.widthFeet()) : null,
                new AreaCoverage.Point(placement.x(), placement.y()), placement.radians());
    }

    // An area on a point, or a Self cone, cube or line, which has a direction; a Self sphere or cylinder needs neither
    private static boolean needsPlacement(Area area) {
        return area.origin() == AreaOrigin.POINT
                || area.shape() != AreaShape.SPHERE && area.shape() != AreaShape.CYLINDER;
    }

    /*
     * An area's point of origin is within range of its caster (PHB p.204): a distance's range, or a touch's 5 ft,
     * counted to the nearest cell holding the point. Sight, Unlimited, Special and Self ranges aren't measured.
     */
    private static void requireOriginInRange(MapPositions.Board board, EncounterParticipant actor, String name,
                                             Targeting targeting, GridDistance.Placed actorPlaced,
                                             AreaPlacement placement) {
        Integer range = switch (targeting.rangeType()) {
            case DISTANCE -> targeting.rangeFeet();
            case TOUCH -> RangeChecks.TOUCH_FEET;
            default -> null;
        };
        if (range == null) {
            return;
        }
        // A cube centred on its point is measured to its middle, the point the text names ("centered on a point you
        // choose within range", Cloud of Daggers, PHB p.222); any other area to its point of origin
        Area area = targeting.area();
        int feet = AreaCoverage.pointRangeFeet(board.grid(), board.diagonalRule(), actorPlaced,
                area.middle(placement.x(), placement.y(), placement.direction()));
        if (feet > range) {
            String measured = area.centredOnPoint() ? "'s centre is " : "'s point of origin is ";
            throw new ConflictException(name + measured + feet + " ft from " + actor.getDisplayName()
                    + ", beyond its range of " + range + " ft");
        }
    }
}
