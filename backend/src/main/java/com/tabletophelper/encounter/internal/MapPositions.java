package com.tabletophelper.encounter.internal;

import com.tabletophelper.encounter.Encounter;
import com.tabletophelper.encounter.map.BattleMapRepository;
import com.tabletophelper.encounter.map.MapToken;
import com.tabletophelper.encounter.map.MapTokenRepository;
import com.tabletophelper.rules.grid.CoverageRule;
import com.tabletophelper.rules.grid.DiagonalRule;
import com.tabletophelper.rules.grid.Footprints;
import com.tabletophelper.rules.grid.GridDistance;
import com.tabletophelper.rules.grid.GridType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Where an encounter's participants stand on its Battle Map, for the server's own range checks and the attack rules
 * that depend on distance (D246). Read once per command, inside its transaction.
 */
@Component
@RequiredArgsConstructor
public class MapPositions {

    private final BattleMapRepository maps;
    private final MapTokenRepository tokens;

    /** The encounter's board, or empty when it has no Battle Map. */
    public Optional<Board> of(Encounter encounter) {
        return maps.findByEncounterId(encounter.getId()).map(map -> {
            Map<UUID, GridDistance.Placed> placed = new HashMap<>();
            for (MapToken token : tokens.findByMapId(map.getId())) {
                placed.put(token.getParticipantId(), new GridDistance.Placed(token.getSize(),
                        new Footprints.Cell(token.getCellX(), token.getCellY())));
            }
            return new Board(map.getGridType(), map.getDiagonalRule(), map.getCoverageRule(), map.getWidthCells(),
                    map.getHeightCells(), placed);
        });
    }

    /**
     * The encounter's board as {@link #of} reads it, read once per command (D246, phase 5): the rules that measure
     * between creatures inside one command, as Pack Tactics on each attack of a multiattack, a splash spell's burst or
     * a turning aura, share one reading kept with the transaction until it completes. Outside a transaction it is read
     * each time. A command that moves a token reads positions with {@link #of} instead, which is never cached.
     */
    public Optional<Board> cached(Encounter encounter) {
        if (encounter == null || encounter.getId() == null) {
            return Optional.empty();
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return of(encounter);
        }
        Key key = new Key(encounter.getId());
        @SuppressWarnings("unchecked")
        Optional<Board> found = (Optional<Board>) TransactionSynchronizationManager.getResource(key);
        if (found != null) {
            return found;
        }
        Optional<Board> board = of(encounter);
        TransactionSynchronizationManager.bindResource(key, board);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(key);
            }
        });
        return board;
    }

    // The transaction resource a board is kept under, one per encounter
    private record Key(UUID encounterId) {
    }

    /**
     * A Battle Map's grid, its Diagonal Rule, its Coverage Rule, its size in cells and its placed tokens by participant.
     * Distances are measured as the PHB counts range on a grid (p.192): from a square next to one creature to the
     * other's space, by the shortest route, with the map's Diagonal Rule; on hexes, hex steps × 5 ft. A Tiny creature
     * counts as its whole square. An Area Template covers the cells the Coverage Rule says (D246).
     */
    public record Board(GridType grid, DiagonalRule diagonalRule, CoverageRule coverageRule, int widthCells,
                        int heightCells, Map<UUID, GridDistance.Placed> placed) {

        public Board {
            placed = Map.copyOf(placed);
        }

        /** Whether the participant's token is on the map. */
        public boolean isPlaced(UUID participantId) {
            return participantId != null && placed.containsKey(participantId);
        }

        /** The participant's token, its size and anchor cell; null when it isn't on the map. */
        public GridDistance.Placed token(UUID participantId) {
            return participantId != null ? placed.get(participantId) : null;
        }

        /** The range in feet between two participants, or empty when either token isn't on the map. */
        public OptionalInt rangeFeet(UUID a, UUID b) {
            GridDistance.Placed first = a != null ? placed.get(a) : null;
            GridDistance.Placed second = b != null ? placed.get(b) : null;
            if (first == null || second == null) {
                return OptionalInt.empty();
            }
            return OptionalInt.of(GridDistance.rangeFeet(grid, diagonalRule, first, second));
        }

        /** Whether both participants' tokens are on the map, so the distance between them can be measured. */
        public boolean measurable(UUID a, UUID b) {
            return isPlaced(a) && isPlaced(b);
        }

        /**
         * Whether the two participants are within the distance of each other on the map, creature to creature (D246):
         * false when either isn't on it.
         */
        public boolean within(UUID a, UUID b, int feet) {
            OptionalInt range = rangeFeet(a, b);
            return range.isPresent() && range.getAsInt() <= feet;
        }
    }
}
