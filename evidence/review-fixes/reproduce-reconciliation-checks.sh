#!/usr/bin/env bash
# Reproduces evidence/review-fixes/reconciliation-checks.txt.
# Usage: reproduce-reconciliation-checks.sh <repo> <out-file>
# Needs target/odo-rides.jar (mvn package). Faults are injected only into scratch copies under
# $TMPDIR/odo-reconcile; the real src/ and data/ are never modified.
set -u
REPO=$1; OUT=$2
WORK=${TMPDIR:-/tmp}/odo-reconcile
rm -rf "$WORK"; mkdir -p "$WORK"
JAR="$REPO/target/odo-rides.jar"
winpath() { if command -v cygpath >/dev/null; then cygpath -w "$1"; else echo "$1"; fi; }
SEP=":"; command -v cygpath >/dev/null && SEP=";"

# Builds a scratch copy of src with one sed edit applied, and runs `run` against clean data.
inject() { # <name> <file relative to settlement/> <sed expression> <grep marker>
  local d="$WORK/$1"; mkdir -p "$d"; cp -r "$REPO/src" "$d/src"; cp -r "$REPO/data" "$d/data"
  local f="$d/src/main/java/com/amalitech/odorides/settlement/$2"
  sed -i "$3" "$f"
  echo "injected into $2:"; grep -n "$4" "$f" | sed 's/^/    /'
  ( cd "$d/src/main/java" && javac --release 21 -d "$d/classes" $(find . -name "*.java") )
  ( cd "$d" && java -cp "$(winpath "$d/classes")" com.amalitech.odorides.OdoRidesApp run 2>&1 | head -2; echo "exit ${PIPESTATUS[0]}" )
}

{
echo "# Each reconciliation check must be able to fail. Faults are injected into scratch copies;"
echo "# the data is the clean sample data in every case. Correct total: 31961066."
echo

echo "======================================================================"
echo "CHECK: bytes read = trip log sizes on disk"
echo "FAULT: trips_042_h17.log handed over cut off after 10 lines (a truncated copy, or a log still"
echo "       being written). Every line read is valid, so only the size check can notice."
javac --release 21 -cp "$(winpath "$JAR")" -d "$WORK/short" "$REPO/evidence/review-fixes/ShortReadCheck.java"
( cd "$REPO" && java -cp "$(winpath "$JAR")$SEP$(winpath "$WORK/short")" ShortReadCheck )
echo

echo "======================================================================"
echo "CHECK: lines in the trip logs (counted from raw bytes) = trips settled"
echo "FAULT: a future change makes the parser loop skip line 7 of every file."
inject skip-line FileSettler.java 's/^                lineNumber++;$/                lineNumber++;\n                if (lineNumber == 7) { continue; } \/\/ INJECTED FAULT/' "INJECTED FAULT"
echo

echo "======================================================================"
echo "CHECK: sum of per-file driver subtotals = sum of per-driver earnings"
echo "FAULT: the merge overwrites instead of adding (the lost-update bug this lab is about)."
inject lost-update SettlementResult.java 's/tally.earningsByDriver().forEach((driver, amount) -> earnings.merge(driver, amount, Math::addExact));/tally.earningsByDriver().forEach(earnings::put); \/\/ INJECTED FAULT/' "INJECTED FAULT"
echo

echo "======================================================================"
echo "REPORT FINGERPRINT: the audit's report SHA-256 matches the report saved from stdout"
d="$WORK/fingerprint"; mkdir -p "$d"; cp -r "$REPO/data" "$d/data"
( cd "$d" && java -jar "$(winpath "$JAR")" run > report.txt 2>/dev/null
  echo "audit says:  $(grep -o 'Earnings report SHA-256.*' audit/*.txt | sed 's/.*: //')"
  echo "sha256sum:   $(sha256sum report.txt | cut -d' ' -f1)" )
} > "$OUT" 2>&1
