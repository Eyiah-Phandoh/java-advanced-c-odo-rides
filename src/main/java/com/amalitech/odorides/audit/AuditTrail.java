package com.amalitech.odorides.audit;

import com.amalitech.odorides.settlement.FileSummary;
import com.amalitech.odorides.settlement.ReconciliationCheck;
import com.amalitech.odorides.settlement.SettlementResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Writes the settlement audit: the control checks that passed, the day's control totals,
 * and one line per trip log with its counts, subtotal and SHA-256 fingerprint.
 *
 * <p>This gives finance one page to check before paying, instead of recounting by hand, and
 * a record that ties every payout to the exact files it was paid from. The file is written
 * to a temporary name and then moved into place, so a crash can never leave a half-written
 * audit that looks complete.
 */
public final class AuditTrail {

    private static final DateTimeFormatter FILE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'").withZone(ZoneOffset.UTC);

    private AuditTrail() {
    }

    /**
     * Writes the audit for {@code result} into {@code auditDirectory} and returns its path.
     *
     * @param reportSha256 SHA-256 of the exact earnings report text, so anyone can confirm that a
     *                     saved report is the one this audit vouches for
     */
    public static Path write(SettlementResult result, String reportSha256, Path logDirectory,
                             Path auditDirectory, Instant settledAt) throws IOException {
        Files.createDirectories(auditDirectory);
        Path target = auditDirectory.resolve("settlement-audit-" + FILE_STAMP.format(settledAt) + ".txt");
        Path temporary = Files.createTempFile(auditDirectory, "settlement-audit-", ".tmp");
        try {
            Files.writeString(temporary, render(result, reportSha256, logDirectory, settledAt), StandardCharsets.UTF_8);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            // Clean up, without letting a cleanup failure hide the error that matters.
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
        return target;
    }

    static String render(SettlementResult result, String reportSha256, Path logDirectory, Instant settledAt) {
        StringBuilder out = new StringBuilder();
        line(out, "Odo Rides settlement audit");
        line(out, "Settled at:  " + settledAt);
        line(out, "Trip logs:   " + logDirectory.toAbsolutePath().normalize());
        line(out, "Earnings report SHA-256 (of the exact text printed): " + reportSha256);
        line(out, "");
        line(out, "Reconciliation: PASSED (the job refuses to report if any check fails)");
        line(out, "Each check compares two figures produced independently.");
        for (ReconciliationCheck check : result.reconciliation()) {
            line(out, "  [ok] " + check);
            line(out, "       would catch: " + check.catches());
        }
        line(out, "  [ok] no trip id appears more than once across all trip logs");
        line(out, "       would catch: a trip log delivered twice, or a trip logged twice");
        line(out, "");
        line(out, "Control totals (must match the earnings report)");
        line(out, "  total paid to drivers:  " + result.totalPaidToDrivers());
        line(out, "  pool fares collected:   " + result.poolFaresPesewas());
        line(out, "  pool trips:             " + result.poolTripCount());
        line(out, "  trips settled:          " + result.tripsSettled());
        line(out, "  drivers paid:           " + result.earningsByDriver().size());
        line(out, "  trip logs settled:      " + result.files().size());
        line(out, "");
        line(out, "Per driver (earnings in pesewas)");
        line(out, String.format("  %-12s %6s %12s", "driver", "trips", "earnings"));
        result.earningsByDriver().forEach((driver, earnings) -> line(out, String.format("  %-12s %6d %12d",
                driver, result.tripsByDriver().getOrDefault(driver, 0L), earnings)));
        line(out, "");
        line(out, "Other files in the trip log folder (not settled; check none is a misnamed trip log)");
        if (result.otherFiles().isEmpty()) {
            line(out, "  none");
        }
        for (Path other : result.otherFiles()) {
            line(out, "  " + other.getFileName());
        }
        line(out, "");
        line(out, "Trip logs (driver subtotal and pool fares in pesewas)");
        line(out, String.format("  %-24s %6s %7s %6s %5s %12s %10s  %s",
                "file", "lines", "bytes", "trips", "pool", "driver-sub", "pool-fares", "sha256"));
        for (FileSummary file : result.files()) {
            line(out, String.format("  %-24s %6d %7d %6d %5d %12d %10d  %s",
                    file.file().getFileName(), file.linesInFile(), file.bytesRead(), file.tripsSettled(),
                    file.poolTrips(), file.driverSubtotal(), file.poolFaresPesewas(), file.sha256()));
        }
        return out.toString();
    }

    private static void line(StringBuilder out, String text) {
        out.append(text).append(System.lineSeparator());
    }
}
