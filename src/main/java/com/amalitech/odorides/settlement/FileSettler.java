package com.amalitech.odorides.settlement;

import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.io.MalformedTripException;
import com.amalitech.odorides.io.TripLineParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;

/** Settles one trip log. This is the unit of work each worker thread runs. */
final class FileSettler {

    private FileSettler() {
    }

    static FileTally settle(Path file, LogOpener opener) throws SettlementException {
        FileTally.Accumulator tally = new FileTally.Accumulator();
        int lineNumber = 0;
        // try-with-resources closes the log on every path, including a bad line part-way through.
        try (BufferedReader reader = opener.open(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                tally.add(TripLineParser.parse(line));
            }
        } catch (MalformedTripException e) {
            throw new SettlementException(file, lineNumber, e.getMessage());
        } catch (ArithmeticException e) {
            throw new SettlementException(file, lineNumber, "amount too large to settle without overflow");
        } catch (IOException e) {
            throw new SettlementException("could not read trip log " + file, e);
        }
        return tally.toTally();
    }
}
