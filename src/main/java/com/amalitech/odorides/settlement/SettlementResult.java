package com.amalitech.odorides.settlement;

import com.amalitech.odorides.io.TripLogFiles;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

/**
 * The settled, reconciled day: what each driver earned, the pool figures, the audit record
 * of every file read, and the control checks that passed. Immutable. The collections are
 * private copies behind unmodifiable views, so a result can be passed around or reported
 * from any thread without being changed.
 *
 * @param earningsByDriver pesewas earned per driver, ordered by driver id
 * @param poolFaresPesewas total pool fares collected
 * @param poolNotes        one settlement note per pool trip
 * @param files            the audit record of each trip log, in file order
 * @param reconciliation   the control checks, all of which passed
 * @param otherFiles       files in the trip log folder that are not trip logs and were not settled
 */
public record SettlementResult(SortedMap<String, Long> earningsByDriver, long poolFaresPesewas,
                               Set<String> poolNotes, List<FileSummary> files,
                               List<ReconciliationCheck> reconciliation, List<Path> otherFiles) {

    public SettlementResult {
        earningsByDriver = Collections.unmodifiableSortedMap(new TreeMap<>(earningsByDriver));
        poolNotes = Set.copyOf(poolNotes);
        files = List.copyOf(files);
        reconciliation = List.copyOf(reconciliation);
        otherFiles = List.copyOf(otherFiles);
    }

    /** Total paid to all drivers. */
    public long totalPaidToDrivers() {
        return earningsByDriver.values().stream().reduce(0L, Math::addExact);
    }

    public int poolTripCount() {
        return poolNotes.size();
    }

    public long tripsSettled() {
        return sum(files, FileSummary::tripsSettled);
    }

    /**
     * Merges the per-file tallies and reconciles them. Runs on one thread, after every worker
     * has finished.
     *
     * @param listing what was found in the trip log folder, to prove every trip log was settled
     * @throws SettlementException if a trip id appears in two files, or any control check fails
     */
    static SettlementResult combine(TripLogFiles.Listing listing, List<FileTally> tallies)
            throws SettlementException {
        rejectTripsPaidTwice(tallies);

        Map<String, Long> earnings = new HashMap<>();
        long poolFares = 0;
        Set<String> notes = new HashSet<>();
        List<FileSummary> files = new ArrayList<>(tallies.size());
        for (FileTally tally : tallies) {
            tally.earningsByDriver().forEach((driver, amount) -> earnings.merge(driver, amount, Math::addExact));
            poolFares = Math.addExact(poolFares, tally.summary().poolFaresPesewas());
            notes.addAll(tally.poolNotes());
            files.add(tally.summary());
        }
        files.sort(Comparator.comparing(FileSummary::file));

        long linesRead = sum(files, FileSummary::linesRead);
        long tripsSettled = sum(files, FileSummary::tripsSettled);
        long fileSubtotals = sum(files, FileSummary::driverSubtotal);
        long poolTrips = sum(files, FileSummary::poolTrips);
        long driverEarnings = earnings.values().stream().reduce(0L, Math::addExact);

        List<ReconciliationCheck> checks = List.of(
                new ReconciliationCheck("trip logs found = trip logs settled", listing.tripLogs().size(), files.size()),
                new ReconciliationCheck("lines read = trips settled", linesRead, tripsSettled),
                new ReconciliationCheck("sum of per-file driver subtotals = sum of per-driver earnings",
                        fileSubtotals, driverEarnings),
                new ReconciliationCheck("pool trips counted = pool settlement notes", poolTrips, notes.size()));
        List<ReconciliationCheck> failed = checks.stream().filter(check -> !check.passed()).toList();
        if (!failed.isEmpty()) {
            throw new SettlementException("reconciliation failed, the totals cannot be trusted: "
                    + failed.stream().map(ReconciliationCheck::toString).collect(Collectors.joining("; ")));
        }
        return new SettlementResult(new TreeMap<>(earnings), poolFares, notes, files, checks, listing.otherFiles());
    }

    /** A trip id in two files means a log was delivered twice or a trip was double-logged. */
    private static void rejectTripsPaidTwice(List<FileTally> tallies) throws SettlementException {
        Map<String, String> firstSeenAt = new HashMap<>();
        for (FileTally tally : tallies) {
            Path file = tally.summary().file();
            for (Map.Entry<String, Integer> trip : tally.tripLines().entrySet()) {
                String here = file + ", line " + trip.getValue();
                String earlier = firstSeenAt.putIfAbsent(trip.getKey(), here);
                if (earlier != null) {
                    throw new SettlementException("trip " + trip.getKey() + " appears twice, at " + earlier
                            + " and at " + here + "; it would be paid twice");
                }
            }
        }
    }

    private static long sum(List<FileSummary> files, ToLongFunction<FileSummary> field) {
        return files.stream().mapToLong(field).reduce(0L, Math::addExact);
    }
}
