#!/usr/bin/env bash
# Mutation check for the ingest path (Phase M2).
#
# Usage (from the repository root): scripts/mutation/run_mutations.sh
# Needs JDK 21 (set JAVA_HOME) and a Maven repository already populated by one
# `./mvnw verify`; runs Maven offline. Never edits the working tree: each run
# copies the repository's tracked and untracked, non-ignored files into a temp
# directory and works there.
#
# Mutation M1: remove `ON CONFLICT (event_id) DO NOTHING` from the event insert
# (inline patch below). IngestE1Test must fail with it, and pass without it.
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

TEST=IngestE1Test
result=0
RESULTS="$REPO/target/mutation-results.txt"   # build output, read by append_m2_log.py
mkdir -p "$REPO/target"
: > "$RESULTS"
say() { echo "$1"; echo "$1" >> "$RESULTS"; }

echo "baseline: copy, then run $TEST unmodified"
copy_repo "$WORK/baseline"
if run_test "$WORK/baseline" "$TEST"; then
  say "baseline: $TEST passed (exit 0)"
else
  code=$?
  say "baseline: $TEST FAILED (exit $code); the mutation result would mean nothing"
  tail -n 30 "$WORK/baseline/mutation-run.log"
  exit 1
fi

echo "mutation M1: remove ON CONFLICT (event_id) DO NOTHING from the event insert"
copy_repo "$WORK/m1"
(cd "$WORK/m1" && patch -p1 --silent <<'PATCH'
--- a/src/main/java/io/github/atharva009/turnstile/ingest/IngestRepository.java
+++ b/src/main/java/io/github/atharva009/turnstile/ingest/IngestRepository.java
@@ -16,5 +16,4 @@
             INSERT INTO event_queue (event_id, purchase_key, type, stripe_created, api_version, livemode,
                                      payload, status, reason)
             VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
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

exit "$result"
