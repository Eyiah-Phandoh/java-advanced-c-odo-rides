package com.amalitech.odorides.harness;

import com.amalitech.odorides.io.LogOpener;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wraps another {@link LogOpener} and counts logs opened and closed, so the stress harness
 * can prove that no trip log is leaked. The counters are atomics because many worker
 * threads open and close logs at once.
 */
final class CountingLogOpener implements LogOpener {

    private final LogOpener delegate;
    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();

    CountingLogOpener(LogOpener delegate) {
        this.delegate = delegate;
    }

    @Override
    public InputStream open(Path file) throws IOException {
        InputStream stream = delegate.open(file);
        opened.incrementAndGet();
        return new FilterInputStream(stream) {
            private final AtomicBoolean alreadyClosed = new AtomicBoolean();

            @Override
            public void close() throws IOException {
                // close() may legitimately be called more than once (for example by a
                // wrapping reader and by try-with-resources). Count the log once.
                if (alreadyClosed.compareAndSet(false, true)) {
                    closed.incrementAndGet();
                }
                super.close();
            }
        };
    }

    int opened() {
        return opened.get();
    }

    int closed() {
        return closed.get();
    }
}
