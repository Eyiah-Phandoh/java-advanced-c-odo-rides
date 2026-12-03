package com.amalitech.odorides.report;

import com.amalitech.odorides.settlement.SettlementResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The daily earnings report. The format is unchanged from the original job.
 *
 * <p>The report is built as text first, so the exact text printed can also be fingerprinted
 * in the audit.
 */
public final class SettlementReport {

    private SettlementReport() {
    }

    /** The report exactly as printed, with the platform's line separator (as println used). */
    public static String render(SettlementResult result) {
        StringBuilder out = new StringBuilder();
        line(out, "Earnings per driver (pesewas):");
        result.earningsByDriver().forEach((driver, pesewas) -> line(out, "  " + driver + ": " + pesewas));
        line(out, "Pool fares collected: " + result.poolFaresPesewas() + " (" + result.poolTripCount() + " pool trips)");
        line(out, "Total paid to drivers: " + result.totalPaidToDrivers());
        return out.toString();
    }

    /** SHA-256 of the report's UTF-8 bytes, in hex. The report is plain ASCII. */
    public static String sha256(String report) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(report.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static void line(StringBuilder out, String text) {
        out.append(text).append(System.lineSeparator());
    }
}
