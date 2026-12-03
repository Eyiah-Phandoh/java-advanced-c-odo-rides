package com.amalitech.odorides.domain;

/**
 * One trip from a day's log, with its fare in pesewas.
 *
 * <p>The interface is sealed, so the compiler knows every kind of trip. Code that treats
 * kinds differently uses a {@code switch} over {@code Trip} with no {@code default} branch.
 * When a new kind (for example deliveries) is added to {@code permits}, each of those
 * switches stops compiling until it has a rule for the new kind, so no place that needs a
 * change can be silently missed.
 */
public sealed interface Trip permits StandardTrip, PoolTrip {

    String driverId();

    String tripId();

    long farePesewas();

    /**
     * Checks that {@code trip}'s IDs and fare are valid. Each record also checks itself when it
     * is built; the parser calls this as well, so a new kind of trip whose record forgets to
     * validate is still checked before it can be paid.
     *
     * @throws IllegalArgumentException if an ID is malformed or the fare is negative
     */
    static void requireValid(Trip trip) {
        TripValidation.requireValid(trip.driverId(), trip.tripId(), trip.farePesewas());
    }
}
