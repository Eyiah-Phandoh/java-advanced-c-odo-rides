package com.amalitech.odorides.harness;

import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.settlement.SettlementException;
import com.amalitech.odorides.settlement.SettlementJob;
import com.amalitech.odorides.settlement.SettlementResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Runs the settlement many times and compares every result with the known correct answer
 * in {@code EXPECTED.txt}. The checks and the output format are the same as the original
 * harness, so before and after results can be compared line for line.
 */
public final class StressHarness {

    private static final int RUNS_SHOWN = 10;

    private final Path dataDirectory;

    public StressHarness(Path dataDirectory) {
        this.dataDirectory = dataDirectory;
    }

    public void run(int runs, int threads) throws IOException, InterruptedException {
        String[] expected = Files.readString(dataDirectory.resolve("EXPECTED.txt")).trim().split(",");
        long expGrand = Long.parseLong(expected[0]);
        long expPoolFares = Long.parseLong(expected[1]);
        int expPoolNotes = Integer.parseInt(expected[2]);

        CountingLogOpener opener = new CountingLogOpener(LogOpener.utf8());
        SettlementJob job = new SettlementJob(dataDirectory, threads, opener);
        int wrong = 0;
        int crashedRuns = 0;
        int shown = 0;
        for (int i = 0; i < runs; i++) {
            SettlementResult result;
            try {
                result = job.run();
            } catch (SettlementException e) {
                // A worker failure aborts the whole run. It produced no result, so it counts
                // as both crashed and wrong.
                crashedRuns++;
                wrong++;
                if (shown++ < RUNS_SHOWN) {
                    System.out.println("run " + i + ": a worker failed, run aborted: " + e.getMessage());
                }
                continue;
            }
            long grand = result.totalPaidToDrivers();
            boolean bad = grand != expGrand
                    || result.poolFaresPesewas() != expPoolFares
                    || result.poolTripCount() != expPoolNotes;
            if (bad) {
                wrong++;
                if (shown++ < RUNS_SHOWN) {
                    System.out.println("run " + i + ": grand " + grand + " (expected " + expGrand + "), pool fares "
                            + result.poolFaresPesewas() + " (expected " + expPoolFares + "), pool settlement notes "
                            + result.poolTripCount() + " (expected " + expPoolNotes + ")");
                }
            }
        }
        System.out.println("--- " + runs + " runs on " + threads + " threads: " + wrong + " wrong, "
                + crashedRuns + " with a crashed worker, " + (runs - wrong) + " correct");
        System.out.println("--- log readers opened: " + opener.opened() + ", closed: " + opener.closed());
    }
}
