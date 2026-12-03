package com.amalitech.odorides.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Finds the day's trip logs. */
public final class TripLogFiles {

    private static final String LOG_SUFFIX = ".log";

    private TripLogFiles() {
    }

    /** Every {@code *.log} file in {@code directory}, in name order, so runs are reproducible. */
    public static List<Path> list(Path directory) throws IOException {
        // Files.list holds a directory handle open until the stream is closed.
        try (Stream<Path> entries = Files.list(directory)) {
            return entries
                    .filter(path -> path.getFileName().toString().endsWith(LOG_SUFFIX))
                    .filter(Files::isRegularFile)
                    .sorted()
                    .toList();
        }
    }
}
