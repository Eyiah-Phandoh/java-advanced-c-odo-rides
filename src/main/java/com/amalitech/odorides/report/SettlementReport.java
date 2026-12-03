package com.amalitech.odorides.report;

import com.amalitech.odorides.settlement.SettlementResult;

import java.io.PrintStream;

/** Prints the daily earnings report. The format is unchanged from the original job. */
public final class SettlementReport {

    private SettlementReport() {
    }

    public static void print(SettlementResult result, PrintStream out) {
        out.println("Earnings per driver (pesewas):");
        result.earningsByDriver().forEach((driver, pesewas) -> out.println("  " + driver + ": " + pesewas));
        out.println("Pool fares collected: " + result.poolFaresPesewas() + " (" + result.poolTripCount() + " pool trips)");
        out.println("Total paid to drivers: " + result.totalPaidToDrivers());
    }
}
