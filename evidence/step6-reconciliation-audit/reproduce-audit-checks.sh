#!/usr/bin/env bash
# Reproduces evidence/step6-reconciliation-audit/audit-checks.txt.
# Usage: reproduce-audit-checks.sh <repo> <original-classes> <fixed-jar> <out-file>
# <original-classes>: original BatchTally.java from commit 289af4f with "tally(8)" changed to "tally(1)"
#                     in runOnce, compiled with javac --release 21.
# <fixed-jar>:        target/odo-rides.jar built with mvn package on this branch.
# Works only on scratch copies under $TMPDIR/odo-auditcases; the real data/ and src/ are never touched.
set -u
REPO=$1; ORIG=$2; FIXED=$3; OUT=$4
WORK=${TMPDIR:-/tmp}/odo-auditcases
rm -rf "$WORK"; mkdir -p "$WORK"

run_case() { # <label> <dir> <command...>
  local label=$1 dir=$2; shift 2
  local out code
  out=$( cd "$dir" && "$@" 2>&1 ); code=$?
  echo "--- $label (exit code $code)"
  if [[ $code -eq 0 ]]; then
    echo "$out" | grep -E "Pool fares|Total paid"
    echo "$out" | grep -E "Exception" | sort | uniq -c | head -2
  else
    echo "$out" | head -3
  fi
}

{
echo "# Reconciliation audit checks. Each case is a scratch copy; the real data/ is untouched."
echo "# BEFORE = original program (commit 289af4f) forced to 1 thread, so only the new checks differ."
echo "# AFTER  = this branch, normal 8-thread run."
echo "# Correct totals for the clean data: total 31961066, pool fares 2916834, 662 pool trips."

# Case 1: the same trip logged in two files (for example, a log delivered twice).
d="$WORK/1-trip-in-two-files"; mkdir -p "$d"; cp -r "$REPO/data" "$d/data"
first=$(sed -n 1p "$REPO/data/trips_001_h06.log")
printf '%s\n' "$first" >> "$d/data/trips_002_h07.log"
echo; echo "======================================================================"
echo "CASE 1: line 1 of trips_001 ($first) also appended to the end of trips_002"
run_case BEFORE "$d" java -cp "$ORIG" BatchTally run
run_case AFTER "$d" java -jar "$FIXED" run

# Case 2: the same trip twice in one file.
d="$WORK/2-trip-twice-in-one-file"; mkdir -p "$d"; cp -r "$REPO/data" "$d/data"
fifth=$(sed -n 5p "$REPO/data/trips_010_h15.log")
printf '%s\n' "$fifth" >> "$d/data/trips_010_h15.log"
echo; echo "======================================================================"
echo "CASE 2: line 5 of trips_010 ($fifth) repeated at the end of the same file"
run_case BEFORE "$d" java -cp "$ORIG" BatchTally run
run_case AFTER "$d" java -jar "$FIXED" run

# Case 3: reintroduce a lost-update bug in the merge (scratch copy of src only) and see
# whether the reconciliation catches it on clean data, with no EXPECTED.txt needed.
d="$WORK/3-injected-lost-update"; mkdir -p "$d"; cp -r "$REPO/data" "$d/data"; cp -r "$REPO/src" "$d/src"
f="$d/src/main/java/com/amalitech/odorides/settlement/SettlementResult.java"
sed -i 's/tally.earningsByDriver().forEach((driver, amount) -> earnings.merge(driver, amount, Math::addExact));/tally.earningsByDriver().forEach(earnings::put); \/\/ INJECTED BUG: overwrites instead of adding/' "$f"
echo; echo "======================================================================"
echo "CASE 3: clean data, but the merge in a scratch copy of SettlementResult is changed to:"
grep -n "INJECTED BUG" "$f" | sed 's/^/    /'
( cd "$d/src/main/java" && javac --release 21 -d "$d/classes" $(find . -name "*.java") )
run_case "AFTER, with injected bug" "$d" java -cp "$d/classes" com.amalitech.odorides.OdoRidesApp run
} > "$OUT"
