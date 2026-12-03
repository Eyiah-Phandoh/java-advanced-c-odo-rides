package com.amalitech.odorides.settlement;

import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.io.TripLogFiles;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
 *
 * <p>The whole run has a time limit. A trip log that never finishes reading (for example on
 * a hung network share) fails the settlement with the file's name instead of stalling payroll
 * with no alert.
 */
public final class SettlementJob {

    /** Generous: a normal day settles in well under a second. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(10);

    /** How long stopped workers get to finish after the run is over or has timed out. */
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(5);

    private final Path logDirectory;
    private final int threads;
    private final LogOpener opener;
    private final Duration timeout;

    public SettlementJob(Path logDirectory, int threads, LogOpener opener) {
        this(logDirectory, threads, opener, DEFAULT_TIMEOUT);
    }

    public SettlementJob(Path logDirectory, int threads, LogOpener opener, Duration timeout) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be at least 1, was " + threads);
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive, was " + timeout);
        }
        this.logDirectory = Objects.requireNonNull(logDirectory, "logDirectory");
        this.threads = threads;
        this.opener = Objects.requireNonNull(opener, "opener");
        this.timeout = timeout;
    }

    public SettlementResult run() throws SettlementException, InterruptedException {
        TripLogFiles.Listing listing = listLogs();
        List<Path> logs = listing.tripLogs();
        List<Callable<FileTally>> tasks = logs.stream()
                .<Callable<FileTally>>map(file -> () -> FileSettler.settle(file, opener))
                .toList();

        List<FileTally> tallies = new ArrayList<>(tasks.size());
        // The executor's lifecycle is managed by hand, not with try-with-resources: close()
        // waits with no limit, which would bring back the hang the time limit is there to stop.
        // Workers are daemon threads, so one stuck in a read that ignores interrupts can never
        // keep the program from exiting after the settlement has failed.
        ExecutorService workers = Executors.newFixedThreadPool(threads,
                Thread.ofPlatform().name("settlement-worker-", 0).daemon().factory());
        try {
            // Returns when every task is done or the time limit passes. Tasks still running
            // then are cancelled (interrupted), and their futures report cancellation.
            List<Future<FileTally>> results = workers.invokeAll(tasks, timeout.toNanos(), TimeUnit.NANOSECONDS);
            for (int i = 0; i < results.size(); i++) {
                tallies.add(awaitResult(results.get(i), logs.get(i)));
            }
        } finally {
            stop(workers);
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
    private FileTally awaitResult(Future<FileTally> result, Path file) throws SettlementException, InterruptedException {
        try {
            return result.get();
        } catch (CancellationException e) {
            throw new SettlementException("settlement did not finish within " + timeout
                    + "; first trip log not settled in time: " + file, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof SettlementException settlementError) {
                throw settlementError;
            }
            throw new SettlementException("a settlement worker failed unexpectedly", e.getCause());
        }
    }

    /**
     * Stops the pool. Every task is already finished or cancelled by the time this runs, so on
     * a normal run it returns at once. After a time-out it waits briefly for cancelled workers.
     */
    private static void stop(ExecutorService workers) {
        workers.shutdownNow();
        try {
            workers.awaitTermination(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
