# Design notes

The key decisions behind the corrected settlement job, the alternatives I turned down, and how
deliveries can be added without the totals going silently wrong. Defect numbers refer to
[`DEFECT-REPORT.md`](DEFECT-REPORT.md). The proof is in [`evidence/`](evidence/README.md).

```
com.amalitech.odorides
├── domain       sealed Trip = StandardTrip | PoolTrip (immutable records)
├── io           LogOpener, TripLogFiles, TripLineParser (text -> Trip)
├── settlement   SettlementJob, FileSettler, FileTally, SettlementRules, SettlementResult
├── audit        AuditTrail
├── report       SettlementReport (the unchanged earnings report)
└── harness      StressHarness, CountingLogOpener, DataGenerator
```

## 1. Concurrency: each worker keeps its own state instead of sharing it

Each trip log is settled on one worker into its own immutable `FileTally`. The tallies come back
through `invokeAll` and `Future.get`, and are merged on the calling thread once every file is done.
While the workers run they share no mutable state, so no update can be lost. `Future.get` also
guarantees the merging thread sees everything a worker wrote.

The run has a **time limit** (10 minutes by default; a normal day takes under a second). Files still
running at the limit are cancelled and the run fails naming the first one, so a hung read can't
stall payroll with no alert (#9). This is the one place I don't use try-with-resources on purpose:
`ExecutorService.close()` waits with no limit, which would bring the hang back. Instead the job calls
`shutdownNow()`, allows a short grace period, and runs workers as daemon threads, so even a read that
ignores interrupts can't keep the program alive.

I chose this over:
- **Per-file tallies merged under a lock.** This would be just as correct, with little contention,
  since each file takes the lock only once. It is essentially this design with the merge moved
  inside the workers. I prefer merging after the workers finish, because then no lock exists at all
  and there's nothing to get wrong later. The difference is clarity, not speed. A lock around every
  *record*, as a quick fix to the original would do, would make the job effectively single-threaded.
- **`ConcurrentHashMap.merge` with `LongAdder`.** This is correct too, but correctness then depends
  on every future edit using only atomic operations. One `get`-then-`put` brings back #1.
  Confinement doesn't depend on that discipline.
- **Virtual threads.** They put no limit on concurrency by themselves. A `Semaphore` could add one,
  but a fixed pool already gives that cap, so open file handles are bounded (#4) with less code.
  The work is tiny files, not thousands of blocking calls, so virtual threads gain nothing here.

It is still parallel, though the gain is modest because each file is only 60 lines: on the final
code, 8 threads are about 2x faster than 1 thread (1.5x in an earlier, noisier run)
([`thread-scaling.txt`](evidence/after/thread-scaling.txt), 3 samples each).

## 2. Errors: stop the whole settlement instead of skipping bad data

Any problem aborts the day: a malformed line, an unknown trip type, a negative or non-numeric fare,
an unreadable or hung file, overflow, a duplicate trip, or a failed reconciliation check. The job
prints the file, line and reason, prints **no report**, and exits with code 1. This is payroll: a
partial report looks exactly like a correct one, which is what made the old job untrustworthy (#2).
A delay while someone fixes the input is cheaper than a driver silently underpaid. Checked
exceptions force every caller to handle failure, and `Math.multiplyExact` and `addExact` turn a
corrupt, huge fare into an error instead of a plausible wrong number.

Every trip is validated in one shared place, `TripValidation`. Each record calls it when it is
built, and the parser calls `Trip.requireValid` on every trip it produces. So a new kind of trip
whose record forgets to validate is still checked before it can be paid (#6).

A known simplification: after one file fails, `invokeAll` still lets the other files finish before
the job aborts. With 150 small files that costs well under a second, so I kept the simpler code over
cancelling the rest early.

### Assumptions to confirm with finance

These are rules I chose because they're the safe default. Each one can stop the day's payroll, so
each needs the business's confirmation.

| Rule | Why | If finance says otherwise |
|---|---|---|
| A negative fare is rejected | The original quietly subtracted it from pay | Make refunds their own trip kind with their own rule (section 3 makes that safe) |
| A line must have exactly 4 fields | The original ignored extra fields, which could hide a format change | Relax `TripLineParser` to accept extra fields |
| A trip ID is unique across the whole day | A repeated ID was paid twice | Narrow the check (for example to the same driver and fare) |
| One bad line stops the whole day | Partial pay looks like correct pay | Add a quarantine list that a person must sign off before paying |
| `.log` is matched ignoring case; other files are listed in the audit but not settled | The same behaviour on every server; nothing is skipped invisibly | Require a manifest of expected files from upstream |
| Driver and trip IDs may contain only letters, digits, `_` and `-` | An invisible character silently made a second payee (#6) | Widen the pattern in `TripValidation` (one place) |

## 3. Trip kinds: a sealed type and switches with no `default`

`Trip` is a `sealed interface` that permits two records. Every place that treats kinds differently
switches over `Trip` with **no `default`**: the driver's share in `SettlementRules`, and the pool
bookkeeping in `FileTally`. The compiler knows every kind, so a switch that misses one won't compile.
The "no `default`" rule is a convention; nothing enforces it yet (see "Next step").

I chose this over:
- **String compares.** That is exactly what silently paid unknown types 0 (#3).
- **An enum with a percentage.** Deliveries are "settled with their own rules" and may need their
  own fields, such as a distance or a fee. A record can carry those; an enum constant can't.
- **An abstract method on each trip class.** It would scatter the money rules across the domain
  types. I wanted them in one class that finance can read.

### Adding deliveries

Add `record DeliveryTrip(…) implements Trip` and list it in `permits`. This is verified on the final
code ([`new-trip-type-compile-check.txt`](evidence/after/new-trip-type-compile-check.txt)):

| Place | Checked by | What happens if it's missed |
|---|---|---|
| `SettlementRules` driver share | **Compiler** | Build fails |
| `FileTally` per-kind bookkeeping | **Compiler** | Build fails |
| `TripLineParser`: add `case "DELIVERY"` | Runtime | Every delivery line aborts the run with `unknown trip type "DELIVERY"`, which is loud, not silent (shown in the evidence) |
| `DataGenerator`: include deliveries in the independently computed expected answer | Nothing automatic | `stress` simply doesn't exercise deliveries |
| `SettlementReport` and `AuditTrail`: they have pool-only extra lines | Nothing | Delivery pay is already inside each driver's earnings and the total, and the reconciliation checks don't depend on kind. A delivery-specific figure would need adding by hand. |

## 4. Files and immutability

- Logs are opened with NIO.2 through `LogOpener` (a functional interface: `Path -> InputStream`),
  inside try-with-resources, so they're closed on every path (#4). Because opening is a seam, the
  harness can count opens and closes without the original's global counters.
- Decoding uses a strict UTF-8 decoder, so a corrupt file fails instead of being half-read.
- `final` isn't immutability: the original's `final` map could still be changed by any thread. All
  values passed between threads are records whose collections are copied in the constructor
  (`Map.copyOf`, `Set.copyOf`, `List.copyOf`). Mutable state exists only inside one worker's
  accumulator.
- Money stays in `long` pesewas. The driver's share is still truncated per trip, as Odo settles,
  and the stdout report is identical to the original.

## 5. The improvement: a self-checking settlement with an audit trail

Before reporting, every run compares figures produced **independently**. If any pair differs,
there's no report.

| Check | Would catch | Shown catching it |
|---|---|---|
| Lines counted from the raw bytes = trips settled | A line skipped, merged or read twice | Parser changed to skip line 7: `9000 != 8850` |
| Bytes read = file sizes on disk | A log read only partly, or changed while being settled | Log cut off after 10 lines: `283772 != 285352` |
| Per-file subtotals = per-driver earnings | An update lost or counted twice while merging | Lost-update bug reinserted: `31961066 != 226729` |
| Distinct trip IDs = trips settled | A trip paid twice. A repeat is also rejected as soon as it is seen, naming both places. | Overpayment of 3,410 pesewas rejected |

All four are demonstrated in [`reconciliation-checks.txt`](evidence/review-fixes/reconciliation-checks.txt)
and [`audit-checks.txt`](evidence/step6-reconciliation-audit/audit-checks.txt).

Each successful run also writes `audit/settlement-audit-<time>.txt`, written before the report and
moved into place atomically. It contains:
- the checks and what each would catch;
- the control totals;
- each driver's trips and earnings;
- every file in the folder that was *not* settled;
- for each trip log: its lines, bytes, subtotal and SHA-256;
- the SHA-256 of the exact report text printed.

Why it matters to Odo:
- **Finance gets one page to check** against the report, instead of recounting by hand. The
  report's fingerprint proves which report the audit vouches for.
- **It works on real days.** The stress harness needs a known answer, which only exists for test
  data. These checks don't.
- **It stops double payment**, and it makes a misnamed or skipped file visible before payout.
- **Disputes start from records:** each driver's trip count and earnings, and the fingerprint of
  every file used.

Its limits: it shows per-driver totals, not every trip. And a wrong rule applied consistently, for
example 75% instead of 80%, still balances. The harness's independently computed expected answer
covers that. The two kinds of check complement each other; the audit doesn't replace testing.

## Stress harness changes

The harness keeps its original three comparisons and output format, so before and after compare
line for line. Two things changed, and both are disclosed:
- "Crashed" used to mean "a worker died and the run carried on". Now worker failures reach the
  caller, so it means "the run aborted", and such a run also counts as wrong.
- Readers are counted through a `LogOpener` wrapper instead of static counters.

## Next step

A JUnit suite, including:
- a test that every `Trip.class.getPermittedSubclasses()` entry has a parser case, closing the one
  gap the compiler can't check;
- a check that no `switch` over `Trip` has a `default`.
