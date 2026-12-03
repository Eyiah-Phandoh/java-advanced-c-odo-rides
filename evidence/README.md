# Evidence

Raw output from the provided stress harness and from the extra checks, captured at each step. Every
file starts with the commit or branch it came from, the exact command, and the date. Expected
answer (`data/EXPECTED.txt`): total **31,961,066** pesewas, pool fares **2,916,834**, **662** pool
notes.

## Before and after

`before/` is the original program (`289af4f`). `after/` is the final code (`5fc7610`). Same
harness, same commands, same machine.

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
| [`step5-packages/`](step5-packages/) | After splitting into packages: same results, same bad-input outcomes. `new-trip-type-compile-check.txt` shows that adding `DeliveryTrip` breaks the build at every rule. |
| [`step6-reconciliation-audit/`](step6-reconciliation-audit/) | The improvement: duplicate trips rejected, a deliberately re-introduced merge bug caught on clean data, and a sample audit file. |
| [`after/`](after/) | Final code, rerun with the same commands as `before/`. |

## Reproducing

From the repository root, after `mvn package`:

```bash
java -jar target/odo-rides.jar stress 200 16      # any runs / threads
java -jar target/odo-rides.jar run
```

The bad-input and audit checks are scripted, and only ever work on scratch copies:
[`step5-packages/reproduce-bad-input.sh`](step5-packages/reproduce-bad-input.sh) and
[`step6-reconciliation-audit/reproduce-audit-checks.sh`](step6-reconciliation-audit/reproduce-audit-checks.sh).
Each script's header says how to build the original program it compares against.

The handle counts were sampled in PowerShell while the harness ran:

```powershell
$p = Start-Process java -ArgumentList "-Xms2g","-Xmx2g","-jar","target\odo-rides.jar","stress","400","1" -PassThru -NoNewWindow
while (-not $p.HasExited) { $p.Refresh(); $p.HandleCount; Start-Sleep -Milliseconds 300 }
```

Timings and handle counts come from one Windows laptop (8 cores). They're indicative, not
benchmarks. Correctness results don't depend on the machine.
