#!/usr/bin/env bash
# E6, full version (D6): a burst of 5 x R events per second for 60 s through
# POST /webhooks/stripe -> database -> worker -> stub order service; checks that
# no event is dropped and that the deliveries' token grants never exceed R in any
# 1-second window. Stub-side arrival windows are recorded as a measurement.
# The suite runs the same test for 10 s; this script is for the honest run (M5)
# and is not part of ./mvnw verify.
#
# Usage (from the repository root): scripts/e6/run_e6.sh [R] [seconds]
#   defaults: R = 20, seconds = 60 (5 x 20 x 60 = 6,000 events, about 300 s to drain)
# Needs JDK 21 (set JAVA_HOME) and a Maven repository already populated by one
# `./mvnw verify`; runs Maven offline. Embedded PostgreSQL; no Docker, no Stripe.
# Writes target/m4/e6-<seconds>s.json (target/m4/e6.json when seconds = 10).
# Laptop measurement: the numbers depend on the machine.

set -euo pipefail

R="${1:-20}"
SECONDS_ARG="${2:-60}"
cd "$(git rev-parse --show-toplevel)"
./mvnw -B -o -Dtest=E6RateCapTest -Dsurefire.failIfNoSpecifiedTests=false \
  -De6.rate="$R" -De6.seconds="$SECONDS_ARG" test
if [ "$SECONDS_ARG" = "10" ]; then
  cat target/m4/e6.json
else
  cat "target/m4/e6-${SECONDS_ARG}s.json"
fi
