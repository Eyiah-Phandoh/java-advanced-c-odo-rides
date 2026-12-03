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
 * @param tripsByDriver    trips settled per driver, ordered by driver id, for the audit
 * @param poolFaresPesewas total pool fares collected
 * @param poolNotes        one settlement note per pool trip
 * @param files            the audit record of each trip log, in file order
 * @param reconciliation   the control checks, all of which passed
 * @param otherFiles       files in the trip log folder that are not trip logs and were not settled
 */
public record SettlementResult(SortedMap<String, Long> earningsByDriver, SortedMap<String, Long> tripsByDriver,
                               long poolFaresPesewas, Set<String> poolNotes, List<FileSummary> files,
                               List<ReconciliationCheck> reconciliation, List<Path> otherFiles) {

    public SettlementResult {
        earningsByDriver = Collections.unmodifiableSortedMap(new TreeMap<>(earningsByDriver));
        tripsByDriver = Collections.unmodifiableSortedMap(new TreeMap<>(tripsByDriver));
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
     * <p>Each check compares figures that are produced independently, so it can actually fail:
     * <ul>
     *   <li>lines counted from the raw bytes, against trips the parser and accumulator settled;</li>
     *   <li>bytes read, against the file size the file system reports afterwards;</li>
     *   <li>totals added up per file, against totals added up per driver across files.</li>
     * </ul>
     *
     * @param listing what was found in the trip log folder
     * @throws SettlementException if a trip id appears in two files, or any control check fails
     */
    static SettlementResult combine(TripLogFiles.Listing listing, List<FileTally> tallies)
            throws SettlementException {
        long distinctTripIds = rejectTripsPaidTwice(tallies);

        Map<String, Long> earnings = new HashMap<>();
        Map<String, Long> tripsByDriver = new HashMap<>();
        long poolFares = 0;
        Set<String> notes = new HashSet<>();
        List<FileSummary> files = new ArrayList<>(tallies.size());
        for (FileTally tally : tallies) {
            tally.earningsByDriver().forEach((driver, amount) -> earnings.merge(driver, amount, Math::addExact));
            tally.tripsByDriver().forEach((driver, count) -> tripsByDriver.merge(driver, count, Math::addExact));
            poolFares = Math.addExact(poolFares, tally.summary().poolFaresPesewas());
            notes.addAll(tally.poolNotes());
            files.add(tally.summary());
        }
        files.sort(Comparator.comparing(FileSummary::file));

        List<ReconciliationCheck> checks = List.of(
                new ReconciliationCheck("lines in the trip logs (counted from raw bytes) = trips settled",
                        "a line skipped, merged or read twice while parsing",
                        sum(files, FileSummary::linesInFile), sum(files, FileSummary::tripsSettled)),
                new ReconciliationCheck("bytes read = trip log sizes on disk",
                        "a trip log read only partly, or changed while it was being settled",
                        sum(files, FileSummary::bytesRead), sum(files, FileSummary::bytesOnDisk)),
                new ReconciliationCheck("sum of per-file driver subtotals = sum of per-driver earnings",
                        "an update lost or counted twice when merging results from worker threads",
                        sum(files, FileSummary::driverSubtotal),
                        earnings.values().stream().reduce(0L, Math::addExact)),
                new ReconciliationCheck("distinct trip ids = trips settled",
                        "a trip paid twice (a repeat is also rejected earlier, naming both places)",
                        distinctTripIds, sum(files, FileSummary::tripsSettled)));
        List<ReconciliationCheck> failed = checks.stream().filter(check -> !check.passed()).toList();
        if (!failed.isEmpty()) {
            throw new SettlementException("reconciliation failed, the totals cannot be trusted: "
                    + failed.stream().map(ReconciliationCheck::toString).collect(Collectors.joining("; ")));
        }
        return new SettlementResult(new TreeMap<>(earnings), new TreeMap<>(tripsByDriver), poolFares, notes,
                files, checks, listing.otherFiles());
    }

    /**
     * A trip id in two files means a log was delivered twice or a trip was double-logged.
     * Files are visited in name order and trips in line order, so the same data always reports
     * the same duplicate.
     *
     * @return how many distinct trip ids there are
     */
    private static long rejectTripsPaidTwice(List<FileTally> tallies) throws SettlementException {
        Map<String, String> firstSeenAt = new HashMap<>();
        List<FileTally> inFileOrder = tallies.stream()
                .sorted(Comparator.comparing((FileTally tally) -> tally.summary().file()))
                .toList();
        for (FileTally tally : inFileOrder) {
            Path file = tally.summary().file();
            List<Map.Entry<String, Integer>> tripsInLineOrder = tally.tripLines().entrySet().stream()
                    .sorted(Map.Entry.comparingByValue())
                    .toList();
            for (Map.Entry<String, Integer> trip : tripsInLineOrder) {
                String here = file + ", line " + trip.getValue();
                String earlier = firstSeenAt.putIfAbsent(trip.getKey(), here);
                if (earlier != null) {
                    throw new SettlementException("trip " + trip.getKey() + " appears twice, at " + earlier
                            + " and at " + here + "; it would be paid twice");
                }
            }
        }
        return firstSeenAt.size();
    }

    private static long sum(List<FileSummary> files, ToLongFunction<FileSummary> field) {
        return files.stream().mapToLong(field).reduce(0L, Math::addExact);
    }
}
