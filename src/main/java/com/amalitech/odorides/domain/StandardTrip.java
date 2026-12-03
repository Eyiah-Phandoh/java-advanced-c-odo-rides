package com.amalitech.odorides.domain;

/** A standard ride: one rider, one fare. */
public record StandardTrip(String driverId, String tripId, long farePesewas) implements Trip {

    public StandardTrip {
        TripValidation.requireValid(driverId, tripId, farePesewas);
    }
}
