# Evidence

Raw output from the provided stress harness and from the extra checks, captured at each step. Every
file starts with the commit or branch it came from, the exact command, and the date. Expected
answer (`data/EXPECTED.txt`): total **31,961,066** pesewas, pool fares **2,916,834**, **662** pool
notes.

## Before and after

`before/` is the original program (`289af4f`) run through the original harness. `after/` is the
final code (`d908c5f`) run through the packaged harness, with the same commands on the same
machine. The packaged harness makes the same three comparisons against `EXPECTED.txt` and prints
the same lines, with one difference in meaning: "crashed" used to mean "a worker died and the run
carried on"; now a worker failure aborts the run, so "crashed" means "the run aborted", and such a
run also counts as wrong. See the "Stress harness changes" section of [`DESIGN.md`](../DESIGN.md).

| Harness command | Before: wrong / crashed / correct | After: wrong / crashed / correct |
|---|---|---|
| `stress 200 1` | 0 / 0 / 200 | 0 / 0 / 200 |
| `stress 200 2` | **200** / 14 / 0 | 0 / 0 / 200 |
| `stress 200 4` | **200** / 42 / 0 | 0 / 0 / 200 |
| `stress 500 8` | **499** / 78 / 1 | 0 / 0 / 500 |
| `stress 200 16`, run 1 | **199** / 40 / 1 | 0 / 0 / 200 |
| `stress 200 16`, run 2 | **200** / 32 / 0 | 0 / 0 / 200 |
| `stress 200 16`, run 3 | **200** / 27 / 0 | 0 / 0 / 200 |
| `stress 200 64` | not run | 0 / 0 / 200 |
| `stress 2000 16` (soak) | not run | 0 / 0 / 2,000 |

| Other measure | Before | After |
|---|---|---|
| Readers opened / closed, `stress 200 16` | 30,000 / **0** | 30,000 / 30,000 |
| Readers opened / closed, soak | not run | 300,000 / 300,000 |
| Peak OS file handles, `stress 400 1` | **25,651** | 325, flat |
| `run` (8 threads) | 39 crash traces, total **26,650,542**, exit code 0 | 31,961,066; stdout identical to the reference, byte for byte |

Across all of `after/`: **3,900 settlements, 0 wrong, 0 crashed**, and every reader closed.

## Folders

| Folder | What it shows |
|---|---|
| [`before/`](before/) | The original's failures, committed before any code change (`062505e`). `run-1-thread-reference.txt` is the correct report, produced by the original with only `tally(8)` changed to `tally(1)` in a scratch copy. |
| [`step2-reader-leak/`](step2-reader-leak/) | After try-with-resources: readers opened equals closed, handles flat at about 320. Totals still wrong, as expected at that point. |
| [`step3-shared-state/`](step3-shared-state/) | After confining state to each file: 0 wrong at 1–64 threads plus a 2,000-run soak. `thread-scaling.txt` shows it's still parallel. |
| [`step4-failure-propagation/`](step4-failure-propagation/) | Bad input in scratch copies (unknown type, bad fare, missing field, negative fare, invalid UTF-8): the original pays a wrong total with exit code 0; the fix aborts with file and line. |
| [`step5-packages/`](step5-packages/) | After splitting into packages: same results, same bad-input outcomes. Its `new-trip-type-compile-check.txt` is from that commit, so its line numbers are out of date; the current check is in `after/`. |
| [`step6-reconciliation-audit/`](step6-reconciliation-audit/) | The improvement: duplicate trips rejected, a deliberately re-introduced merge bug caught on clean data, and a sample audit file. |
| [`review-fixes/`](review-fixes/) | Fixes from two independent reviews: an upper-case `.LOG` file that my refactor had started skipping (now settled, and unsettled files listed in the audit); a time limit, shown failing a hung read in about 2 s where the previous version was still hanging after 60 s; each reconciliation check shown catching a fault injected for it; driver IDs with a byte-order mark or invisible characters, which split one driver into two payees (`driver-ids.txt`); and three smaller fixes (`smaller-fixes.txt`). |
| [`after/`](after/) | Final code, rerun with the same commands as `before/`, plus thread scaling (3 samples each) and the delivery compile check, including what the compiler does *not* check. |

## Reproducing

From the repository root, after `mvn package`:

```bash
java -jar target/odo-rides.jar stress 200 16      # any runs / threads
java -jar target/odo-rides.jar run
```

The bad-input, duplicate-trip and reconciliation checks are scripted, and only ever work on
scratch copies:
- [`step5-packages/reproduce-bad-input.sh`](step5-packages/reproduce-bad-input.sh)
- [`step6-reconciliation-audit/reproduce-audit-checks.sh`](step6-reconciliation-audit/reproduce-audit-checks.sh)
- [`review-fixes/reproduce-reconciliation-checks.sh`](review-fixes/reproduce-reconciliation-checks.sh)

The time-limit and short-read checks are small Java programs, with their run commands in their
headers: [`TimeoutCheck.java`](review-fixes/TimeoutCheck.java) and
[`ShortReadCheck.java`](review-fixes/ShortReadCheck.java). Each script's header says how to build
the original program it compares against.

The handle counts were sampled in PowerShell while the harness ran:

```powershell
$p = Start-Process java -ArgumentList "-Xms2g","-Xmx2g","-jar","target\odo-rides.jar","stress","400","1" -PassThru -NoNewWindow
while (-not $p.HasExited) { $p.Refresh(); $p.HandleCount; Start-Sleep -Milliseconds 300 }
```

Timings and handle counts come from one Windows laptop (8 cores). They're indicative, not
benchmarks. Correctness results don't depend on the machine.

Not reproduced: an actual "Too many open files" failure under a low descriptor limit. That needs
a Linux JVM, for example under `ulimit -n 256`. The leak itself is shown directly by the reader
counters and the handle counts.
