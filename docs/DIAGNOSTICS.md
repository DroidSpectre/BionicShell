# BionicShell Diagnostics — Level 1–10 System Diagnostic Kit (0.13.0)

Status: implemented 2026-12-30. This document is the research record
and the level map. Levels are **kept updated with app changes each
version build** — when a suite gains a test, it lands at its level
here and in `DiagnosticLevels.java` in the same commit.

## 1. What we test, and what industry does

### Industry reference points (research summary)

| System | What it tests | How (harness) | Lesson for us |
|---|---|---|---|
| Android CTS/VTS (AOSP) | Framework/HAL/kernel conformance; kselftest + LTP on-device | Trade Federation host harness, sharded, retry-failures-only | Host-orchestrated, on-device execution; levels = API → HAL → kernel. We mirror: PTY in-app harness, cumulative levels. |
| POSIX PTS / VSC-PCTS (Open Group) | POSIX.1 assertions: definitions/headers, interfaces/behavior; 6,000+ tests (VSX) / 418 shell tests | TET harness; M-N.c/.sh numbered per assertion; speculative tests = PASS if run finishes | Numbered assertions + expected behavior is the gold standard. Our fn-* markers follow the same idea at app scale. |
| LTP (Linux Test Project) | Kernel syscalls under stress/edge cases | C testcases, result codes PASS/FAIL/BROKEN | Stress + boundary cases belong at the top levels (our L9). |
| PC-Doctor / factory tools | Hardware components, lifecycle data capture | Scriptable test automation, detailed reports | User-facing labeled tests + single exportable report (our Log page bundle). |

### How we differ (honestly)

- **No external harness.** Everything runs in-app through a real PTY
  shell (`PtyChecks`), because our failures *are* PTY/loader/exec
  failures — a host harness over adb/Latchkey would miss them.
- **No conformance claims.** We smoke-test behavior (exit 0 + marker),
  we do not certify POSIX conformance. PTS-style assertion numbering
  is adopted only as stable test IDs (`fn-*`, `T*`, `meta-*`).
- **Meta-tests are first-class (L9).** Industry puts harness
  self-checks in CI; we put them in the kit because our harness
  (PTY delta parsing) caused real false failures (T2 count, fn-verify
  marker race). L9 checks the checker.

## 2. Level map (cumulative: level N runs 1..N)

| Level | Label | Suite | Side effects |
|---|---|---|---|
| L1 | Runtime Engines | Loader fixtures ×2 + nocopy (15 checks) | none |
| L2 | Package Manager | prefix/db/index + `bpm version/update/verify` | index refresh |
| L3 | Tool Versions | 24 `--version` smokes (incl. rsync, script) | none |
| L4 | Core Workflows | fileops, textpipe, findxargs, archives | scratch `$HOME/t20fn` |
| L5 | Advanced Workflows | diffpatch, git, tmux, ed/dash, jq/ssl, curl, loaders, sshkey, clean, shellenv, proc | scratch only |
| L6 | Interactive Apps | nano/less/tmux launch-close + less-pipe | temp files |
| L7 | Package Lifecycle | Verify40 battery (remove/reinstall rsync) | **mutating** |
| L8 | Server & Shells | server start/chat/stop + shell cap/cleanup | server lifecycle |
| L9 | Meta & Stress | marker/anchored-count/labels checks + runtime repeat + concurrency gate | none |
| L10 | Full Diagnostic | L1–L9 + `FullDiagnostic` superset | as above |

Legacy entry points preserved: Runtime / Regression / Full suites
still write `runtime-test.txt` / `regression-test.txt` /
`full-diagnostic.txt`; each level also writes `level-N.txt`.
App Settings → DIAGNOSTICS exposes ten labeled buttons; while any
level runs, all buttons disable (running level shows progress text).

Cabinet test files: `t20-terminal-tests.txt` (T01–T20) is fully
covered in-app now (T14 shellenv → fn-shellenv, T16 less-pipe →
L6, T17 proc → fn-proc). One-off batteries (`verify36/37/38/39`,
`tier2-verify`, `offline36-verify`) are historical; `verify40.sh`
remains as the terminal equivalent of L7. `llama-clone-build.txt`
is a user-workflow test, not a diagnostic.

## 3. Log export (single file)

Logs → **Save report** writes one combined file
(`bionicshell-report-<stamp>.txt`: device header + System/Terminal/
Server channels + diagnostic summaries via AppLog buffers).
**Share report** sends the same text. Per-channel Save retired.

## 4. Versioning rule

Diagnostic changes are project-level changes: they bump the minor
version (0.13.0 for this kit). Every future app change that adds a
user-visible surface adds/updates its level test in the same commit.
