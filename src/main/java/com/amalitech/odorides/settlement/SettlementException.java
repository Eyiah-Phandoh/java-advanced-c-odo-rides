package com.amalitech.odorides.settlement;

import java.io.Serial;
import java.nio.file.Path;

/**
 * The day's trips cannot be settled exactly. The job stops rather than pay drivers from
 * partial or guessed data. The message says which file and line, and why.
 */
public final class SettlementException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public SettlementException(String message) {
        super(message);
    }

    public SettlementException(String message, Throwable cause) {
        super(message, cause);
    }

    public SettlementException(Path file, int line, String problem) {
        super(file + ", line " + line + ": " + problem);
    }
}
