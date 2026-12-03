package com.amalitech.odorides.settlement;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Counts the raw bytes and newline characters that pass through it. The counts are taken from
 * the bytes themselves, independently of the reader that splits the text into lines, so the
 * reconciliation can compare the two. Used by one worker thread only.
 */
final class CountingInputStream extends FilterInputStream {

    private long bytes;
    private long newlines;
    private int lastByte = -1;

    CountingInputStream(InputStream in) {
        super(in);
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b != -1) {
            count(b);
        }
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int read = super.read(buffer, offset, length);
        for (int i = 0; i < read; i++) {
            count(buffer[offset + i] & 0xFF);
        }
        return read;
    }

    @Override
    public long skip(long n) throws IOException {
        // Skipped bytes would go uncounted, so skipping is done by reading.
        byte[] discard = new byte[(int) Math.min(n, 8192)];
        long skipped = 0;
        while (skipped < n) {
            int read = read(discard, 0, (int) Math.min(discard.length, n - skipped));
            if (read == -1) {
                break;
            }
            skipped += read;
        }
        return skipped;
    }

    private void count(int b) {
        bytes++;
        if (b == '\n') {
            newlines++;
        }
        lastByte = b;
    }

    long bytes() {
        return bytes;
    }

    /** Lines in the bytes read: each newline ends one, and a final line may lack its newline. */
    long lines() {
        return newlines + (bytes > 0 && lastByte != '\n' ? 1 : 0);
    }
}
