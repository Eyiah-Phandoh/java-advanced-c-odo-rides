package com.amalitech.odorides.settlement;

import java.nio.file.Path;

/**
 * The audit record for one trip log: what was read, what it contributed, and a fingerprint
 * of its exact bytes, so a payout can later be traced to the files it was paid from.
 *
 * @param file             the trip log
 * @param linesInFile      lines in the file, counted from its raw bytes (not by the line reader)
 * @param bytesRead        bytes read while settling the file
 * @param bytesOnDisk      the file's size on disk, read separately after settling
 * @param tripsSettled     trips settled from the file
 * @param poolTrips        how many of those were pool trips
 * @param driverSubtotal   pesewas paid to drivers for this file's trips
 * @param poolFaresPesewas pool fares collected in this file
 * @param sha256           SHA-256 of the file's bytes, in hex
 */
public record FileSummary(Path file, long linesInFile, long bytesRead, long bytesOnDisk, long tripsSettled,
                          long poolTrips, long driverSubtotal, long poolFaresPesewas, String sha256) {
}
