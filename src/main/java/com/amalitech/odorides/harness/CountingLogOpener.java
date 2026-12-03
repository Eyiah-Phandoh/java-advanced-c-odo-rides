package com.amalitech.odorides.harness;

import com.amalitech.odorides.io.LogOpener;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wraps another {@link LogOpener} and counts readers opened and closed, so the stress
 * harness can prove that no trip log is leaked. The counters are atomics because many
 * worker threads open and close logs at once.
 */
final class CountingLogOpener implements LogOpener {

    private final LogOpener delegate;
    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();

    CountingLogOpener(LogOpener delegate) {
        this.delegate = delegate;
    }

    @Override
    public BufferedReader open(Path file) throws IOException {
        BufferedReader reader = delegate.open(file);
        opened.incrementAndGet();
        return new BufferedReader(reader) {
            @Override
            public void close() throws IOException {
                closed.incrementAndGet();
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
