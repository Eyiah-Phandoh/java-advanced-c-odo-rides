# Odo Rides: Daily Driver Settlement

The settlement job reads the day's trip logs and totals what each driver earned, at different shares
for standard rides (80%) and pool rides (70%), so drivers can be paid.

The original job was unreliable under load: totals came out wrong, workers crashed, and it leaked a
file handle for every trip log. This version is correct under load, stops loudly instead of
reporting wrong figures, checks its own totals on every run, and **prints exactly the same earnings
report** as the original.

| Document | What's in it |
|---|---|
| [`DIAGNOSIS.md`](DIAGNOSIS.md) | The diagnosis check-in: what the stress harness showed, committed before any code change and kept as it was |
| [`DEFECT-REPORT.md`](DEFECT-REPORT.md) | The written diagnosis: each defect's root cause, why it was intermittent, its risk to Odo, ranked, and the most dangerous one |
| [`DESIGN.md`](DESIGN.md) | Key decisions and the alternatives turned down, how to add deliveries safely, and the improvement |
| [`evidence/README.md`](evidence/README.md) | Before/after stress results and the other checks, with how to reproduce them |

## Running it

Plain Java, no external dependencies. You need JDK 21 or later (the code targets Java 21).
Sample data is already in `data/`. Run the commands from the repository root, because the job
reads `./data`.

```bash
# build with Maven (produces target/odo-rides.jar)
mvn -q package

# settle the day: prints driver earnings to stdout and writes an audit file to ./audit
java -jar target/odo-rides.jar run

# stress: run the job many times and compare each result with the known correct answer
# (default 200 runs on 16 threads)
java -jar target/odo-rides.jar stress
java -jar target/odo-rides.jar stress 500 8     # runs, then threads

# regenerate the sample data (optional; rewrites data/ and the expected answer)
java -jar target/odo-rides.jar generate
```

Without Maven:

```bash
javac --release 21 -d target/classes $(find src/main/java -name "*.java")
java -cp target/classes com.amalitech.odorides.OdoRidesApp run
```

## What `run` produces

- **stdout:** the earnings report, in the original format.
- **`audit/settlement-audit-<UTC time>.txt`:** the folder is git-ignored. The audit contains:
  - the reconciliation checks that passed, and what each would catch;
  - the control totals, which must match the report;
  - each driver's trips and earnings;
  - any file in the trip log folder that was *not* settled;
  - one row per trip log with its lines, bytes, trips, subtotal and SHA-256 fingerprint;
  - the SHA-256 of the exact report text, so a saved report can be matched to its audit.
- **Exit code 0** when the day settled and reconciled.

If anything is wrong, the job prints `SETTLEMENT ABORTED` with the file, the line and the reason
to stderr, prints **no report** and writes no audit, and exits with code 1. That covers:
- a malformed line, an unknown trip type, an invalid fare or a malformed driver or trip ID;
- an unreadable file, or a run that passes its time limit (10 minutes);
- a trip logged twice;
- totals that don't reconcile.

Fix the input and run it again. The rules that can stop a run are listed for the business to
confirm in the "Assumptions to confirm with finance" section of [`DESIGN.md`](DESIGN.md).

## Layout

```
src/main/java/com/amalitech/odorides/
  OdoRidesApp.java   commands and exit codes
  domain/            sealed Trip: StandardTrip, PoolTrip
  io/                opening, listing and parsing trip logs
  settlement/        the parallel job, the money rules, the reconciled result
  audit/             the audit file
  report/            the earnings report
  harness/           stress harness and sample-data generator
data/                sample trip logs and EXPECTED.txt
evidence/            harness output before, during and after the fixes
```
