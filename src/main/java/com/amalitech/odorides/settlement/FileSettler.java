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
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Settles one trip log. This is the unit of work each worker thread runs. */
final class FileSettler {

    private FileSettler() {
    }

    static FileTally settle(Path file, LogOpener opener) throws SettlementException {
        FileTally.Accumulator tally = new FileTally.Accumulator();
        MessageDigest sha256 = newSha256();
        int lineNumber = 0;
        // try-with-resources closes the log on every path, including a bad line part-way through.
        // The bytes are hashed as they are read, so the fingerprint is of exactly what was settled.
        // newDecoder() reports malformed UTF-8 instead of replacing it, so a corrupt file fails.
        try (InputStream log = opener.open(file);
             BufferedReader reader = new BufferedReader(new InputStreamReader(
                     new DigestInputStream(log, sha256), StandardCharsets.UTF_8.newDecoder()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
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
        return tally.toTally(file, lineNumber, HexFormat.of().formatHex(sha256.digest()));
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
