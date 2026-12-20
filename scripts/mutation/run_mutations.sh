#!/usr/bin/env bash
# Mutation checks for the ingest path (Phase M2) and the worker (Phase M4).
#
# Usage (from the repository root): scripts/mutation/run_mutations.sh
# Needs JDK 21 (set JAVA_HOME) and a Maven repository already populated by one
# `./mvnw verify`; runs Maven offline. Never edits the working tree: each run
# copies the repository's tracked and untracked, non-ignored files into a temp
# directory and works there.
#
# Mutation M1: remove `ON CONFLICT (event_id) DO NOTHING` from the event insert
# (inline patch below). IngestE1Test must fail with it, and pass without it.
# Mutation M2: delete the D7 due filter from the claim query (the line marked
# "-- D7 due filter" in WorkerRepository.java), restoring the Step 34 query.
# WorkerClaimTest must fail with it (the worker stalls on a purchase whose head
# is in backoff), and pass without it.
# Mutation M3: delete the row (paid, charge.refunded) from the temp copy's
# data/transitions/transitions.csv, which the build copies onto the classpath.
# EndToEndTest (E1/E2 end to end) must fail with it. The working tree's
# transitions.csv is never touched: its sha256 is checked before and after.
#
# Exit status: 0 when the baseline passes and every mutation is detected; 1 otherwise.

set -euo pipefail

REPO="$(git rev-parse --show-toplevel)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/turnstile-mutation.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

copy_repo() { # copy_repo <dest>
  mkdir -p "$1"
  (cd "$REPO" && git ls-files -z -co --exclude-standard | xargs -0 tar -cf -) | tar -xf - -C "$1"
}

run_test() { # run_test <dir> <test class>  -> exit status of the Maven run
  (cd "$1" && ./mvnw -B -o -q -Dtest="$2" -Dsurefire.failIfNoSpecifiedTests=false test > "$1/mutation-run.log" 2>&1)
}

result=0
CSV_SHA_BEFORE="$(shasum -a 256 "$REPO/data/transitions/transitions.csv" | cut -d' ' -f1)"
RESULTS="$REPO/target/mutation-results.txt"   # build output, read by append_m2_log.py
mkdir -p "$REPO/target"
: > "$RESULTS"
say() { echo "$1"; echo "$1" >> "$RESULTS"; }

BASELINE_TESTS="IngestE1Test,WorkerClaimTest,EndToEndTest"
echo "baseline: copy, then run $BASELINE_TESTS unmodified"
copy_repo "$WORK/baseline"
if run_test "$WORK/baseline" "$BASELINE_TESTS"; then
  say "baseline: $BASELINE_TESTS passed (exit 0)"
else
  code=$?
  say "baseline: $BASELINE_TESTS FAILED (exit $code); the mutation results would mean nothing"
  tail -n 30 "$WORK/baseline/mutation-run.log"
  exit 1
fi

TEST=IngestE1Test

echo "mutation M1: remove ON CONFLICT (event_id) DO NOTHING from the event insert"
copy_repo "$WORK/m1"
(cd "$WORK/m1" && patch -p1 --silent <<'PATCH'
--- a/src/main/java/io/github/atharva009/turnstile/ingest/IngestRepository.java
+++ b/src/main/java/io/github/atharva009/turnstile/ingest/IngestRepository.java
@@ -16,5 +16,4 @@
             INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, api_version, livemode,
                                      payload, status, reason, raw_body)
             VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
-            ON CONFLICT (event_id) DO NOTHING
             """;
PATCH
)
if grep -q 'ON CONFLICT (event_id)' "$WORK/m1/src/main/java/io/github/atharva009/turnstile/ingest/IngestRepository.java"; then
  say "mutation M1: patch did not apply"
  exit 1
fi
if run_test "$WORK/m1" "$TEST"; then
  say "mutation M1: NOT DETECTED ($TEST passed with the mutation)"
  result=1
else
  code=$?
  say "mutation M1: detected ($TEST failed, exit $code)"
  grep -E 'Tests run:|E1:|expected|Expect' "$WORK/m1/mutation-run.log" | head -n 8 || true
fi

TEST=WorkerClaimTest
echo "mutation M2: delete the D7 due filter from the claim query (Step 34 query)"
copy_repo "$WORK/m2"
REPO_JAVA="src/main/java/io/github/atharva009/turnstile/worker/WorkerRepository.java"
grep -v -- '-- D7 due filter' "$WORK/m2/$REPO_JAVA" > "$WORK/m2.java"
removed=$(( $(wc -l < "$WORK/m2/$REPO_JAVA") - $(wc -l < "$WORK/m2.java") ))
if [ "$removed" -ne 1 ]; then
  say "mutation M2: expected to remove 1 line, removed $removed"
  exit 1
fi
mv "$WORK/m2.java" "$WORK/m2/$REPO_JAVA"
if run_test "$WORK/m2" "$TEST"; then
  say "mutation M2: NOT DETECTED ($TEST passed with the mutation)"
  result=1
else
  code=$?
  say "mutation M2: detected ($TEST failed, exit $code)"
  grep -E 'Claim fix:|Head-of-line:|Tests run:' "$WORK/m2/mutation-run.log" | head -n 6 || true
  grep -E '^Claim fix:' "$WORK/m2/mutation-run.log" | head -n 1 | sed 's/^/mutation M2 evidence: /' >> "$RESULTS" || true
fi

TEST=EndToEndTest
echo "mutation M3: delete (paid, charge.refunded) from the temp copy's transition table"
copy_repo "$WORK/m3"
CSV="data/transitions/transitions.csv"
grep -v '^paid,charge\.refunded,' "$WORK/m3/$CSV" > "$WORK/m3.csv"
removed=$(( $(wc -l < "$WORK/m3/$CSV") - $(wc -l < "$WORK/m3.csv") ))
if [ "$removed" -ne 1 ]; then
  say "mutation M3: expected to remove 1 row, removed $removed"
  exit 1
fi
mv "$WORK/m3.csv" "$WORK/m3/$CSV"
if run_test "$WORK/m3" "$TEST"; then
  say "mutation M3: NOT DETECTED ($TEST passed with the mutation)"
  result=1
else
  code=$?
  say "mutation M3: detected ($TEST failed, exit $code)"
  grep -E '^E2 end to end|Tests run:' "$WORK/m3/mutation-run.log" | head -n 8 || true
  grep -E '^E2 end to end: ' "$WORK/m3/mutation-run.log" | head -n 1 | sed 's/^/mutation M3 evidence: /' >> "$RESULTS" || true
fi

CSV_SHA_AFTER="$(shasum -a 256 "$REPO/data/transitions/transitions.csv" | cut -d' ' -f1)"
if [ "$CSV_SHA_BEFORE" = "$CSV_SHA_AFTER" ]; then
  say "working-tree transitions.csv unchanged (sha256 $CSV_SHA_AFTER)"
else
  say "working-tree transitions.csv CHANGED (sha256 $CSV_SHA_BEFORE -> $CSV_SHA_AFTER)"
  result=1
fi

exit "$result"
