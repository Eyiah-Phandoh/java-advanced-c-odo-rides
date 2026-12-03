package com.amalitech.odorides;

import com.amalitech.odorides.audit.AuditTrail;
import com.amalitech.odorides.harness.DataGenerator;
import com.amalitech.odorides.harness.StressHarness;
import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.report.SettlementReport;
import com.amalitech.odorides.settlement.SettlementException;
import com.amalitech.odorides.settlement.SettlementJob;
import com.amalitech.odorides.settlement.SettlementResult;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;

/**
 * Odo Rides daily driver settlement.
 *
 * <pre>
 *   run                       settle the day's trip logs in ./data, write the audit to ./audit
 *                             and print driver earnings
 *   stress [runs] [threads]   settle repeatedly and compare with data/EXPECTED.txt
 *   generate                  regenerate the sample data and expected answer
 * </pre>
 */
public final class OdoRidesApp {

    private static final Path DATA = Path.of("data");
    private static final Path AUDIT = Path.of("audit");
    private static final int RUN_THREADS = 8;
    private static final int DEFAULT_STRESS_RUNS = 200;
    private static final int DEFAULT_STRESS_THREADS = 16;

    private OdoRidesApp() {
    }

    public static void main(String[] args) throws Exception {
        String command = args.length > 0 ? args[0] : "run";
        try {
            switch (command) {
                case "generate" -> new DataGenerator(DATA).generate();
                case "stress" -> new StressHarness(DATA).run(
                        intArg(args, 1, DEFAULT_STRESS_RUNS), intArg(args, 2, DEFAULT_STRESS_THREADS));
                default -> settleAndReport();
            }
        } catch (SettlementException e) {
            // Nothing has been printed: a failed settlement produces no report at all, and a
            // non-zero exit code so any scheduler or script sees the failure.
            System.err.println("SETTLEMENT ABORTED, no earnings reported: " + e.getMessage());
            if (e.getCause() != null) {
                System.err.println("  cause: " + e.getCause());
            }
            System.exit(1);
        }
    }

    private static void settleAndReport() throws SettlementException, InterruptedException {
        SettlementResult result = new SettlementJob(DATA, RUN_THREADS, LogOpener.nio()).run();
        // The audit is written before the report: if finance cannot get the audit, they get
        // no report either, rather than figures they have no way to check.
        String report = SettlementReport.render(result);
        Path audit;
        try {
            audit = AuditTrail.write(result, SettlementReport.sha256(report), DATA, AUDIT, Instant.now());
        } catch (IOException e) {
            throw new SettlementException("could not write the settlement audit in " + AUDIT.toAbsolutePath(), e);
        }
        System.out.print(report);
        System.out.flush();
        // stderr, so the earnings report on stdout stays exactly as it always was.
        System.err.println("Settlement audit written to " + audit);
    }

    private static int intArg(String[] args, int index, int fallback) {
        return args.length > index ? Integer.parseInt(args[index]) : fallback;
    }
}
