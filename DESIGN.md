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
While the workers run they share no mutable state, so no update can be lost. `invokeAll` only
returns when every task is finished, which removes the ignored timeout (#7). The executor is closed
with try-with-resources, so no worker outlives the job.

I chose this over:
- **A lock or `synchronized`.** It would be correct, but every record would wait on one lock, so the
  job would be effectively single-threaded.
- **`ConcurrentHashMap.merge` with `LongAdder`.** This would also be correct, but it keeps shared
  state at the centre. A later `get`-then-`put` would quietly bring back #1.
- **Virtual threads.** They put no limit on concurrency. A fixed pool also caps open file handles,
  which matters given #4.

It is still parallel: 1 to 4 threads roughly halves the time
([`thread-scaling.txt`](evidence/step3-shared-state/thread-scaling.txt)).

## 2. Errors: stop the whole settlement instead of skipping bad data

Any problem aborts the day: a malformed line, an unknown trip type, a negative or non-numeric fare,
an unreadable file, overflow, a duplicate trip, or a failed reconciliation check. The job prints the
file, line and reason, prints **no report**, and exits with code 1. This is payroll: a partial report
looks exactly like a correct one, which is what made the old job untrustworthy (#2). A short delay
while someone fixes the input is far cheaper than a driver silently underpaid.

Checked exceptions force every caller to handle failure, and `Math.multiplyExact` and `addExact`
turn a corrupt, huge fare into an error instead of a plausible wrong number. One rule I added:
**negative fares are rejected**. The original quietly subtracted them from pay.

## 3. Trip kinds: a sealed type and switches with no `default`

`Trip` is a `sealed interface` that permits two records. Every place that treats kinds differently
switches over `Trip` with **no `default`**: the driver's share in `SettlementRules`, and the pool
bookkeeping in `FileTally`. The compiler knows every kind, so a switch that misses one won't compile.

I chose this over:
- **String compares.** That is exactly what silently paid unknown types 0 (#3).
- **An enum with a percentage.** Deliveries are "settled with their own rules" and may need their
  own fields, such as a distance or a fee. A record can carry those; an enum constant can't.
- **An abstract method on each trip class.** It would scatter the money rules across the domain
  types. I wanted them in one class that finance can read.

### Adding deliveries

1. Add `record DeliveryTrip(…) implements Trip` and list it in `permits`.
2. Build. It fails at every place that needs a rule. I verified this: it fails in `SettlementRules`
   and `FileTally` ([`new-trip-type-compile-check.txt`](evidence/step5-packages/new-trip-type-compile-check.txt)).
3. Add `case "DELIVERY"` to `TripLineParser`. This is text, so the compiler can't check it. But until
   the case exists, every delivery line aborts the run with `unknown trip type "DELIVERY"`, so the
   failure is loud, not silent.
4. Add deliveries to `DataGenerator`'s independently computed expected answer, then run `stress`.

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

Every run cross-checks figures reached by different routes before reporting:
- trip logs found = settled
- lines read = trips settled
- per-file subtotals = per-driver earnings
- pool trips = pool notes
- no trip ID appears twice

If any check fails, there's no report. Each successful run also writes `audit/settlement-audit-<time>.txt`
with the control totals and, for each trip log, its counts, subtotal and SHA-256 fingerprint. It is
written before the report, and moved into place atomically.

Why it matters to Odo:
- **It replaces the manual spot-checks.** Finance checks one page instead of recounting.
- **It works on real days.** The stress harness needs a known answer; this doesn't. A lost-update bug
  I put back into a scratch copy was caught on clean data
  ([`audit-checks.txt`](evidence/step6-reconciliation-audit/audit-checks.txt)).
- **It stops double payment.** The original paid a trip logged twice with no warning.
- **Disputes can be settled from records.** The fingerprints show exactly which files a payout came from.

Its limit: a wrong rule applied consistently, for example 75% instead of 80%, still balances. The
stress harness's independent expected answer covers that.

## Stress harness changes

The harness keeps its original checks and output format, so before and after compare line for
line. A run that aborts now counts as "crashed" and "wrong", because worker failures reach the
caller instead of an uncaught-exception handler. Readers are counted through a `LogOpener` wrapper.

## Next step

A JUnit suite, including a test that every `Trip` kind has a parser case. That would close the one
gap the compiler can't check.
