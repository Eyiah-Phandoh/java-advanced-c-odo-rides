package com.amalitech.odorides.io;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opens one trip log as raw bytes. The caller owns the returned stream and must close it,
 * normally with try-with-resources.
 *
 * <p>It returns bytes rather than text so the settlement can fingerprint exactly what it
 * read (for the audit trail) in a single pass. It is a functional interface so the way
 * files are opened can be swapped without touching settlement code. The stress harness uses
 * this to count logs opened and closed, with no global counters in production code.
 */
@FunctionalInterface
public interface LogOpener {

    InputStream open(Path file) throws IOException;

    /** Production opener: NIO.2. */
    static LogOpener nio() {
        return file -> Files.newInputStream(file);
    }
}
