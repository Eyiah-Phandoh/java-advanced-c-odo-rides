package com.amalitech.odorides.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Checks shared by every kind of trip, so no trip can exist with a malformed ID or a negative
 * fare.
 *
 * <p>IDs are restricted to letters, digits, {@code _} and {@code -}. Without this, an invisible
 * character (such as a byte-order mark or a stray space) makes {@code DRIVER_03} and
 * {@code "﻿DRIVER_03"} two different payees: one driver is underpaid and an unknown one is
 * paid, while every total still balances.
 */
final class TripValidation {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]+");

    private TripValidation() {
    }

    static void requireValid(String driverId, String tripId, long farePesewas) {
        requireId("driver id", driverId);
        requireId("trip id", tripId);
        if (farePesewas < 0) {
            throw new IllegalArgumentException("fare " + farePesewas + " is negative");
        }
    }

    private static void requireId(String what, String id) {
        Objects.requireNonNull(id, what);
        if (id.isEmpty()) {
            throw new IllegalArgumentException(what + " is blank");
        }
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException(what + " \"" + visible(id)
                    + "\" may contain only letters, digits, '_' and '-'");
        }
    }

    /** Shows invisible and non-ASCII characters as \\uXXXX, so the message reveals them. */
    private static String visible(String text) {
        StringBuilder out = new StringBuilder();
        text.chars().forEach(c -> {
            if (c >= 0x20 && c < 0x7F) {
                out.append((char) c);
            } else {
                out.append(String.format("\\u%04X", c));
            }
        });
        return out.toString();
    }
}
