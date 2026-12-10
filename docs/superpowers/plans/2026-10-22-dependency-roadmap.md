# BionicShell Roadmap (dependency-ordered)

> Supersedes the phase list in `plans/2026-10-19-bionicshell-mvp.md`. Each task lists what it depends on; tasks on different branches can run in parallel. One release per task.

## Dependency summary

```
1 (Settings/Permissions)
├── 2 (Storage)
├── 3 (Session durability + multi-session)
└── 9 (Device bridge)

4 (Runtime substrate: launcher + loaders + exec/DNS shims)
└── 5 (Package repo + build pipeline)
    └── 6 (bpm client)
        └── 7 (Language runtimes: Node, Python, C/C++, Java)
            └── 8 (Agent CLIs: Pi, Hermes, OpenCode, Codex)

10 (Terminal/VTE polish) — independent, interleave anywhere
```

## 1. App Settings + Permissions page

- Depends on: nothing.
- Why: every later task needs a place to surface grants, toggles, and status. There is no such page today (drawer: Terminal, Server, Logs, Terminal transcript, Restart shell; the only Settings screen is server-only and reachable just from Server).
- Deliverables: drawer entry "Settings"; sections for permissions (state + request for each, grouped), storage mode, battery-optimization exemption, wakelock toggle, session prefs, terminal font size/colors; move the llama server settings under it; AppLog records every change.
- Verify: fresh install shows all permissions "not granted"; each request routes to the right system dialog; states refresh on resume; unit tests for the permission matrix.

## 2. Full storage access

- Depends on: 1.
- Deliverables: `MANAGE_EXTERNAL_STORAGE` + legacy R/W (≤ API 32) request flow on the Settings page; shell sees `/sdcard` directly; models, exports, logs move to user-visible storage; `sd`-style helpers; settings show the resolved path.
- Verify: `ls /sdcard/Download` from the shell; model import/export round-trip through a file manager; storage section reflects grant/revoke.

## 2a. Model system (v0.9.0) — done 2026-10-22

- Depends on: 2.
- Why: v0.8.0 only understood "import a .gguf"; models are now a curated, verifiable catalog inside the app.
- Deliverables: catalog of 6 recommended + 5 experimental models with pinned HF revisions + SHA-256; download-vs-pick dialog; in-situ shared-storage selection with copy fallback; per-model RAM-fit annotation; adaptive `Download/BionicShell_File_Cabinet` root with migration from `/sdcard/BionicShell` (stored model paths rewritten).
- Plan: `plans/2026-10-22-model-system-v0.9.0.md`.
- v0.9.1/2: models moved to app-private storage (shared-storage mmap was slow/unreliable); prompt abbreviates `$HOME` as `~` and shows full paths elsewhere.
- v0.9.3 (field log): llama-server now runs a single slot (`--parallel 1`; b11669 defaults to 4, and LFM2.5 generation collapsed to 0.46 t/s with multi-slot). Startup model migration now logs each file and a summary so silent or interrupted copies are visible.
- v0.9.4 (sampling): per-model sampler presets are applied to the single shared `llama-server` command (Qwen3.5 non-thinking/thinking, Gemma, Llama, LFM2.5, LFM2-Tool, Granite, Qwen2.5-Coder, R1, Dolphin). Reasoning defaults off; the global temperature slider is gone because presets now own temperature. Details in the model-system plan, revision v0.9.4.
- v0.9.5 (field report): threads are a 2/4/6 radio choice; `~/sdcard` symlink restored so `sd` prompts as `~/sdcard`; `dir` reduced to plain `ls`. v0.9.4 diagnostics confirmed the sampler preset and single slot; 2 threads measured ~10.9 t/s on Qwen3.5-0.8B.
- v0.9.6 (memory diagnostics): battery/charging/temperature/power-save/thermal and available RAM/swap are logged at app start, server start, trim events, and diagnostic export. Catalog pruned to sub-512 MiB models; terminal copy no longer joins rows with stale wrap flags.
- v0.9.7 (context presets): settings now offers 1K/2K/4K/8K/12K/16K/32K context with available-RAM fit colors and a suggested-settings block. Qwen3.5-0.8B field-tested at 13.09 t/s with 2 threads/2048 context.
- Verify: device pass on v0.9.0 (download hash OK, in-situ pick, migration, server start/stop unchanged).

## 3. Session durability + multi-session

- Depends on: 1.
- Deliverables: shell foreground service (specialUse), optional wakelock, battery-exemption flow, up to 4 sessions, reattach by session id, per-session exit isolation.
- Two comparison UIs over the same backend: (A) drawer/slot rows and (B) a compact tab strip. Both show `Shell 1`-`Shell 4`, running/exited state, active highlighting, `New` capped at 4, and per-shell restart/terminate. The Settings page switches modes without killing sessions.
- Verify: app backgrounded 10+ minutes keeps the shell; screen-off long job survives with wakelock on; two sessions run concurrently and can be switched without killing either PTY; killing one leaves the other alive; at 4 sessions `New` is disabled; activity rotation/return reattaches by session id.
- Trial builds: v0.9.8-A defaults to drawer; v0.9.8-B defaults to tabs. Both include the Settings toggle. v0.9.8-C consolidates them into one app; Settings > App Theme chooses Drawer / slots or Tabs.

## 4. Runtime substrate (no proot)

- Depends on: nothing (gates 5-8).
- Deliverables: `liblauncher.so` multi-call (bionic via `/system/bin/linker64`, glibc/musl via loaders, shim mode); `libgloader.so` + `libmloader.so`; `libbexec.so` exec shim; `libresolvefix.so` DNS shim; `$PREFIX` layout and `PATH` wrappers; package manifest fields (`abi`, `interp`, `needed`, `rpath`, `p_align`, `min_api`).
- Verify on the SM-S166V: run a dynamic bionic PIE from `$PREFIX`; run a glibc hello world and a musl hello world from `$PREFIX`; `curl https://example.com` under bionic and glibc; scripts with shebangs; 16 KB-aligned binaries load; child execs are re-routed (shim). If any of these fail, pull the `targetSdk 28` fallback lever and re-verify.
- Status: done 2026-11-22 (v0.10.3). Runtime matrix 15/15 `OK`, `RESULT=0` on v0.10.2; v0.10.3 keeps the same runtime substrate and fixed llama backend discovery by direct-exec'ing nativeLibraryDir targets before falling back to `/system/bin/linker64`. Qwen3.5-0.8B loads and serves on v0.10.3. v0.10.4 added Settings > Runtime > Run regression check plus a `regression-test` shell command covering the matrix, server start/chat/stop, and shell cleanup/cap; the v0.10.4 device run failed shell cleanup, and v0.10.5 fixed it. The v0.10.5 device run passed all automated checks with `RESULT=0`.
- Exit gate: document the validated matrix in the spec; decision recorded for Task 8/9 packaging. Validation and the `targetSdk 36` decision are recorded in `specs/2026-10-22-runtime-packages-device-access.md`.

## 5. Package repo + build pipeline

- Depends on: 4.
- Deliverables: `.bpkg` format + signed `index.json`; CI/Docker build pipeline with NDK r28; recipes for the seed set (`coreutils`, `bash`, `curl`, `wget`, `tar`, `unzip`, `zip`, `git`, `openssh`, `nano`, `vim`, `ca-certificates`, `findutils`, `grep`, `sed`, `procps`, `less`); license text in every package.
- Verify: index signature verifies; random package installs by hand (untar to `$PREFIX` + manifest check) and runs; `git clone` over HTTPS works from the shell.
- Decisions 2026-11-23: `bpm` is a shell + `jq` client first; Python targets bionic and glibc; Java evaluates patched OpenJDK first. Task 5 must publish `zstd` and `jq` in the bootstrap set.
- Status: in progress. Plan: `plans/2026-11-23-task5-package-repo.md`.

## 6. bpm client

- Depends on: 5.
- Deliverables: `bpm update/search/info/install/remove/upgrade/repo/verify`; dependency solver; DB at `~/.bpm/db.json`; install-time checks (`p_align`, `sha256`, conflicts, license present); atomic installs with rollback.
- Verify: install/remove/upgrade a 3-package dependency chain; corrupt package is rejected; interrupted install leaves a clean state; offline `bpm install` fails with a clear message.
- Decisions 2026-11-24: `bpm` v1 is bash + `jq` + `curl` + `openssl`; DB in app-private `~/.bpm/`; backup-and-swap rollback; repo config via `bpm repo add/remove/list`; bundled in APK and self-updating as a package.
- Status: v0.12.0 built under permanent identity `com.bionic.shell` after Play Protect flagged the old package; device verification pending. Plan: `plans/2026-11-24-task6-bpm-client.md`.

## 7. Language runtimes as packages

- Depends on: 6.
- Deliverables (in order): `nodejs` (bionic Node ≥ 22.19; unblocks npm-based tools), `python3` (CPython + stdlib + pip; Android wheels), `clang`/`llvm` + `make`/`cmake` (native builds on device), `openjdk` — evaluated against the lighter D8-dex + `app_process` path before choosing.
- Verify: `node -e`, `pip install` a small package, compile-and-run a C file, run a `.class`/jar through the chosen Java path.

## 8. Agent CLI enablement

- Depends on: 7.
- Deliverables, in order: Pi (`npm install -g --ignore-scripts @earendil-works/pi-coding-agent` on bionic Node — official Termux path); Hermes (Python + Node + ripgrep/ffmpeg packages; official Termux apt repo as reference, currently reported broken — build from source); OpenCode (v2 Node build path first; v1 Bun binary only with musl loader + `libresolvefix` + HTTP proxy experimental package); Codex (bionic/NDK fork, sandbox disabled/patched; static upstream cannot run); Grok (evaluate, likely requires static workaround).
- Verify: each CLI starts, authenticates, and completes a trivial task against the local llama.cpp server or a cloud endpoint, with logs captured in AppLog.

## 9. Device access bridge

- Depends on: 1.
- Deliverables: in-app `LocalServerSocket`; `liblauncher.so shim <name>` clients; v1 (battery, build/storage info, clipboard, TTS, vibrate, toast, share, open URL, wakelock, notification); v2 (location, camera, mic, contacts, SMS, sensors, notification listener, accessibility, usage stats); v3 (wireless-ADB pairing for `pm`/`am`/`dumpsys`/`input`, off by default).
- Verify: each shim returns correct data on the SM-S166V; revoked permission produces a clean error; settings page reflects and controls each capability; AppLog records all calls.

## 10. Terminal/VTE polish (interleavable)

- Depends on: nothing.
- Deliverables: mouse 1000/1006, OSC 52 (write-only, capped), search overlay, cursor styles, DECSCUSR, keypad/application modes polish.
- Verify: `vim`/`less`/`htop` interact correctly; OSC 52 copy lands on the Android clipboard with confirmation; search finds scrollback text.
