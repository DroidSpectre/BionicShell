# proto_dev — isolated v0.13+ prototypes (DO NOT MERGE INTO MAINLINE)

This directory quarantines the Debian-view prototype line (v0.13.0 … v0.17.2)
so the mainline terminal work (v0.12.x) can proceed natively without APK bloat.
**Nothing in here is built, shipped, or committed to `main`.** Artifacts are
gitignored (`proto_dev/artifacts/`) and kept local-only.

## Why isolated

- v0.13.0 added a Debian bookworm view (`bpm debian`, `fakechroot` + patched
  glibc loader) with a **bundled 58 MB base image** — APK grew 21.3 MB → 76.5 MB.
- v0.14–v0.17.2 iterated on the server/llama surface atop that view. None of it
  is in the GitHub `DroidSpectre/BionicShell` history (single `main`, tag
  `v0.12.3` only). The provenance below is the complete record.

## Inventory (2026-12-10)

| Artifact | Location | Size / SHA-256 (prefix) |
|---|---|---|
| v0.13.0 APK + source zip + docs | `/sdcard/Download/BionicShell/v0.13.0/` (device) | APK 76.5 MiB, source 66.6 MiB |
| v0.17.2 APK + source zip + RELEASE notes v0.13.0–v0.17.2 | `/sdcard/Download/BionicShell/v0.17.2/` (device) | APK 76.8 MiB, source 67.2 MiB |
| LEAN source zips (58 MB debian tarball inside) | `proto_dev/artifacts/` (this dir, local copies) | v0.13.0 `406cc593…`, v0.17.2 `a880a3f8…` |
| Pre-GitHub upload history (6 commits, `main` only) | `/tmp/BionicShell-backup.git` (mirror, **ephemeral — copy before /tmp clears**) | 607 KB |
| File Cabinet logs/exports | `/sdcard/Download/BionicShell_File_Cabinet/` | — |

Duplicate local copies `/tmp/opencode/bs-lean/bs-v*.zip` are byte-identical
to the `*-LEAN.zip` files above (verified SHA-256) — safe to delete.

Key prototype files inside the zips: `scripts/debian-view.sh`,
`app/src/main/assets/debian/bookworm-aarch64.tar.zst` (58,096,473 B),
`docs/DEBIAN_VIEW.md`, `docs/PACKAGE_CATALOG.md`, `RELEASE-v0.13.0.md` …
`RELEASE-v0.17.2.md` (device `v0.17.2/` dir).

## Rules

- Mainline = `main` from `v0.12.3` (code 57) upward: next is **v0.12.4 (code 58)**.
  Version numbers 0.13+ are **reserved to this prototype line** — mainline never uses them.
- No code, assets, or docs from here merge into `main` without a fresh Gate 4 review.
  Reusable ideas (e.g. download-on-first-use instead of bundling) are reimplemented
  natively, not cherry-picked.
- Roadmap: native-first terminal layers (catalog → runtimes → prebuilt agents →
  bridge), one verified layer at a time. See `docs/` in the repo root
  (`2026-10-22-dependency-roadmap.md`, Task 5/6 plans) — those predate the fork decision
  and remain the mainline plan.
