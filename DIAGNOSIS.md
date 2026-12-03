# Diagnosis check-in: what the stress harness shows

These are observations from the **original, unmodified program** (commit `289af4f`), written
before any code change. The raw output is in [`evidence/before/`](evidence/before/). It's a working
list of what fails and where the cause is suspected to be, not the final report. The full ranked
diagnosis comes later in this file once the fixes are in.

Expected answer (`data/EXPECTED.txt`): grand total **31,961,066** pesewas, pool fares
**2,916,834**, **662** pool settlement notes.

## Harness results

| Command | Wrong | Crashed worker | Correct | Readers opened / closed |
|---|---|---|---|---|
| `stress 200 1`  | 0   | 0  | 200 | 30,000 / **0** |
| `stress 200 2`  | 200 | 14 | 0   | 30,000 / **0** |
| `stress 200 4`  | 200 | 42 | 0   | 30,000 / **0** |
| `stress 500 8`  | 499 | 78 | 1   | 75,000 / **0** |
| `stress 200 16` (run 1) | 199 | 40 | 1 | 30,000 / **0** |
| `stress 200 16` (run 2) | 200 | 32 | 0 | 30,000 / **0** |
| `stress 200 16` (run 3) | 200 | 27 | 0 | 30,000 / **0** |

`run` (the real job, 8 threads) printed 39 `ConcurrentModificationException` stack traces and then
reported **26,650,542** paid to drivers instead of 31,961,066. It still printed a clean-looking
report and exited normally.

## Observations, by how they fail

### Deterministic (every run, any thread count)
1. **Log readers are never closed.** Opened grows by 150 per run, closed stays at 0, even on one
   thread with correct totals. `processFile` opens a `BufferedReader` with no try-with-resources and
   no `close()`. Sampling the process showed **OS file handles climbing to 25,651** during a
   single-threaded run ([`os-file-handles-1-thread.txt`](evidence/before/os-file-handles-1-thread.txt)).
   They only drop when GC happens to run. This fits "after a while it starts failing to read new
   trip files": whether a run hits the OS file limit depends on GC timing, so it *looks*
   intermittent even though the leak itself never misses.
2. **Unknown trip types are silently ignored.** `processFile` only checks `"STANDARD"` and
   `"POOL"` with no `else`, so any other type (such as the coming deliveries) adds **0** and raises
   nothing. This is from reading the code; the sample data has no other types to trigger it.
3. **A malformed line kills the rest of its file.** `split`/`parseLong` problems throw
   unchecked exceptions that are not caught (only `IOException` is). Also from reading the code;
   the sample data is clean.

### Only under load (more than one worker thread); intermittent, different every run
4. **Earnings totals are wrong without any crash.** Many runs with *no* crashed worker are still
   wrong (for example `stress-16-threads-run1.txt`, `run 2: grand 31881478`, pool fares exactly right). `totals` is a plain
   `HashMap` updated with `getOrDefault` then `put` from many threads. Two threads read the same old
   value and one update is lost. A concurrent `HashMap` resize can also lose whole entries. Nothing
   reports it, so this is the silent one.
5. **Pool fares come out short.** `poolFares = poolFares + value` is a read-modify-write on a plain
   `long` across threads, so updates are lost even when no worker crashes (for example
   `stress-16-threads-run2.txt`, `run 2: pool fares 2906006`).
6. **Pool settlement notes are lost and workers crash.** `addWarning` loops over a shared
   `ArrayList` while other threads `add` to it, so `ConcurrentModificationException` is thrown
   (this is the "worker thread crashed" count). Concurrent `add` calls also overwrite each other:
   runs with no crash still report anywhere from 235 to 622 notes instead of 662.
7. **A crashed worker silently drops the rest of its file.** Tasks go in through `execute()`, so
   the exception dies with the thread. The pool starts a replacement thread, and `tally` returns
   partial totals as if all was well. Runs with a crash are the worst ones (for example
   `stress-16-threads-run1.txt`, `run 3: grand 16470155`, about half the real figure).

### Why it's intermittent and only appears when busy
Every failure in 4–7 is a race: whether it happens depends on how the OS schedules threads, so
each run is different. With one thread there's no interleaving and the totals are always right.
That's why it "works most days" and why hand spot-checks sometimes pass. More files and more
threads (a busy day) mean more overlap and more lost updates.

### Also noted, not yet confirmed as causing failures
- `awaitTermination(1, MINUTES)`'s return value is ignored. If a busy day ever ran past a minute,
  totals would be read while workers were still writing.
- `addWarning` scans the whole list for duplicates on every pool trip, which gets slower as the
  list grows.
- `FileReader` (`java.io`) is used instead of NIO.2 `Files.newBufferedReader`.
- Earnings are computed per trip with integer division (`fare * 80 / 100`), truncating. This is
  how the expected answer is defined, so it has to stay exactly as is.

## Early view on risk
The most dangerous for Odo is **#4, the earnings map race**. It produces wrong driver pay with no
crash, no stack trace and no change in the report's format, so nothing tells finance the payout is
wrong. Crashes (#6, #7) at least leave a trace. The silent loss of an unknown trip type (#2) is the
same class of risk and is next in line, because deliveries are about to launch.
