package com.amalitech.odorides.settlement;

import com.amalitech.odorides.domain.Trip;
import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.io.MalformedTripException;
import com.amalitech.odorides.io.TripLineParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Settles one trip log. This is the unit of work each worker thread runs. */
final class FileSettler {

    private static final String BYTE_ORDER_MARK = "﻿";

    private FileSettler() {
    }

    static FileTally settle(Path file, LogOpener opener) throws SettlementException {
        FileTally.Accumulator tally = new FileTally.Accumulator();
        MessageDigest sha256 = newSha256();
        CountingInputStream counted;
        int lineNumber = 0;
        // try-with-resources closes the log on every path, including a bad line part-way through.
        // The raw bytes are hashed and counted as they are read, so the fingerprint and the
        // byte and line counts describe exactly what was settled, independently of the reader.
        // newDecoder() reports malformed UTF-8 instead of replacing it, so a corrupt file fails.
        try (InputStream log = opener.open(file);
             CountingInputStream counting = new CountingInputStream(new DigestInputStream(log, sha256));
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(counting, StandardCharsets.UTF_8.newDecoder()))) {
            counted = counting;
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (lineNumber == 1 && line.startsWith(BYTE_ORDER_MARK)) {
                    // Some editors start UTF-8 files with a byte-order mark. It marks the
                    // encoding; it is not part of the first driver's ID.
                    line = line.substring(BYTE_ORDER_MARK.length());
                }
                Trip trip = TripLineParser.parse(line);
                Integer earlierLine = tally.add(trip, lineNumber);
                if (earlierLine != null) {
                    throw new SettlementException(file, lineNumber, "trip " + trip.tripId()
                            + " already appears on line " + earlierLine + "; it would be paid twice");
                }
            }
        } catch (MalformedTripException e) {
            throw new SettlementException(file, lineNumber, e.getMessage());
        } catch (ArithmeticException e) {
            throw new SettlementException(file, lineNumber, "amount too large to settle without overflow");
        } catch (IOException e) {
            throw new SettlementException("could not read trip log " + file, e);
        }
        return tally.toTally(new FileTally.ReadStats(file, counted.lines(), counted.bytes(), sizeOnDisk(file),
                HexFormat.of().formatHex(sha256.digest())));
    }

    /** Read from the file system separately, after settling, so it can be compared with what was read. */
    private static long sizeOnDisk(Path file) throws SettlementException {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new SettlementException("could not read the size of trip log " + file, e);
        }
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
