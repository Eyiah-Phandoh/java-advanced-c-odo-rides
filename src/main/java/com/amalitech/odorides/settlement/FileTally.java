package com.amalitech.odorides.settlement;

import com.amalitech.odorides.domain.PoolTrip;
import com.amalitech.odorides.domain.StandardTrip;
import com.amalitech.odorides.domain.Trip;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What one trip log contributes to the day: an immutable value handed from a worker thread
 * back to the job. The collections are copied into unmodifiable ones, so nothing that was
 * used to build it can change it afterwards.
 *
 * @param summary          the file's audit record
 * @param earningsByDriver pesewas earned per driver in this file
 * @param poolNotes        one settlement note per pool trip in this file
 * @param tripLines        the line each trip id was read from, used to detect a trip paid twice
 */
record FileTally(FileSummary summary, Map<String, Long> earningsByDriver, Set<String> poolNotes,
                 Map<String, Integer> tripLines) {

    FileTally {
        earningsByDriver = Map.copyOf(earningsByDriver);
        poolNotes = Set.copyOf(poolNotes);
        tripLines = Map.copyOf(tripLines);
    }

    /**
     * Builds a {@link FileTally} one trip at a time. It is not thread-safe and doesn't need to
     * be: each worker creates its own and never shares it.
     */
    static final class Accumulator {

        private final Map<String, Long> earningsByDriver = new HashMap<>();
        private final Set<String> poolNotes = new HashSet<>();
        private final Map<String, Integer> tripLines = new HashMap<>();
        private long trips;
        private long poolTrips;
        private long driverSubtotal;
        private long poolFaresPesewas;

        /**
         * Adds a trip read from {@code lineNumber}.
         *
         * @return the line this trip id was already read from, or {@code null} if it is new
         */
        Integer add(Trip trip, int lineNumber) {
            Integer earlierLine = tripLines.putIfAbsent(trip.tripId(), lineNumber);
            if (earlierLine != null) {
                return earlierLine;
            }
            long share = SettlementRules.driverShare(trip);
            earningsByDriver.merge(trip.driverId(), share, Math::addExact);
            // Kept separately from the per-driver map on purpose: the job checks that the two
            // add up to the same total (see Reconciliation).
            driverSubtotal = Math.addExact(driverSubtotal, share);
            trips++;
            // No default: a new kind of trip must state whether it has extra bookkeeping.
            switch (trip) {
                case PoolTrip pool -> {
                    poolTrips++;
                    poolFaresPesewas = Math.addExact(poolFaresPesewas, pool.farePesewas());
                    poolNotes.add(SettlementRules.poolNote(pool));
                }
                case StandardTrip standard -> {
                    // A standard trip only earns its share; nothing else to record.
                }
            }
            return null;
        }

        FileTally toTally(Path file, long linesRead, String sha256) {
            FileSummary summary = new FileSummary(file, linesRead, trips, poolTrips, driverSubtotal,
                    poolFaresPesewas, sha256);
            return new FileTally(summary, earningsByDriver, poolNotes, tripLines);
        }
    }
}
