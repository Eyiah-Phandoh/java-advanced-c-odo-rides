#!/usr/bin/env bash
# Reproduces evidence/step4-failure-propagation/bad-input-before-after.txt.
# <original-classes>: original BatchTally.java from commit 289af4f with "tally(8)" changed to "tally(1)"
#                     in runOnce, compiled with javac --release 21.
# <fixed-classes>:    this branch's BatchTally.java compiled with javac --release 21.
# Scratch copies are made under $TMPDIR/odo-badcases; the real data/ is never touched.
# Usage: reproduce-bad-input.sh <repo> <original-classes> <fixed-classes> <out-file>
# Builds scratch copies of data/ with one defect each in line 7 of trips_042, then runs the
# original program (single-threaded variant, so races do not muddy the comparison) and the fixed
# program on each copy. The real data/ is never modified.
set -u
REPO=$1; ORIG=$2; FIXED=$3; OUT=$4
WORK=${TMPDIR:-/tmp}/odo-badcases
rm -rf "$WORK"; mkdir -p "$WORK"
TARGET_NAME=$(cd "$REPO/data" && ls trips_042_*.log)
ORIGINAL_LINE=$(sed -n 7p "$REPO/data/$TARGET_NAME")
IFS=, read -r DRV TRIP TYPE FARE <<< "$ORIGINAL_LINE"

declare -A CASES=(
  [1-control-unmodified]="$ORIGINAL_LINE"
  [2-unknown-type-DELIVERY]="$DRV,$TRIP,DELIVERY,$FARE"
  [3-fare-not-a-number]="$DRV,$TRIP,$TYPE,45O0"
  [4-missing-fare-field]="$DRV,$TRIP,$TYPE"
  [5-negative-fare]="$DRV,$TRIP,$TYPE,-$FARE"
)

{
echo "# Bad-input check: one defect injected into line 7 of data/$TARGET_NAME in a scratch copy."
echo "# Original line 7: $ORIGINAL_LINE"
echo "# BEFORE = original program (commit 289af4f) with runOnce forced to 1 thread, so only input handling differs."
echo "# AFTER  = fixed program on branch fix/failure-propagation, normal 8-thread run."
echo "# Correct totals for the clean data: total 31961066, pool fares 2916834, 662 pool trips."
for name in $(printf '%s\n' "${!CASES[@]}" "6-invalid-utf8-bytes" | sort); do
  dir="$WORK/$name"; mkdir -p "$dir"; cp -r "$REPO/data" "$dir/data"
  f="$dir/data/$TARGET_NAME"
  if [[ $name == 6-* ]]; then
    awk -v n=7 'NR==n{printf "%s", $0; printf "\377\376\n"; next} {print}' "$REPO/data/$TARGET_NAME" > "$f"
    injected="(line 7 with bytes 0xFF 0xFE appended, not valid UTF-8)"
  else
    awk -v n=7 -v rep="${CASES[$name]}" 'NR==n{print rep; next} {print}' "$REPO/data/$TARGET_NAME" > "$f"
    injected="${CASES[$name]}"
  fi
  echo; echo "======================================================================"
  echo "CASE $name    line 7 -> $injected"
  for label in BEFORE AFTER; do
    cls=$ORIG; [[ $label == AFTER ]] && cls=$FIXED
    out=$( cd "$dir" && java -cp "$cls" BatchTally run 2>&1 ); code=$?
    echo "--- $label (exit code $code)"
    if [[ $code -eq 0 ]]; then
      echo "$out" | grep -E "Pool fares|Total paid"
      echo "$out" | grep -E "Exception|could not read" | sort | uniq -c | head -3
    else
      echo "$out" | head -4
    fi
  done
done
} > "$OUT"
