# Design notes

This explains the main decisions behind the corrected settlement job, the alternatives I turned
down, and how a new kind of trip (deliveries) gets added without the totals going silently wrong.
What was broken, and why, is in [`DEFECT-REPORT.md`](DEFECT-REPORT.md); defect numbers here refer
to it. The proof is in
[`evidence/`](evidence/README.md).

## Shape of the code

```
com.amalitech.odorides
├── OdoRidesApp            run | stress | generate, exit codes
├── domain                 sealed Trip = StandardTrip | PoolTrip (immutable records)
├── io                     LogOpener (opens a log), TripLogFiles (lists logs), TripLineParser (text -> Trip)
├── settlement             SettlementJob (parallel run), FileSettler (one file), FileTally (one file's result),
│                          SettlementRules (who gets what), SettlementResult (the day, reconciled)
├── audit                  AuditTrail (the reconciliation audit file)
├── report                 SettlementReport (the unchanged earnings report)
└── harness                StressHarness, CountingLogOpener, DataGenerator
```

Dependencies only point one way: `domain` ← `io` ← `settlement` ← `report`, `audit`, `harness` ←
the app. The money rules live in exactly one class, `SettlementRules`.

## 1. Concurrency: give each file its own state instead of sharing it

**Decision.** Each trip log is settled on a worker into its own `FileTally`. While the workers run
they share **no** mutable state. The tallies come back through `invokeAll` and `Future.get`, and are
merged on the calling thread after every file is done (`SettlementJob`, `SettlementResult.combine`).

**Alternatives considered.**

| Option | Why not |
|---|---|
| `synchronized` around the update, or one lock | Correct, but every record of every file competes for one lock. The work becomes effectively serial, which the brief rules out ("not made correct by serializing everything"). |
| `ConcurrentHashMap.merge` + `LongAdder` + `ConcurrentHashMap.newKeySet()` | Also correct, and a reasonable second choice. But it keeps shared state at the centre of the design: every future change has to remember which structures are thread-safe and which operations are atomic. For example, a later `get`-then-`put` on the concurrent map would bring back exactly defect #1. It also can't stop the job from reading totals while workers are still running. |
| Parallel stream | Hides the pool size and its error handling. I wanted an explicit, bounded executor whose failures I can rethrow with context. |
| Virtual threads (Java 21) | They would work, but they put no limit on concurrency: every log would be open at once. A fixed pool also caps the number of open file handles at `threads`, which matters given defect #4. The work is tiny files, not thousands of blocking calls, so virtual threads buy nothing here. |

**Why this is right.** Confining state to one thread makes the code correct *by construction*: no
interleaving can lose an update, because no two threads ever touch the same data. Results are
handed over as immutable records (see section 5), and `Future.get` guarantees the worker's writes
are visible to the thread that merges. `invokeAll` only returns when every task is done, so the old
`awaitTermination` timeout (defect #7) disappears. The executor is closed with try-with-resources
(`ExecutorService` is `AutoCloseable` in Java 21), so no worker outlives the job.

It is still genuinely parallel. Going from 1 to 4 threads roughly halves the time
([`thread-scaling.txt`](evidence/step3-shared-state/thread-scaling.txt)). Beyond that the curve
flattens, because each file is only 60 lines and the work is mostly I/O.

## 2. Errors: stop the whole settlement rather than skip or guess

**Decision.** Any problem aborts the whole day: a malformed line, an unknown trip type, a negative
or non-numeric fare, an unreadable file, arithmetic overflow, a duplicate trip, or a failed
reconciliation check. The job prints `SETTLEMENT ABORTED` with the file and line to stderr, prints
**no report**, and exits with code 1.

**Alternatives considered.** Skipping the bad line and continuing, or setting it aside for review
while paying everything else.

**Why.** This is payroll. A partial report looks exactly like a correct one, and it's the reason
the old job was untrustworthy (defect #2). Stopping is the conservative choice: a person fixes or
explains the bad line, then reruns, and the cost is a short delay. Skipping means a driver is
underpaid and nobody knows. Setting lines aside would be a reasonable next step, but only with an
explicit sign-off step, and that's a business process decision rather than a code one.

Mechanics: checked exceptions (`MalformedTripException` in `io`, `SettlementException` in
`settlement`), so the compiler makes every caller deal with failure. Each message carries the
file, the line and the reason. Arithmetic uses `Math.multiplyExact` and `addExact`, so a corrupt,
huge fare raises an error instead of wrapping into a plausible-looking number.

**Rule I added.** A **negative fare** is rejected. The original quietly subtracted it from the
driver's pay. If Odo ever records refunds as negative fares, that should become its own trip kind
with its own rule. That's exactly what the structure in section 3 makes safe.

## 3. Trip kinds: a sealed hierarchy and switches with no `default`

**Decision.** `Trip` is a `sealed interface` that permits `StandardTrip` and `PoolTrip`, both
immutable `record`s. Every place that treats the kinds differently uses a `switch` over `Trip`
with **no `default`**:

- `SettlementRules.driverShare`: what percentage the driver keeps
- `FileTally.Accumulator.add`: any extra bookkeeping (pool fares and pool notes)

**Alternatives considered.**

| Option | Why not |
|---|---|
| Keep string compares (`"STANDARD"`, `"POOL"`) | This is what silently paid unknown types 0 (defect #3). |
| An `enum TripType` holding the percentage | Fine while kinds differ only by a number, but deliveries are "settled with their own rules": they may need a distance, a fee or a different split. A record per kind can carry its own fields; an enum constant can't. |
| An abstract `driverShare()` on each trip class | The compiler also enforces this, but it pushes money rules into the domain data and spreads them across classes. I want all the rules about who gets paid what in **one** class finance can read, and the trip types to stay plain data. |

**Why.** With a sealed type, the compiler knows the complete list of kinds. A `switch` with no
`default` must cover every kind, or it won't compile. So adding a kind **can't be silently
missed**: the build fails at each place that needs a decision.

## Adding deliveries, step by step

1. **Create the kind.** Add `record DeliveryTrip(String driverId, String tripId, long farePesewas, …)
   implements Trip` in `domain`, validating like the others, and add it to `Trip`'s `permits` list.
2. **Build.** It fails in every place that needs a rule. This is verified, not assumed. In a
   scratch copy, steps 1–2 produce exactly these two errors
   ([`new-trip-type-compile-check.txt`](evidence/step5-packages/new-trip-type-compile-check.txt)):
   - `SettlementRules.java`: *the switch expression does not cover all possible input values*.
     Decide the delivery share here.
   - `FileTally.java`: *the switch statement does not cover all possible input values*. Decide
     whether deliveries need their own bookkeeping, like pool fares.

   A plain `javac` stops at the first file with an error, and fixing it reveals the next.
   `-XDshould-stop.ifError=FLOW` lists them all at once.
3. **Parse it.** Add `case "DELIVERY" -> new DeliveryTrip(…)` to `TripLineParser`. This is the one
   place the compiler *can't* check, because it reads text. It's still safe: until the case exists,
   every delivery line aborts the run with `unknown trip type "DELIVERY"`, so the failure is loud,
   not silent ([`bad-input-before-after.txt`](evidence/step5-packages/bad-input-before-after.txt),
   case 2).
4. **Prove it.** Add delivery lines to `DataGenerator`, including its *independent* expected
   total, regenerate the data, and run `stress`. The reconciliation (section 7) also checks every
   real day: lines read must equal trips settled.

## 4. Files: NIO.2, try-with-resources, one pass

- Trip logs are opened through `LogOpener`, a functional interface (`Path -> InputStream`). In
  production it's simply `Files.newInputStream`. Because it's a seam, the stress harness can wrap it
  to count opens and closes (`CountingLogOpener`), with no global counters in production code. The
  original used static `AtomicInteger`s shared by everything.
- `FileSettler` opens the stream and the reader **in the try-with-resources header**, so the file is
  closed on every path, including a bad line halfway through. That's the fix for defect #4.
- The bytes go through a `DigestInputStream`, so the audit's SHA-256 is of exactly what was
  settled, in a single read. Decoding uses `UTF_8.newDecoder()`, which *reports* malformed bytes
  instead of replacing them, so a corrupt file fails instead of being half-read.
- Log listing uses `Files.list` in try-with-resources (the stream holds a directory handle), sorted
  so runs are reproducible.

## 5. Immutability: `final` is not enough

The original's comment, "These are final, so they are safe to share… right?", is the core
misunderstanding. `final` stops the *field* being reassigned; the `HashMap` it points to can still
be changed by anyone. So:

- `Trip`, `FileTally`, `FileSummary`, `ReconciliationCheck` and `SettlementResult` are records.
- Every collection in them is copied in the compact constructor (`Map.copyOf`, `Set.copyOf`,
  `List.copyOf`, or an unmodifiable `TreeMap` copy for the sorted earnings). A caller keeping a
  reference to the original collection can't change the record afterwards.
- Mutable state exists only inside `FileTally.Accumulator`, and each worker creates and uses its
  own.

## 6. Money

Amounts stay `long` pesewas, which is exact with no floating point. The driver's share is still
truncated per trip (`fare * 80 / 100`), because that's how Odo settles and how the expected answer
is defined. It's now written once, in `SettlementRules`, with named constants. Requirement
honoured: the stdout of `run` is identical to the original, byte for byte
([`run-output-vs-reference.txt`](evidence/after/run-output-vs-reference.txt)).

## 7. The improvement: a self-checking settlement with an audit trail

**What it does.** Every settlement cross-checks itself before anything is reported, comparing
figures reached by *different routes*:

- trip logs found = trip logs settled
- lines read = trips settled (every line became exactly one trip)
- sum of per-file subtotals = sum of per-driver earnings (two independent aggregations)
- pool trips counted = pool notes recorded
- no trip ID appears twice, within a file or across files

If any check fails, there's no report and the exit code is 1. Each successful `run` also writes
`audit/settlement-audit-<UTC time>.txt`: the checks, the control totals, and one row per trip log
with its line count, trips, subtotal, pool fares and SHA-256.

**Why it's worth it to Odo.**

- **It replaces the manual spot-checks.** Finance gets one page whose control totals must match the
  report, instead of recounting. That's the cost the brief says "does not scale".
- **It catches what the stress harness can't.** The harness needs a known answer, which only
  exists for test data. The reconciliation runs on *every real day*. When I put a lost-update bug
  back into the merge (in a scratch copy), it aborted on clean data with no `EXPECTED.txt`:
  `31961066 != 226729` ([`audit-checks.txt`](evidence/step6-reconciliation-audit/audit-checks.txt)).
  So if a future change brings back the class of bug this lab is about, it's caught on day one, not
  after a week of payouts.
- **It stops a new way of overpaying.** A trip logged twice, for example a re-delivered file, was
  paid twice by the original with no warning (overpaid by 3,410 pesewas in the test). It's now
  rejected, naming both locations.
- **Disputes can be settled from records.** If a driver questions a payout, the fingerprint proves
  exactly which file contents it was paid from.

**Design choices inside it.**

- The checks compare *independently computed* figures. A check that recomputed the same number the
  same way would always pass, and prove nothing.
- The audit is written **before** the report. If it can't be written, there's no report, because
  figures finance can't check shouldn't go out.
- It's written to a temporary file and then renamed into place (`ATOMIC_MOVE`), so a crash never
  leaves a half-written audit that looks complete.
- The stdout report is untouched; the audit's path goes to stderr. `/audit/` is git-ignored, and
  the rule is anchored so it doesn't also hide the `audit` source package.

**What it doesn't catch.** A *wrong rule applied consistently*, for example a share mistyped as
75%, balances perfectly. That's what the independent expected total in `DataGenerator` and the
stress harness are for. The two kinds of check complement each other.

## Stress harness

The harness keeps its original checks and output format, so before and after can be compared line
for line. Two deliberate changes:

- **A run that aborts counts as "crashed" and "wrong".** Worker exceptions no longer escape to an
  uncaught-exception handler; they reach the caller. The old way of counting crashes could no
  longer see them.
- **Readers are counted through a `LogOpener` wrapper** instead of static counters. The close
  counter only counts the first `close()` on each stream, because closing a stream twice is legal.

`DataGenerator` still computes the expected answer itself, deliberately *not* using
`SettlementRules`. A harness that reused the code under test would agree with that code's mistakes.

## Known limits and next steps

- **No unit tests yet.** Today the proof is the stress harness and the evidence scripts. The next
  most valuable addition is a JUnit suite. That should include a test that every `Trip` kind in
  `permits` has a parser case, which would close the one gap the compiler can't check.
- **The data folder (`./data`) and the run's thread count (8) are fixed**, as in the original.
  They're constants in `OdoRidesApp`, so making them configurable is a small change.
- **One bad line stops the whole day** (section 2). That's the right default for payroll, but it
  means someone has to be available to fix the input.
