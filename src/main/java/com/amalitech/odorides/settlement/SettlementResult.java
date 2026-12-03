package com.amalitech.odorides.settlement;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The settled day: what each driver earned, plus the pool figures. Immutable. The
 * collections are private copies behind unmodifiable views, so a result can be passed
 * around or reported from any thread without being changed.
 *
 * @param earningsByDriver pesewas earned per driver, ordered by driver id
 * @param poolFaresPesewas total pool fares collected
 * @param poolNotes        one settlement note per pool trip
 */
public record SettlementResult(SortedMap<String, Long> earningsByDriver, long poolFaresPesewas,
                               Set<String> poolNotes) {

    public SettlementResult {
        earningsByDriver = Collections.unmodifiableSortedMap(new TreeMap<>(earningsByDriver));
        poolNotes = Set.copyOf(poolNotes);
    }

    /** Total paid to all drivers. */
    public long totalPaidToDrivers() {
        return earningsByDriver.values().stream().reduce(0L, Math::addExact);
    }

    public int poolTripCount() {
        return poolNotes.size();
    }

    /** Merges the per-file tallies. Runs on one thread, after every worker has finished. */
    static SettlementResult combine(List<FileTally> tallies) {
        Map<String, Long> earnings = new HashMap<>();
        long poolFares = 0;
        Set<String> notes = new HashSet<>();
        for (FileTally tally : tallies) {
            tally.earningsByDriver().forEach((driver, amount) -> earnings.merge(driver, amount, Math::addExact));
            poolFares = Math.addExact(poolFares, tally.poolFaresPesewas());
            notes.addAll(tally.poolNotes());
        }
        return new SettlementResult(new TreeMap<>(earnings), poolFares, notes);
    }
}
