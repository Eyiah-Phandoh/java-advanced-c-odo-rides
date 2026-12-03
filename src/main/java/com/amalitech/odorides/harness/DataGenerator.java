package com.amalitech.odorides.harness;

import com.amalitech.odorides.io.TripLogFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * Regenerates the sample trip logs and {@code EXPECTED.txt}. It is seeded, so the output is
 * the same every time.
 *
 * <p>The expected totals are calculated here on purpose, independently of the settlement
 * code. A harness that reused the code under test would agree with that code's own mistakes.
 */
public final class DataGenerator {

    private static final int FILES = 150;
    private static final int RECORDS_PER_FILE = 60;
    private static final long SEED = 42;

    private final Path dataDirectory;

    public DataGenerator(Path dataDirectory) {
        this.dataDirectory = dataDirectory;
    }

    public void generate() throws IOException {
        Files.createDirectories(dataDirectory);
        // Same matching as the settlement (".log" in any case), so no stale log survives to be settled.
        for (Path oldLog : TripLogFiles.scan(dataDirectory).tripLogs()) {
            Files.delete(oldLog);
        }
        Random rnd = new Random(SEED);
        long expectedGrand = 0;
        long expectedPoolFares = 0;
        Set<String> expectedPoolNotes = new HashSet<>();
        for (int i = 0; i < FILES; i++) {
            StringBuilder sb = new StringBuilder();
            int hour = i % 15 + 6;
            for (int j = 0; j < RECORDS_PER_FILE; j++) {
                String driver = String.format("DRIVER_%02d", rnd.nextInt(12) + 1);
                String trip = String.format("T%03d-%02d", i + 1, j + 1);
                long fare = 1500 + rnd.nextInt(6000);
                if (rnd.nextInt(14) == 0) {
                    sb.append(driver).append(',').append(trip).append(",POOL,").append(fare).append('\n');
                    expectedGrand += fare * 70 / 100;
                    expectedPoolFares += fare;
                    expectedPoolNotes.add("Pool trip " + trip + " for " + driver + ": fare " + fare + ", driver share 70%");
                } else {
                    sb.append(driver).append(',').append(trip).append(",STANDARD,").append(fare).append('\n');
                    expectedGrand += fare * 80 / 100;
                }
            }
            Files.writeString(dataDirectory.resolve(String.format("trips_%03d_h%02d.log", i + 1, hour)), sb.toString());
        }
        Files.writeString(dataDirectory.resolve("EXPECTED.txt"),
                expectedGrand + "," + expectedPoolFares + "," + expectedPoolNotes.size() + "\n");
        System.out.println("Generated " + FILES + " files. Expected: grand total " + expectedGrand
                + ", pool fares " + expectedPoolFares + ", " + expectedPoolNotes.size() + " pool settlement notes.");
    }
}
