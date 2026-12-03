import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.settlement.SettlementException;
import com.amalitech.odorides.settlement.SettlementJob;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Evidence for the settlement time limit (not part of the product). One trip log is made to
 * hang; the job must fail with that file's name shortly after its time limit, and the program
 * must exit.
 *
 * <pre>
 *   javac --release 21 -cp target/odo-rides.jar -d &lt;out&gt; evidence/review-fixes/TimeoutCheck.java
 *   java -cp target/odo-rides.jar;&lt;out&gt; TimeoutCheck interruptible   (or: stubborn)
 * </pre>
 *
 * "interruptible" hangs the way a blocked NIO read does: it stops when the worker is
 * interrupted. "stubborn" ignores interrupts completely, the worst case.
 */
public final class TimeoutCheck {

    private static final String HUNG_FILE = "trips_042_h17.log";

    public static void main(String[] args) throws InterruptedException {
        boolean stubborn = args.length > 0 && args[0].equals("stubborn");
        LogOpener hangOnOneFile = file -> file.getFileName().toString().equals(HUNG_FILE)
                ? new HangingStream(stubborn)
                : LogOpener.nio().open(file);
        SettlementJob job = new SettlementJob(Path.of("data"), 8, hangOnOneFile, Duration.ofSeconds(2));

        long start = System.nanoTime();
        try {
            job.run();
            System.out.println("UNEXPECTED: settlement finished");
        } catch (SettlementException e) {
            System.out.println("settlement failed as expected: " + e.getMessage());
        }
        System.out.printf("mode=%s, time limit 2s, failed after %.1fs%n",
                stubborn ? "stubborn" : "interruptible", (System.nanoTime() - start) / 1e9);
        System.out.println("main() returning; the JVM must now exit on its own");
    }

    /** A stream whose read never returns data. */
    private static final class HangingStream extends InputStream {

        private final boolean ignoreInterrupts;

        HangingStream(boolean ignoreInterrupts) {
            this.ignoreInterrupts = ignoreInterrupts;
        }

        @Override
        public int read() throws IOException {
            while (true) {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    if (!ignoreInterrupts) {
                        throw new InterruptedIOException("read interrupted");
                    }
                }
            }
        }
    }
}
