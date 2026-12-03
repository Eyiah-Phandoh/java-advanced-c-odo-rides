package com.amalitech.odorides.domain;

/** A pool ride: the fare is split between riders, and the driver's share differs from a standard ride. */
public record PoolTrip(String driverId, String tripId, long farePesewas) implements Trip {

    public PoolTrip {
        TripValidation.requireValid(driverId, tripId, farePesewas);
    }
}
