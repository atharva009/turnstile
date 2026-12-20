#!/usr/bin/env python3
"""Honesty gate: every number in the validation claims cites a source that contains it.

Usage (from the repository root):
    python3.12 scripts/check-honesty.py [FILE[#SECTION] ...]

Default targets: README.md, section "## How I validated it" (up to the next "## "
heading), the whole of docs/ATTESTATION.md, and the whole of docs/portfolio/CASE-STUDY.md.

Rules, per line of a target:
  - A number is a run of digits (with optional "." or "," groups) not attached to a
    letter, digit, underscore or hyphen on either side, so identifiers such as
    python3.12, D7, F1, p99, honest-4 and dates such as 2026-12-19 are not numbers.
    Markdown link targets "(...)" and the cited paths themselves are removed first.
  - A source is a repository path cited on the line that ends in a record extension
    (.md, .json, .jsonl, .csv, .txt, .xml) and exists as a file. Code paths (.py, .sh,
    .java, ...) name commands, not records, and never count as a source.
  - A line with at least one number must cite at least one existing source, and every
    number must appear in at least one of its sources (thousands separators ignored).
  - A block marker "<!-- source: PATH [PATH ...] -->" on its own line gives sources to
    the following lines, up to the next blank line (for copied tables).
  - Lines inside fenced code blocks (```) are not checked; their count is printed.
  - A line ending in "<!-- honesty-exempt: signature date -->" is skipped and printed as
    "EXEMPT <file>:<line> (signature date)", so every exemption stays visible. Only the
    reason "signature date" is accepted; a marker with any other reason is a FAIL.
Prints PASS/FAIL/EXEMPT per checked line; exits 1 on any FAIL, 2 on a usage error.
This is the honesty half of the ethics gate; the privacy half is scripts/check-privacy.sh.
Standard library only; Python 3.10+.
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_TARGETS = ["README.md#How I validated it", "docs/ATTESTATION.md", "docs/portfolio/CASE-STUDY.md"]

PATH_RX = re.compile(r"[A-Za-z0-9_./-]+\.(?:md|jsonl|json|csv|txt|xml)(?![A-Za-z0-9])")
CODE_PATH_RX = re.compile(r"[A-Za-z0-9_./-]+\.(?:py|sh|java|sql|yml)(?![A-Za-z0-9])")
LINK_TARGET_RX = re.compile(r"\]\([^)]*\)")
NUMBER_RX = re.compile(r"(?<![\w.\-])\d+(?:[.,]\d+)*(?![\w\-]|\.\d)")
MARKER_RX = re.compile(r"^\s*<!--\s*source:\s*(.+?)\s*-->\s*$")
EXEMPT_RX = re.compile(r"<!--\s*honesty-exempt:\s*(.*?)\s*-->\s*$")
EXEMPT_REASONS = {"signature date"}


def section_lines(text, heading):
    """Lines of the '## <heading>' section (up to the next '## '), with 1-based line numbers."""
    lines = text.splitlines()
    out, inside = [], False
    for i, line in enumerate(lines, 1):
        if line.startswith("## "):
            if inside:
                break
            inside = line[3:].strip() == heading
            continue
        if inside:
            out.append((i, line))
    return out


def numbers_in(line, paths):
    stripped = LINK_TARGET_RX.sub("]", line)
    for p in sorted(paths, key=len, reverse=True):
        stripped = stripped.replace(p, " ")
    return [m.group(0).rstrip(".,") for m in NUMBER_RX.finditer(stripped)]


def existing_sources(tokens, root):
    return [t for t in tokens if os.path.isfile(os.path.join(root, t))]


def source_contains(path, number, root, cache):
    if path not in cache:
        with open(os.path.join(root, path), encoding="utf-8", errors="replace") as fh:
            cache[path] = fh.read()
    text = cache[path]
    plain = number.replace(",", "")
    for candidate in {number, plain}:
        if re.search(r"(?<![\d])" + re.escape(candidate) + r"(?![\d])", text):
            return True
    # "1000" in the claim, "1,000" in the source
    if plain.isdigit() and len(plain) > 3:
        grouped = "{:,}".format(int(plain))
        if re.search(r"(?<![\d])" + re.escape(grouped) + r"(?![\d])", text):
            return True
    return False


def check_lines(numbered_lines, root):
    """Returns (results, skipped_code_lines). Each result: (line_no, status, message, line),
    where status is True (PASS), False (FAIL) or "EXEMPT"."""
    results, skipped, in_code = [], 0, False
    block_sources, cache = [], {}
    for line_no, line in numbered_lines:
        if line.strip().startswith("```"):
            in_code = not in_code
            continue
        if in_code:
            skipped += 1
            continue
        m = MARKER_RX.match(line)
        if m:
            block_sources = m.group(1).split()
            missing = [p for p in block_sources if not os.path.isfile(os.path.join(root, p))]
            if missing:
                results.append((line_no, False, "block source missing: %s" % ", ".join(missing), line))
            continue
        if not line.strip():
            block_sources = []
            continue
        exempt = EXEMPT_RX.search(line)
        if exempt:
            reason = exempt.group(1)
            if reason in EXEMPT_REASONS:
                results.append((line_no, "EXEMPT", reason, line))
            else:
                results.append((line_no, False, "exemption reason not accepted: '%s' (only %s)" % (
                    reason, ", ".join("'%s'" % r for r in sorted(EXEMPT_REASONS))), line))
            continue
        tokens = PATH_RX.findall(line)
        nums = numbers_in(line, tokens + block_sources + CODE_PATH_RX.findall(line))
        if not nums:
            continue
        sources = existing_sources(tokens, root) + existing_sources(block_sources, root)
        if not sources:
            cited = ", ".join(tokens) if tokens else "none"
            results.append((line_no, False, "numbers %s; no existing source cited (cited: %s)" % (
                ", ".join(nums), cited), line))
            continue
        unsupported = [n for n in nums if not any(source_contains(s, n, root, cache) for s in sources)]
        if unsupported:
            results.append((line_no, False, "not found in %s: %s" % (", ".join(sources), ", ".join(unsupported)),
                            line))
        else:
            results.append((line_no, True, "numbers %s found in %s" % (", ".join(nums), ", ".join(sources)), line))
    return results, skipped


def load_target(target, root):
    path, _, heading = target.partition("#")
    full = os.path.join(root, path)
    if not os.path.isfile(full):
        return None, path
    with open(full, encoding="utf-8") as fh:
        text = fh.read()
    if heading:
        return section_lines(text, heading), path
    return list(enumerate(text.splitlines(), 1)), path


def main(argv=None, root=ROOT, out=sys.stdout):
    targets = (argv if argv else None) or DEFAULT_TARGETS
    failures = 0
    for target in targets:
        lines, path = load_target(target, root)
        if lines is None:
            out.write("FAIL %s: file not found\n" % path)
            failures += 1
            continue
        if not lines:
            out.write("FAIL %s: section not found or empty\n" % target)
            failures += 1
            continue
        results, skipped = check_lines(lines, root)
        exempt = sum(1 for r in results if r[1] == "EXEMPT")
        out.write("== %s: %d lines with numbers checked, %d exempt, %d code-block lines skipped\n" % (
            target, len(results) - exempt, exempt, skipped))
        for line_no, status, msg, _line in results:
            if status == "EXEMPT":
                out.write("EXEMPT %s:%d (%s)\n" % (path, line_no, msg))
                continue
            out.write("%s %s:%d %s\n" % ("PASS" if status else "FAIL", path, line_no, msg))
            failures += 0 if status else 1
    out.write("honesty check: %s\n" % ("all checks passed" if failures == 0 else "%d FAIL" % failures))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
