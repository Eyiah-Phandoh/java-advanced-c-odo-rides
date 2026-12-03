# Defect report

This is the written diagnosis of the original settlement job (commit `289af4f`): what was wrong, the
root cause, why it failed only some of the time, and what each defect risks for Odo, ranked by that
risk. My first observations, committed before any code changed, are in [`DIAGNOSIS.md`](DIAGNOSIS.md),
the check-in. That file is kept exactly as committed, so its note that the full diagnosis "comes
later in this file" is out of date: this document is that diagnosis. The figures quoted here come
from [`evidence/`](evidence/README.md).

## The most dangerous defect: lost driver earnings (#1)

Odo exists to pay drivers correctly, and wrong pay is the fastest way to lose them. The earnings
race is the one defect that is **frequent, takes money from drivers, and leaves no trace**. With two
or more threads it was wrong on 199 or 200 of every 200 runs (499 of 500 at 8 threads). Many of
those runs had no crash and no error at all, for example a total of 31,881,478 instead of
31,961,066 with the pool figures exactly right. A crash gets noticed; a slightly low number gets
paid. It also gets worse as Odo grows, because more trips and more threads mean more collisions.
That's why finance ended up checking every payout by hand.

## Defects, ranked by risk

| # | Defect | Root cause | Why it's intermittent | Risk to Odo |
|---|---|---|---|---|
| 1 | Driver earnings lost | Worker threads update a shared `HashMap` with `get` then `put`, a read-modify-write with no synchronisation. Two threads read the same value and one write is lost. When two threads add a driver for the first time into the same empty slot of the map, one of the two new entries can be overwritten. (With 12 drivers the default map never resizes, so resizing isn't a cause here.) `final` only fixes the reference, not the map. | It depends on two threads hitting the same driver at the same instant, so it changes with OS scheduling. One thread never fails; busier days fail more. | **Drivers silently underpaid**, nearly every busy run |
| 2 | Failures hidden, partial report printed | Tasks go in with `execute()`, so a worker's exception dies with its thread and the rest of that file is skipped. `IOException` is caught, printed and the file skipped. The job then prints whatever totals it has and exits 0. | It only matters when something else fails (#3, #4, #7), and most of those are themselves timing-dependent. | Turns every crash or unreadable file into a **clean-looking but wrong report** |
| 3 | Unknown trip types and bad fares settled silently | `if STANDARD … else if POOL …` with no `else`: any other type earns 0. Negative fares are accepted and reduce pay. Malformed lines throw, which then hits #2. | Not intermittent, but hidden: it happens every time such a line exists, and the sample data has none. | **Every delivery paid 0** the day deliveries launch, the "silently wrong for a week" the founder described |
| 4 | Trip log readers never closed | No try-with-resources or `close()`, so each reader holds an OS file handle until the garbage collector reclaims it and the JDK's cleaner closes it. | The leak happens on every run (0 of 30,000 closed). One day's run opens 150 files, but handles pile up across every run in the same process: they reached 25,651 over 400 settlements in one JVM. A long-running process (a scheduler that runs the job in-process, or repeated runs on a busy day) therefore hits the OS limit (1,024 is a common Linux default) at a moment set by GC timing, so it looks random. | After a while the job **can't open new trip files**, and through #2 those files are dropped from pay |
| 5 | A trip logged twice is paid twice *(found while building the improvement)* | Nothing checks that a trip ID appears only once, within a file or across files. | Not intermittent: it happens whenever a log is delivered twice or a trip is double-logged. | **Driver overpaid** with no warning: 3,410 pesewas in the test |
| 6 | Driver IDs not checked *(found by an independent review)* | Any text before the first comma becomes the payee. A UTF-8 byte-order mark at the start of a file, a stray space or an invisible character makes `DRIVER_03` and a look-alike two different payees. | Not intermittent: it happens whenever an editor or upstream system adds such a character. | **The real driver is underpaid and an unknown payee is paid**, while every total still balances, so no reconciliation can notice (3,410 pesewas in the test) |
| 7 | Pool notes list crashes workers | A shared `ArrayList` is scanned while other threads `add` to it, causing `ConcurrentModificationException`. Concurrent `add`s also overwrite each other. Racing `add`s during the list's growth can throw `ArrayIndexOutOfBoundsException`, and the scan-then-add duplicate check can let the same note in twice. Only the first two were seen in testing. | Depends on thread timing. Notes came out anywhere from 235 to 622 instead of 662. | Worker crashes (which feed #2), and an incomplete pool report |
| 8 | Pool fares lost | `poolFares = poolFares + value` on a plain `long` across threads: the same lost-update problem as #1, with no visibility guarantee. | Thread timing, as in #1. | Pool report is short. Driver pay isn't directly affected. |
| 9 | `awaitTermination` result ignored | If the 1-minute timeout expires, the totals are read while workers are still writing. | Only on a run longer than a minute. Not seen yet, but reachable as data grows. | Wrong totals on the very largest days |

Minor: `FileReader` decodes with the platform's default charset, so the same file could be read
differently on two servers.

**Why this order.** #2 ranks just below #1 because it multiplies every other defect: any failure
becomes a clean-looking wrong report. #3 ranks above #4 because it is certain to fire, silently, on
a known date (the delivery launch), while #4 needs a process to accumulate thousands of handles
and, when it fails, at least prints "could not read" before #2 hides the damage. #5 and #6 pay
the wrong amount to the wrong person, but each needs an upstream mistake to trigger it. #7 to #9
crash workers or spoil the pool report rather than driver pay directly.

## Why the failures only appeared under load

Defects 1, 7 and 8 are data races. They need two threads touching the same data at the same moment.
With one thread the job is always right, which is why it "works most days" and why spot-checks
sometimes pass. More files and more threads, in other words a busy day, mean more overlap and
more lost updates. Defect 4 builds up over a run and fails at a moment set by the garbage
collector. Defect 2 is what let all of them reach the report without anyone noticing.

## How each was fixed

| # | Fix | Commit |
|---|---|---|
| 1, 7, 8, 9 | Each file is settled into its own immutable result on one worker; results come back through `invokeAll` and are merged after all workers finish, so workers share no state | `d5e58cb` |
| 2 | Worker failures are rethrown on the main thread; the job prints no report and exits with code 1 | `d5e58cb`, `2984426` |
| 3 | Every line is validated; unknown types are rejected; trip kinds became a sealed type, so a new kind breaks the build until it has rules | `2984426`, `28c5905` |
| 4 | NIO.2 with try-with-resources: every log is closed on every path | `f1ff987` |
| 5 | Duplicate trip IDs are rejected, naming both locations | `5fc7610` |
| 6 | Driver and trip IDs may contain only letters, digits, `_` and `-`, checked for every parsed trip; a byte-order mark at the start of a file is stripped | `f736857` |
| 9 | The run now has a time limit; a trip log that never finishes fails the run with its name instead of hanging payroll | `43d4966` |

Owned up: during the refactor I introduced a regression of my own. Trip logs were matched by a
case-sensitive `.log`, so `TRIPS_150.LOG` would have been silently skipped. An independent review
caught it, and it was fixed in `46c5c1a`: matching now ignores case, and the audit names every file
in the folder that was not settled.

Rounding (the driver's share truncated per trip) and the report format were deliberately kept
exactly as they were. How and why the fixes were built this way is in [`DESIGN.md`](DESIGN.md).
