package com.amalitech.odorides.settlement;

import com.amalitech.odorides.domain.PoolTrip;
import com.amalitech.odorides.domain.StandardTrip;
import com.amalitech.odorides.domain.Trip;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What one trip log contributes to the day: an immutable value handed from a worker thread
 * back to the job. The collections are copied into unmodifiable ones, so nothing that was
 * used to build it can change it afterwards.
 */
record FileTally(Map<String, Long> earningsByDriver, long poolFaresPesewas, Set<String> poolNotes) {

    FileTally {
        earningsByDriver = Map.copyOf(earningsByDriver);
        poolNotes = Set.copyOf(poolNotes);
    }

    /**
     * Builds a {@link FileTally} one trip at a time. It is not thread-safe and doesn't need to
     * be: each worker creates its own and never shares it.
     */
    static final class Accumulator {

        private final Map<String, Long> earningsByDriver = new HashMap<>();
        private final Set<String> poolNotes = new HashSet<>();
        private long poolFaresPesewas;

        void add(Trip trip) {
            earningsByDriver.merge(trip.driverId(), SettlementRules.driverShare(trip), Math::addExact);
            // No default: a new kind of trip must state whether it has extra bookkeeping.
            switch (trip) {
                case PoolTrip pool -> {
                    poolFaresPesewas = Math.addExact(poolFaresPesewas, pool.farePesewas());
                    poolNotes.add(SettlementRules.poolNote(pool));
                }
                case StandardTrip standard -> {
                    // A standard trip only earns its share; nothing else to record.
                }
            }
        }

        FileTally toTally() {
            return new FileTally(earningsByDriver, poolFaresPesewas, poolNotes);
        }
    }
}
