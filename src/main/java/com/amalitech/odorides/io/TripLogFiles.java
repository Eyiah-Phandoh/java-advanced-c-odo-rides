package com.amalitech.odorides.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Finds the day's trip logs. */
public final class TripLogFiles {

    private static final String LOG_SUFFIX = ".log";

    private TripLogFiles() {
    }

    /**
     * What is in a trip log folder.
     *
     * @param tripLogs   every {@code *.log} file, in name order, so runs are reproducible
     * @param otherFiles every other regular file, which is not settled. It is reported in the
     *                   audit, so a misnamed trip log is visible instead of silently unpaid.
     */
    public record Listing(List<Path> tripLogs, List<Path> otherFiles) {

        public Listing {
            tripLogs = List.copyOf(tripLogs);
            otherFiles = List.copyOf(otherFiles);
        }
    }

    /**
     * Lists {@code directory}. The {@code .log} suffix is matched ignoring case, so
     * {@code TRIPS_150.LOG} is settled on every operating system. The original job's glob
     * matched it on Windows only by accident of the file system.
     */
    public static Listing scan(Path directory) throws IOException {
        List<Path> tripLogs = new ArrayList<>();
        List<Path> otherFiles = new ArrayList<>();
        // Files.list holds a directory handle open until the stream is closed.
        try (Stream<Path> entries = Files.list(directory)) {
            entries.filter(Files::isRegularFile)
                    .sorted()
                    .forEach(file -> (isTripLog(file) ? tripLogs : otherFiles).add(file));
        }
        return new Listing(tripLogs, otherFiles);
    }

    private static boolean isTripLog(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(LOG_SUFFIX);
    }
}
