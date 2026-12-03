package com.amalitech.odorides.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opens one trip log for reading. The caller owns the returned reader and must close it,
 * normally with try-with-resources.
 *
 * <p>It is a functional interface so the way files are opened can be swapped without
 * touching settlement code. The stress harness uses this to count readers opened and
 * closed, with no global counters in production code.
 */
@FunctionalInterface
public interface LogOpener {

    BufferedReader open(Path file) throws IOException;

    /** Production opener: NIO.2, strict UTF-8, so a corrupt file fails instead of being half-read. */
    static LogOpener utf8() {
        return file -> Files.newBufferedReader(file, StandardCharsets.UTF_8);
    }
}
