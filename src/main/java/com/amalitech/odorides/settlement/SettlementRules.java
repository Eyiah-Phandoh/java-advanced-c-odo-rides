package com.amalitech.odorides.settlement;

import com.amalitech.odorides.domain.PoolTrip;
import com.amalitech.odorides.domain.StandardTrip;
import com.amalitech.odorides.domain.Trip;

/**
 * How much of each fare the driver keeps.
 *
 * <p>The switch over the sealed {@link Trip} has no {@code default}. Adding a new kind of
 * trip makes this class fail to compile until its share is decided here.
 */
public final class SettlementRules {

    public static final int STANDARD_DRIVER_PERCENT = 80;
    public static final int POOL_DRIVER_PERCENT = 70;

    private SettlementRules() {
    }

    /**
     * The driver's share of one trip in whole pesewas, truncated per trip. That is how Odo has
     * always settled, and the expected totals depend on it.
     *
     * @throws ArithmeticException if a corrupt fare is so large the share would overflow
     */
    public static long driverShare(Trip trip) {
        int percent = switch (trip) {
            case StandardTrip standard -> STANDARD_DRIVER_PERCENT;
            case PoolTrip pool -> POOL_DRIVER_PERCENT;
        };
        return Math.multiplyExact(trip.farePesewas(), percent) / 100;
    }

    /** The settlement note recorded for every pool trip, for the pool report. */
    public static String poolNote(PoolTrip pool) {
        return "Pool trip " + pool.tripId() + " for " + pool.driverId() + ": fare " + pool.farePesewas()
                + ", driver share " + POOL_DRIVER_PERCENT + "%";
    }
}
