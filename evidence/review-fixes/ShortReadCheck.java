import com.amalitech.odorides.io.LogOpener;
import com.amalitech.odorides.settlement.SettlementException;
import com.amalitech.odorides.settlement.SettlementJob;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Evidence for the "bytes read = trip log sizes on disk" check (not part of the product).
 * One trip log is handed to the settlement cut off after its first 10 lines, as a truncated
 * copy or a file still being written would be. Every line that is read is valid, so nothing
 * else notices; the size check must.
 *
 * <pre>
 *   javac --release 21 -cp target/odo-rides.jar -d &lt;out&gt; evidence/review-fixes/ShortReadCheck.java
 *   java -cp target/odo-rides.jar;&lt;out&gt; ShortReadCheck
 * </pre>
 */
public final class ShortReadCheck {

    private static final String SHORT_FILE = "trips_042_h17.log";

    public static void main(String[] args) throws Exception {
        LogOpener cutShort = file -> {
            InputStream full = LogOpener.nio().open(file);
            if (!file.getFileName().toString().equals(SHORT_FILE)) {
                return full;
            }
            try (full) {
                byte[] bytes = full.readAllBytes();
                int end = 0;
                for (int lines = 0; lines < 10; end++) {
                    if (bytes[end] == '\n') {
                        lines++;
                    }
                }
                return new ByteArrayInputStream(Arrays.copyOf(bytes, end));
            }
        };
        try {
            new SettlementJob(Path.of("data"), 8, cutShort).run();
            System.out.println("NOT CAUGHT: settlement finished");
        } catch (SettlementException e) {
            System.out.println("caught: " + e.getMessage());
        }
    }
}
