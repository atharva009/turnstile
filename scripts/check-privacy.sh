#!/bin/sh
# Privacy gate: scans tracked and staged files for secrets and private data.
# Needs only sh, git and grep. Exits non-zero if any check fails.
# Usage (from anywhere inside the repository): sh scripts/check-privacy.sh
#
# Hits are reported as file:line only; the matched text is never printed.

set -u

top=$(git rev-parse --show-toplevel 2>/dev/null) || {
    echo "FAIL: not inside a git repository" >&2
    exit 2
}
cd "$top" || exit 2

failures=0

# Patterns (POSIX ERE). A key prefix alone is not a hit: at least 20 key
# characters [A-Za-z0-9] must follow it, so prose such as "sk_live_..." passes.
STRIPE_KEY='(sk|rk|pk)_(live|test)_[A-Za-z0-9]{20,}'
WEBHOOK_SECRET='whsec_[A-Za-z0-9]{20,}'
ANTHROPIC_ASSIGN='ANTHROPIC_API_KEY[[:space:]]*[:=]'
PRIVATE_KEY='-----BEGIN ([A-Z0-9]+ )*PRIVATE KEY-----'

# grep_hits PATTERN: print "file:line" for every hit in the working-tree copy
# of tracked files and in the staged (index) copy. Returns 0 if there were hits.
grep_hits() {
    found=1
    worktree=$(git grep -n -I -E -e "$1" 2>/dev/null)
    rc=$?
    if [ "$rc" -gt 1 ]; then
        echo "  error: git grep failed (exit $rc)"
        return 0
    fi
    if [ -n "$worktree" ]; then
        printf '%s\n' "$worktree" | cut -d: -f1,2 | sed 's/^/  /'
        found=0
    fi
    staged=$(git grep --cached -n -I -E -e "$1" 2>/dev/null)
    rc=$?
    if [ "$rc" -gt 1 ]; then
        echo "  error: git grep --cached failed (exit $rc)"
        return 0
    fi
    if [ -n "$staged" ]; then
        printf '%s\n' "$staged" | cut -d: -f1,2 | sed 's/^/  /; s/$/ (staged)/'
        found=0
    fi
    return $found
}

# check NAME PATTERN
check() {
    hits=$(grep_hits "$2")
    if [ -n "$hits" ]; then
        echo "FAIL: $1"
        printf '%s\n' "$hits"
        failures=$((failures + 1))
    else
        echo "PASS: $1"
    fi
}

check "Stripe secret/restricted/publishable keys (sk_, rk_, pk_ + live/test)" "$STRIPE_KEY"
check "Stripe webhook signing secrets (whsec_)" "$WEBHOOK_SECRET"
check "ANTHROPIC_API_KEY assignments" "$ANTHROPIC_ASSIGN"
check "private-key headers" "$PRIVATE_KEY"

# Tracked or staged .env files (only .env.example is allowed).
envfiles=$(git ls-files --cached | grep -E '(^|/)\.env(\.[^/]*)?$' | grep -v -E '(^|/)\.env\.example$')
if [ -n "$envfiles" ]; then
    echo "FAIL: .env files other than .env.example are tracked or staged"
    printf '%s\n' "$envfiles" | sed 's/^/  /'
    failures=$((failures + 1))
else
    echo "PASS: no .env files other than .env.example are tracked or staged"
fi

# Nothing under data/private/ may be tracked or staged.
private=$(git ls-files --cached -- data/private)
if [ -n "$private" ]; then
    echo "FAIL: files under data/private/ are tracked or staged"
    printf '%s\n' "$private" | sed 's/^/  /'
    failures=$((failures + 1))
else
    echo "PASS: nothing under data/private/ is tracked or staged"
fi

if [ "$failures" -gt 0 ]; then
    echo "privacy check: $failures check(s) failed"
    exit 1
fi
echo "privacy check: all checks passed"
exit 0
