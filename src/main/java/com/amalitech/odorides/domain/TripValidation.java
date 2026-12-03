package com.amalitech.odorides.domain;

import java.util.Objects;

/** Checks shared by every kind of trip, so no trip can exist with missing IDs or a negative fare. */
final class TripValidation {

    private TripValidation() {
    }

    static void requireValid(String driverId, String tripId, long farePesewas) {
        Objects.requireNonNull(driverId, "driverId");
        Objects.requireNonNull(tripId, "tripId");
        if (driverId.isBlank()) {
            throw new IllegalArgumentException("driver id is blank");
        }
        if (tripId.isBlank()) {
            throw new IllegalArgumentException("trip id is blank");
        }
        if (farePesewas < 0) {
            throw new IllegalArgumentException("fare " + farePesewas + " is negative");
        }
    }
}
