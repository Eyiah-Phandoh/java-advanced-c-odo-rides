package com.amalitech.odorides.settlement;

import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.io.TripLogFiles;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Settles a day's trip logs in parallel.
 *
 * <p>Each file is settled on a worker thread into its own {@link FileTally}. Workers share
 * no mutable state, so there is nothing to lock and no update can be lost. The tallies are
 * merged and reconciled on the calling thread once every file is done. If any file fails,
 * a trip appears twice, or a control check does not balance, the whole job fails: there is
 * never a partial or unreconciled result.
 *
 * <p>A fixed pool of {@code threads} workers also caps how many trip logs are open at once.
 */
public final class SettlementJob {

    private final Path logDirectory;
    private final int threads;
    private final LogOpener opener;

    public SettlementJob(Path logDirectory, int threads, LogOpener opener) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be at least 1, was " + threads);
        }
        this.logDirectory = Objects.requireNonNull(logDirectory, "logDirectory");
        this.threads = threads;
        this.opener = Objects.requireNonNull(opener, "opener");
    }

    public SettlementResult run() throws SettlementException, InterruptedException {
        TripLogFiles.Listing listing = listLogs();
        List<Callable<FileTally>> tasks = listing.tripLogs().stream()
                .<Callable<FileTally>>map(file -> () -> FileSettler.settle(file, opener))
                .toList();

        List<FileTally> tallies = new ArrayList<>(tasks.size());
        // invokeAll returns once every task is done. Closing the executor (try-with-resources,
        // Java 21) shuts it down and waits, so no worker outlives the job.
        try (ExecutorService workers = Executors.newFixedThreadPool(threads)) {
            for (Future<FileTally> result : workers.invokeAll(tasks)) {
                tallies.add(awaitResult(result));
            }
        }
        try {
            return SettlementResult.combine(listing, tallies);
        } catch (ArithmeticException e) {
            throw new SettlementException("the day's totals overflowed while merging", e);
        }
    }

    private TripLogFiles.Listing listLogs() throws SettlementException {
        try {
            return TripLogFiles.scan(logDirectory);
        } catch (IOException e) {
            throw new SettlementException("could not list trip logs in " + logDirectory.toAbsolutePath(), e);
        }
    }

    /** Rethrows a worker's failure on this thread with its real cause, instead of losing it. */
    private static FileTally awaitResult(Future<FileTally> result) throws SettlementException, InterruptedException {
        try {
            return result.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof SettlementException settlementError) {
                throw settlementError;
            }
            throw new SettlementException("a settlement worker failed unexpectedly", e.getCause());
        }
    }
}
