package com.amalitech.odorides.io;

import java.io.Serial;

/** A trip log line that cannot be turned into a trip. The message says what is wrong with it. */
public final class MalformedTripException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public MalformedTripException(String problem) {
        super(problem);
    }
}
