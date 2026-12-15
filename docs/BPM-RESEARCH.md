# bpm research memo — patterns from mature package managers

Status: research only (2026-12-15). No `bpm` behavior changes proposed
by this memo beyond what already landed in the prebuilt-prefix plan
(DB/config inside `$PREFIX`, ABI pinning). Written against
`scripts/bpm.sh` (~660 lines, bash) + `scripts/bpkg.py` as they exist
today.

## What bpm already gets right

Comparing against apk (Alpine), pacman (Arch), apt/dpkg (Debian),
mpkg (shell), and bpkg (shell package manager):

- **Signed index, verified before use.** `bpm update` fetches
  `index.json` + detached ECDSA signature and rejects on mismatch,
  like apk's signed APKINDEX and apt's Release signing. Tamper and
  wrong-key cases are tested (`test_tampered_index_rejected`).
- **Per-package hash pinning.** Index carries SHA-256 per `.bpkg`;
  payload hash re-checked against manifest at install. Corrupt-cache
  rejection is tested.
- **Atomic-ish installs with journal rollback.** `install.journal` +
  `db.journal` + backups; interrupted installs recover on next run
  (tested). Closest mature analog: dpkg's status journaling, pacman
  transaction hooks.
- **Dependency resolution with provides/conflicts.** Recursive
  resolver with cycle detection, `provides` virtual packages, and
  conflict refusal on install. Comparable to apk world-file semantics
  in miniature.
- **Single-writer lock.** `bip_acquire_lock` with EXIT-trap rollback —
  the same mutual-exclusion idea as dpkg's lock and pacman's
  `db.lck`.
- **ABI pinning per repo.** Manifest ABI must equal repo ABI
  (tested in both directions). No mature manager has a direct analog
  because none is multi-libc; this is our extension, and it works.

## Gaps vs mature managers (documented, not yet fixed)

1. **No version constraints.** `depends` are bare names. apk/pacman
   support `>=`, `~=`; dpkg supports `Depends: pkg (>= 1.2)`. bpm
   resolves "newest in index" only. Adding constraints touches the
   manifest format (v1) — needs a format decision first.
2. **No repository priorities or multiple-repo merge.** `default_repo`
   is singular for resolution; other repos are reachable only via
   explicit repo-scoped installs. apt/apk merge all enabled repos
   with priority rules.
3. **No orphan/autoremove tracking.** `remove` refuses packages still
   depended on (good), but nothing tracks "installed as dependency"
   vs "explicitly requested" (pacman's install reason, apt's
   auto-marked). Orphan cleanup is manual today.
4. **No file-conflict detection across packages.** Two packages
   shipping the same path overwrite silently (backup preserves the
   old file for rollback, but the conflict is not reported). dpkg
   and pacman both hard-fail. Worth adding: check DB file lists
   before copy.
5. **No maintainer scripts.** Packages are pure payloads. Termux runs
   `postinst` in its second stage; dpkg/pacman run pre/post scripts.
   Our prebuilt prefix reserves a postinst hook dir (second stage
   mechanism exists, ships empty). If a future package needs one,
   define the contract then — do not invent it speculatively.
6. **Downgrade/upgrade asymmetry.** `upgrade` reinstalls newest;
   no downgrade path, no version pinning (`pkg=1.2.3`) syntax.
7. **Cache growth.** Downloaded `.bpkg`s accumulate in `$BIP/cache`
   with no eviction/`clean` command (apk cache clean, pacman -Sc).
8. **No signature on individual packages.** Trust is index-only
   (same as apt by default, weaker than apk v3 per-package sigs).
   Acceptable while the index key is safe; revisit if repos ever
   come from untrusted mirrors.

## Patterns worth adopting later (in rough priority order)

1. **File-conflict hard-fail** (#4) — small, high value, no format change.
2. **Install-reason tracking** (#3) — one extra DB field; enables
   future autoremove.
3. **Cache clean** (#7) — trivial.
4. **Version constraints** (#1) — format v2 decision; do it with the
   first package that actually needs it, not preemptively.
5. **Maintainer-script contract** (#5) — only when a real package
   needs a postinst.

## What we deliberately do not copy

- **apt's rootfs assumptions** (dpkg database layout, `/etc` writes,
  maintainer-script privileges): irrelevant to a single-prefix
  unprivileged sandbox.
- **pacman's partial-upgrade hazard** (`-Sy` without `-u`): bpm's
  `update` + `install` split already encodes the safe order.
- **apk's world-file complexity:** single default repo + explicit
  `repo add` is simpler and sufficient at our catalog scale.
- **bpkg (shell) fetch-anything model:** no integrity story; our
  signed-index model is strictly stronger for a system catalog.

## Bottom line

bpm's core (signed index, hash pinning, journal rollback, lock,
resolver with provides/conflicts, ABI pinning) already matches the
safety-relevant behaviors of mature managers. The gaps are
convenience and scale features, not correctness holes. The prebuilt
prefix (truthful DB from first launch) removed the largest practical
gap — day-one DB lies — without touching bpm's install path.
