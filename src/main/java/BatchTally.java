import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

// Odo Rides: daily driver settlement.
// Reads the day's trip logs, split across many files, and totals what each driver
// earned, in pesewas. On a standard ride the driver keeps 80% of the fare; on a pool
// ride, where the fare is split between riders, the driver keeps 70%. It works most
// days. Run "stress" to see the trouble the finance team keeps hitting.
public class BatchTally {

    static final int FILES = 150;
    static final int RECORDS_PER_FILE = 60;
    static final Path DATA = Paths.get("data");

    // Results of the last tally(). Written only by the thread that calls tally(), after every
    // worker has finished, so no worker thread ever touches them.
    Map<String, Long> totals = Map.of();   // pesewas earned per driver
    long poolFares = 0;                     // pool fares collected, for the pool report
    Set<String> warnings = Set.of();        // one settlement note per pool trip

    // What one log file contributes. Each worker builds its own and shares nothing while
    // it runs; the results are merged on the calling thread once all files are read.
    record FileTally(Map<String, Long> earnings, long poolFares, Set<String> poolNotes) {
        FileTally {
            earnings = Map.copyOf(earnings);
            poolNotes = Set.copyOf(poolNotes);
        }
    }

    // Raised when the day's trips cannot be settled exactly. The job stops rather than pay
    // drivers from partial or guessed data; the message says which file and line, and why.
    static final class SettlementException extends Exception {
        @Serial
        private static final long serialVersionUID = 1L;

        SettlementException(String message, Throwable cause) {
            super(message, cause);
        }

        SettlementException(Path file, int line, String problem) {
            super(file + ", line " + line + ": " + problem);
        }
    }

    // Counts every log reader opened and closed. The stress mode reports them.
    static final AtomicInteger READERS_OPENED = new AtomicInteger();
    static final AtomicInteger READERS_CLOSED = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "run";
        try {
            switch (cmd) {
                case "generate" -> generate();
                case "stress" -> stress(args.length > 1 ? Integer.parseInt(args[1]) : 200,
                                        args.length > 2 ? Integer.parseInt(args[2]) : 16);
                default -> new BatchTally().runOnce();
            }
        } catch (SettlementException e) {
            // Nothing has been printed yet: a failed settlement produces no report at all,
            // and a non-zero exit code so any scheduler or script sees the failure.
            System.err.println("SETTLEMENT ABORTED, no earnings reported: " + e.getMessage());
            if (e.getCause() != null) System.err.println("  cause: " + e.getCause());
            System.exit(1);
        }
    }

    // Read one log file into its own, thread-confined tally. A line that cannot be settled
    // exactly stops the job with its file and line number: nothing is skipped or guessed.
    static FileTally processFile(Path f) throws SettlementException {
        Map<String, Long> earnings = new HashMap<>();
        long poolFares = 0;
        Set<String> poolNotes = new HashSet<>();
        // try-with-resources: the reader is closed on every exit path, including exceptions.
        try (BufferedReader r = openLog(f)) {
            String line;
            int lineNo = 0;
            while ((line = r.readLine()) != null) {
                lineNo++;
                String[] p = line.split(",", -1);
                if (p.length != 4 || p[0].isBlank() || p[1].isBlank()) {
                    throw new SettlementException(f, lineNo,
                            "expected driver,trip,type,fare but found \"" + line + "\"");
                }
                String key = p[0];
                String id = p[1];
                String type = p[2];
                long value = parseFare(f, lineNo, p[3]);
                switch (type) {
                    case "STANDARD" -> earnings.merge(key, driverShare(f, lineNo, value, 80), Math::addExact);
                    case "POOL" -> {
                        earnings.merge(key, driverShare(f, lineNo, value, 70), Math::addExact);
                        poolFares = Math.addExact(poolFares, value);
                        poolNotes.add("Pool trip " + id + " for " + key + ": fare " + value + ", driver share 70%");
                    }
                    default -> throw new SettlementException(f, lineNo,
                            "unknown trip type \"" + type + "\": there is no settlement rule for it");
                }
            }
        } catch (IOException e) {
            throw new SettlementException("could not read trip log " + f, e);
        } catch (ArithmeticException e) {
            throw new SettlementException("earnings in " + f + " overflowed a long", e);
        }
        return new FileTally(earnings, poolFares, poolNotes);
    }

    static long parseFare(Path f, int lineNo, String raw) throws SettlementException {
        final long fare;
        try {
            fare = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new SettlementException(f, lineNo, "fare \"" + raw + "\" is not a whole number of pesewas");
        }
        if (fare < 0) {
            throw new SettlementException(f, lineNo, "fare " + fare + " is negative");
        }
        return fare;
    }

    // Driver's share in whole pesewas, truncated exactly as the original job did. multiplyExact
    // turns a corrupt, absurdly large fare into an error instead of a silently wrapped number.
    static long driverShare(Path f, int lineNo, long fare, int percent) throws SettlementException {
        try {
            return Math.multiplyExact(fare, percent) / 100;
        } catch (ArithmeticException e) {
            throw new SettlementException(f, lineNo, "fare " + fare + " is too large to settle");
        }
    }

    long tally(int threads) throws SettlementException, InterruptedException {
        List<Path> files;
        try {
            files = listData();
        } catch (IOException e) {
            throw new SettlementException("could not list trip logs in " + DATA.toAbsolutePath(), e);
        }
        List<Callable<FileTally>> tasks = files.stream()
                .<Callable<FileTally>>map(f -> () -> processFile(f))
                .toList();

        // invokeAll returns only when every task is done. Future.get hands back each file's
        // result, or rethrows a worker's failure here instead of letting it vanish with the
        // thread. Closing the executor (try-with-resources) shuts it down and waits.
        List<FileTally> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (Future<FileTally> result : pool.invokeAll(tasks)) {
                results.add(awaitResult(result));
            }
        }

        Map<String, Long> mergedEarnings = new HashMap<>();
        long mergedPoolFares = 0;
        Set<String> mergedNotes = new HashSet<>();
        for (FileTally t : results) {
            t.earnings().forEach((driver, amount) -> mergedEarnings.merge(driver, amount, Math::addExact));
            mergedPoolFares = Math.addExact(mergedPoolFares, t.poolFares());
            mergedNotes.addAll(t.poolNotes());
        }
        totals = Map.copyOf(mergedEarnings);
        poolFares = mergedPoolFares;
        warnings = Set.copyOf(mergedNotes);

        long grand = 0;
        for (long v : totals.values()) grand = Math.addExact(grand, v);
        return grand;
    }

    // Unwraps a worker's outcome. A worker failure is rethrown on the calling thread with its
    // real cause, so the job fails as a whole instead of reporting totals missing a file.
    static FileTally awaitResult(Future<FileTally> result) throws SettlementException, InterruptedException {
        try {
            return result.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof SettlementException settlementError) throw settlementError;
            throw new SettlementException("a settlement worker failed unexpectedly", e.getCause());
        }
    }

    void runOnce() throws SettlementException, InterruptedException {
        long grand = tally(8);
        System.out.println("Earnings per driver (pesewas):");
        new TreeMap<>(totals).forEach((k, v) -> System.out.println("  " + k + ": " + v));
        System.out.println("Pool fares collected: " + poolFares + " (" + warnings.size() + " pool trips)");
        System.out.println("Total paid to drivers: " + grand);
    }

    // Opens a trip log with NIO.2 (UTF-8). The caller owns the reader and must close it,
    // which is what the harness's opened/closed counters check.
    static BufferedReader openLog(Path f) throws IOException {
        BufferedReader nio = Files.newBufferedReader(f, StandardCharsets.UTF_8);
        READERS_OPENED.incrementAndGet();
        return new BufferedReader(nio) {
            @Override public void close() throws IOException {
                READERS_CLOSED.incrementAndGet();
                super.close();
            }
        };
    }

    static List<Path> listData() throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DATA, "*.log")) {
            for (Path p : ds) out.add(p);
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    // ---------------------------------------------------------------- generate
    static void generate() throws IOException {
        Files.createDirectories(DATA);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(DATA, "*.log")) {
            for (Path p : ds) Files.delete(p);
        }
        Random rnd = new Random(42);
        long expectedGrand = 0, expectedScalar = 0;
        Set<String> expectedWarnings = new HashSet<>();
        for (int i = 0; i < FILES; i++) {
            StringBuilder sb = new StringBuilder();
            int hour = i % 15 + 6;
            for (int j = 0; j < RECORDS_PER_FILE; j++) {
                String driver = String.format("DRIVER_%02d", rnd.nextInt(12) + 1);
                String trip = String.format("T%03d-%02d", i + 1, j + 1);
                long fare = 1500 + rnd.nextInt(6000);
                if (rnd.nextInt(14) == 0) {
                    sb.append(driver).append(',').append(trip).append(",POOL,").append(fare).append('\n');
                    expectedGrand += fare * 70 / 100;
                    expectedScalar += fare;
                    expectedWarnings.add("Pool trip " + trip + " for " + driver + ": fare " + fare + ", driver share 70%");
                } else {
                    sb.append(driver).append(',').append(trip).append(",STANDARD,").append(fare).append('\n');
                    expectedGrand += fare * 80 / 100;
                }
            }
            Files.writeString(DATA.resolve(String.format("trips_%03d_h%02d.log", i + 1, hour)), sb.toString());
        }
        Files.writeString(DATA.resolve("EXPECTED.txt"),
                expectedGrand + "," + expectedScalar + "," + expectedWarnings.size() + "\n");
        System.out.println("Generated " + FILES + " files. Expected: grand total " + expectedGrand
                + ", pool fares " + expectedScalar + ", " + expectedWarnings.size() + " pool settlement notes.");
    }

    // ---------------------------------------------------------------- stress
    static void stress(int runs, int threads) throws Exception {
        String[] e = Files.readString(DATA.resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(e[0]), expScalar = Long.parseLong(e[1]);
        int expWarnings = Integer.parseInt(e[2]);
        READERS_OPENED.set(0);
        READERS_CLOSED.set(0);
        int wrong = 0, crashedRuns = 0, shown = 0;
        for (int i = 0; i < runs; i++) {
            BatchTally job = new BatchTally();
            // A worker failure now aborts the whole run (it no longer dies silently on its
            // thread), so a "crashed" run is one where tally() threw. It has no result, so it
            // also counts as wrong.
            long grand;
            try {
                grand = job.tally(threads);
            } catch (SettlementException ex) {
                crashedRuns++;
                wrong++;
                if (shown++ < 10) System.out.println("run " + i + ": a worker failed, run aborted: " + ex.getMessage());
                continue;
            }
            boolean bad = grand != expGrand || job.poolFares != expScalar || job.warnings.size() != expWarnings;
            if (bad) wrong++;
            if (bad && shown++ < 10) {
                System.out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), pool fares "
                        + job.poolFares + " (expected " + expScalar + "), pool settlement notes " + job.warnings.size()
                        + " (expected " + expWarnings + ")");
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrong) + " correct");
        System.out.println("--- log readers opened: " + READERS_OPENED.get() + ", closed: " + READERS_CLOSED.get());
    }
}
