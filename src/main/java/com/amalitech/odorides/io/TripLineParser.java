package com.amalitech.odorides.io;

import com.amalitech.odorides.domain.PoolTrip;
import com.amalitech.odorides.domain.StandardTrip;
import com.amalitech.odorides.domain.Trip;

/**
 * Turns one log line, {@code driver,trip,type,fare}, into a {@link Trip}.
 *
 * <p>This is the one place where trip kinds are matched by text, so the compiler cannot
 * check it. To keep it safe, any type without a case here is rejected loudly; it is never
 * skipped or settled as zero.
 */
public final class TripLineParser {

    private static final int FIELD_COUNT = 4;

    private TripLineParser() {
    }

    public static Trip parse(String line) throws MalformedTripException {
        String[] fields = line.split(",", -1);
        if (fields.length != FIELD_COUNT) {
            throw new MalformedTripException("expected driver,trip,type,fare but found \"" + line + "\"");
        }
        String driverId = fields[0];
        String tripId = fields[1];
        String type = fields[2];
        long fare = parseFare(fields[3]);
        try {
            Trip trip = switch (type) {
                case "STANDARD" -> new StandardTrip(driverId, tripId, fare);
                case "POOL" -> new PoolTrip(driverId, tripId, fare);
                default -> throw new MalformedTripException(
                        "unknown trip type \"" + type + "\": there is no settlement rule for it");
            };
            // Checked here too, so a new kind of trip is validated even if its record forgets.
            Trip.requireValid(trip);
            return trip;
        } catch (IllegalArgumentException invalidTrip) {
            throw new MalformedTripException(invalidTrip.getMessage());
        }
    }

    private static long parseFare(String raw) throws MalformedTripException {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new MalformedTripException("fare \"" + raw + "\" is not a whole number of pesewas");
        }
    }
}
