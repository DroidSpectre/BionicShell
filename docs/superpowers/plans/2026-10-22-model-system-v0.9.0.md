# BionicShell v0.9.0 — Model System (picker, verified downloader, File Cabinet)

Status: approved catalog (user sign-off 2026-10-22). Implementation in progress.
Depends on: Task 1 (settings/permissions), Task 2 (full storage) — done.
Feeds into: Task 3 (session durability) onward.

## Goal

Replace the bare "Import a .gguf" flow with a first-class model system:

1. Before any selection, ask: **Download a model** / **Pick a model on this device** / Cancel. No scanner.
2. Curated catalog (6 recommended + 5 experimental) downloaded from **pinned, immutable Hugging Face revisions** with SHA-256 verification.
3. Picked shared-storage files run **in situ** when they resolve to a real path; copy-into-app-folder is only a fallback for unresolvable providers, with a size warning.
4. Adaptive "File Cabinet" root under the system Downloads directory (never a hardcoded `/sdcard`), migrated in place from the old `/sdcard/BionicShell`.
5. RAM-fit annotation for every local model (~file x 1.25 + 64 MB per 1024 ctx vs total RAM).

## Non-goals (v0.9.0)

- No model scanner / auto-discovery.
- No resumable downloads, no mirror rotation, no download queue.
- No auto-changes to server context/threads when a model is selected (recommendation is shown, not applied).
- No `--parallel` changes: llama-server default is already 1 slot; catalog notes forbid raising it for LFM2.x (llama.cpp #29002).

## Catalog (all pins re-verified against HF API 2026-10-22)

Download URL pattern: `https://huggingface.co/{repo}/resolve/{revision}/{file}`
Source page pattern: `https://huggingface.co/{repo}/tree/{revision}`

### Recommended (6)

| # | Display name | Repo @ revision | File | Bytes | SHA-256 | License | Arch | Notes |
|---|--------------|-----------------|------|-------|---------|---------|------|-------|
| 1 | Qwen3.5-0.8B IQ4_XS | `unsloth/Qwen3.5-0.8B-GGUF` @ `6ab461498e2023f6e3c1baea90a8f0fe38ab64d0` | `Qwen3.5-0.8B-IQ4_XS.gguf` | 492,605,696 | `619917ae92f61eb6515a7070e944a0a7c2b198a2cf6536386f475485188a36ff` | apache-2.0 | qwen35 | Recommended ctx 4096; text-only GGUF (no vision projector) |
| 2 | Gemma-3-270M-it IQ4_XS | `unsloth/gemma-3-270m-it-GGUF` @ `c90975dbd40c0c7b275fefaae758c3415c906238` | `gemma-3-270m-it-IQ4_XS.gguf` | 240,858,144 | `65eb71797c24990014612b9e9eaf6cdc79e30a7d422d82f8df18290963615b7a` | gemma | gemma3 | Tiny general assistant |
| 3 | Llama-3.2-1B-Instruct IQ4_XS | `bartowski/Llama-3.2-1B-Instruct-GGUF` @ `067b946cf014b7c697f3654f621d577a3e3afd1c` | `Llama-3.2-1B-Instruct-IQ4_XS.gguf` | 743,141,504 | `69e85c871a13a99e4008c09916a957d170e4e5623a5b2e06be46408029a7afba` | llama3.2 | llama | |
| 4 | LFM2.5-1.2B-Instruct Q4_K_M | `LiquidAI/LFM2.5-1.2B-Instruct-GGUF` @ `8ed288026e23958ad9dfa92d53ed773a8eee7125` | `LFM2.5-1.2B-Instruct-Q4_K_M.gguf` | 730,895,168 | `b1b3de114215d9507409a662a501a631095a479a419584e8a2ded6304b19b4f5` | other (LFM Open License 1.0) | lfm2 | No IQ4_XS published; keep `--parallel 1` (default) |
| 5 | Granite-4.0-1B IQ4_XS | `unsloth/granite-4.0-1b-GGUF` @ `cfdca559b6af6d2d6c443a5e51d8700ec04d67c9` | `granite-4.0-1b-IQ4_XS.gguf` | 936,974,432 | `28d7656cfcce531d113d19b00c374e47f3f8dd20855e1bb2c0e98587f4f05b0e` | apache-2.0 | granite | Dense tenant (1.63B total, user-approved exception); ctx cap 131072 ("fits" estimate at device default 4096) |
| 6 | Granite-4.0-350M IQ4_XS | `unsloth/granite-4.0-350m-GGUF` @ `d6a88cd56438020200760fd8bc03670db0e13fa0` | `granite-4.0-350m-IQ4_XS.gguf` | 221,818,656 | `ae79acd677add0b5acb0d8b250902e72bd9dc329eb21ff1182b9510bdb96825a` | apache-2.0 | granite | Replaces SmolLM2-360M; ctx 32768 native |

### Experimental (5) — flagged section in UI

| # | Display name | Repo @ revision | File | Bytes | SHA-256 | License | Arch | Notes |
|---|--------------|-----------------|------|-------|---------|---------|------|-------|
| 7 | Qwen2.5-Coder-1.5B-Instruct IQ4_XS | `bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF` @ `1af47f78b1f9b0c242fabe43f7a365d5a67f3207` | `Qwen2.5-Coder-1.5B-Instruct-IQ4_XS.gguf` | 895,732,000 | `aef1c721b1624ccce701144d6908f01ac24cd17e33dc70a47ab37a3417458750` | apache-2.0 | qwen2 | Coding |
| 8 | DeepSeek-R1-Distill-Qwen-1.5B UD-IQ4_XS | `unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF` @ `3cb4d15544a2a5e07439592b9a0965b6445fbd34` | `DeepSeek-R1-Distill-Qwen-1.5B-UD-IQ4_XS.gguf` | 1,098,800,224 | `efbcbae4d701b0720af39335015f9c2b099698eaeab4a888b7d56a50abe2accd` | apache-2.0 | qwen2 | Reasoning; expect long outputs |
| 9 | LFM2-1.2B-Tool Q4_K_M | `LiquidAI/LFM2-1.2B-Tool-GGUF` @ `e7ec4149433c75d4bb53a0742ee1ebde7fcbd183` | `LFM2-1.2B-Tool-Q4_K_M.gguf` | 730,894,048 | `3a942f51f9f3088c0b502b61ee49480a3d8c54de369f9c53ee5668419caf67a7` | other (LFM Open License 1.0) | lfm2 | Tool calling |
| 10 | Dolphin3.0-Qwen2.5-1.5B IQ4_XS | `bartowski/Dolphin3.0-Qwen2.5-1.5B-GGUF` @ `0ff632a6d9820453a9d38dbb3fb9b476d6a3f5a9` | `Dolphin3.0-Qwen2.5-1.5B-IQ4_XS.gguf` | 895,734,848 | `248e459e292304eaea9947628af229c5daa6817832a35e317aa34eabc3231c6f` | apache-2.0 | qwen2 | Finetuned chat style |
| 11 | Huihui-Qwen3.5-0.8B-abliterated i1-IQ4_XS | `mradermacher/Huihui-Qwen3.5-0.8B-abliterated-i1-GGUF` @ `4fade25176da43736bf43f5f81433f1aff0e741f` | `Huihui-Qwen3.5-0.8B-abliterated.i1-IQ4_XS.gguf` | 486,394,624 | `4707c2e57a7c15bb9fded64bdc4d8a54d2c7162c69b0bb5dd01a356dff41ac19` | apache-2.0 (base) | qwen35 | **Uncensored** — explicit warning dialog; mradermacher is the documented exception to the first-party policy (huihui publishes no GGUF) |

Retired in v0.9.0: SmolLM2-360M (bartowski), LFM2-700M (unsloth), Granite-3.1-1B-A400M (bartowski). Existing local files are not deleted; they simply disappear from the catalog UI.

## Provenance policy (applies to catalog changes)

- First-party publishers (IBM/LiquidAI/unsloth/bartowski) only; verified quantizers allowed.
- Every entry carries repo + immutable commit revision + SHA-256 + license name + byte size.
- Closed-model distill claims are banned (e.g. "Opus-distill" repos). Uncensored variants must be flagged with a warning. Low-download unverified repackagers are skipped (NasledieLab, SicariusSicariiStuff).

## Design

### File Cabinet (`SharedStorage`)

- Downloads dir resolution (first hit wins, logged once at startup):
  1. `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)` when it exists as a directory,
  2. `<externalStorageDirectory>/Download` fallback.
- Cabinet root: `<downloads>/BionicShell_File_Cabinet` with `models/`, `logs/`, `exports/`.
- Migration: when `ensure()` runs and the new root does not exist while `/sdcard/BionicShell` does, `renameTo` the old root (same volume → instant), then log `storage: migrated ...`. If both exist, leave the old tree alone and log it.
- `RuntimePaths` keeps `BIONIC_ROOT` pointing at the cabinet; `sdc` alias becomes `cd "$BIONIC_ROOT"` (no hardcoded path).

### Picker (`ServerActivity` + `ModelPickerActivity`)

- `ServerActivity.chooseModel()` now always shows the 3-way dialog: Download / Pick on this device / Cancel. The empty-state variant embeds the same choices.
- `ModelPickerActivity` lists Recommended (6) and Experimental (5) rows: name, size, RAM estimate + fit class, tags, downloaded marker.
- Detail dialog per model: description, notes (ctx recommendation, parallel note, uncensored warning), license, source URL; buttons Download / Use existing / Cancel.
- Download runs a thread + horizontal-progress dialog with Cancel; on success SHA-256 verified file is renamed into `models/` and returned to `ServerActivity`.
- Pick flow: `ACTION_OPEN_DOCUMENT` → `StoragePathResolver` tries in-situ (docId `primary:`/`raw:`/SD-card volume, or `file:` scheme); on success select directly ("Using in place"). Else (e.g. `msf:` providers) show size + "requires copying" dialog, then reuse `ModelRepository.importFromUri` copy path.

### Downloader (`ModelDownloader`)

- `HttpURLConnection` GET of the pinned resolve URL, redirects followed, User-Agent `BionicShell/0.9`, connect 15 s / read 60 s.
- Streams to `models/.download-<id>.part` while hashing; progress callback throttled; cancel flag forces disconnect; `.part` deleted on cancel/error.
- Free-space preflight via `StatFs` (needs size x 1.05).
- Final check: lowercase hex digest must equal catalog SHA-256; on mismatch delete and surface "SHA-256 mismatch" without installing.

### RAM fit (`RamFit`, pure)

- `estimateBytes(fileBytes, contextSize) = fileBytes * 5 / 4 + 64 MB * (contextSize / 1024)`.
- Classes vs total RAM: `FITS` < 50%, `TIGHT` < 75%, `OVER` otherwise. Display uses `Formatter.formatFileSize`.
- Classes vs currently available RAM: `FITS` at 60% or less, `TIGHT` up to 110%, `OVER` above that. Settings uses this for its green/yellow/red preset labels and for the suggested context; the context presets are 1K, 2K, 4K, 8K, 12K, 16K, and 32K.

## Files

New (main): `ModelCatalog.java`, `ModelDownloader.java`, `ModelPickerActivity.java`, `RamFit.java`, `StoragePathResolver.java`.
Edits: `SharedStorage.java` (adaptive root + rename migration), `RuntimePaths.java` (alias), `ServerActivity.java` (3-way flow, in-situ pick, copy fallback warning, picker result), `AndroidManifest.xml` (register picker activity), `version.properties` (16 / 0.9.0).
New (test): `ModelCatalogTest.java`, `StoragePathResolverTest.java`, `RamFitTest.java`.
New (docs): this file.

## Tests / verification

- JUnit (JVM): catalog invariants (11 entries, unique ids, 64-hex sha256, 40-hex revisions, `.gguf` names, 6+5 split, uncensored flag carries warning text), `resolveDocId` table, `RamFit` boundaries.
- `python3 scripts/build.py check` (Java 6 style gate + tests) and `test` before release; `release` builds the signed debug APK.
- Device pass after install: migration of `/sdcard/BionicShell` → `Download/BionicShell_File_Cabinet`, download of Gemma-3-270M (smallest) with hash OK, in-situ pick of an existing `<Downloads>` gguf, copy fallback from a content provider, RAM notes, start/stop server unchanged.

## Revision v0.9.1 (2026-10-22) — models move inside the app

Field report: running `.gguf` from shared storage (FUSE) reduced generation speed and produced erratic output.

- Models now always live in app-private storage (`RuntimePaths.models` = `getFilesDir()/models`), for downloads and picked files alike. Picked files are always copied; the in-situ path (`StoragePathResolver`) is removed.
- Startup migration: `.gguf` files are copied from `Download/BionicShell_File_Cabinet/models` and `/sdcard/BionicShell/models` into internal storage, the saved model path is rewritten, sources are deleted only after a size-verified copy, and empty source dirs are removed. A selected model outside app storage is also copied once (original file kept).
- The shared cabinet keeps `logs/` and `exports/` only; `BIONIC_ROOT` and the `sdc` alias are unchanged.
- Prompt is now adaptive (mksh-safe PS1 via command substitution): `~` at home, `~/…` below home, full absolute path elsewhere. No extra symlinks; `sd`/`sdl`/`sdc` keep their previous targets.

## Revision v0.9.2 (2026-10-22) — keep existing shell commands

- Reverted the `~/sdcard` symlink; `sd`/`sdl` keep pointing at `/sdcard` and the prompt stays adaptive.

## Revision v0.9.3 (2026-10-22) — field log follow-up

Device log (SM-S166V, 0.9.2) showed `n_slots = 4` even with `-c 4096`, and LFM2.5-1.2B generation at 0.46 t/s.

- llama-server is now always started with `--parallel 1`: this build defaults to four slots, which defeats the LFM2.x workaround and adds per-slot overhead. The app is single-user, so one slot is correct.
- Startup model migration now logs each copy (`models: migrating <name> (<MB> MB)`), conflicts, failures, and a final summary; the background thread also catches unexpected throwables. The previous version could copy for a long time (or fail) with no log line at all.
- Observed device ceiling for Qwen3.5-0.8B IQ4_XS: prompt ~21–23 t/s, generation ~5–6 t/s cold, dropping toward ~2 t/s when the phone is hot; `tg_3s` swings indicate thermal/CPU contention, not storage (external and internal runs are nearly identical).

## Revision v0.9.4 (2026-10-23) — per-model sampling presets

Research: Qwen3.5-0.8B defaults to non-thinking, and the vendor warns it can loop in thinking mode; Unsloth/Qwen benchmark settings use `temp=0.7, top_p=0.8, top_k=20, min_p=0, presence=1.5` for non-thinking and `temp=1.0, top_p=0.95` for thinking. LFM2.5 wants near-greedy sampling (`temp=0.1, top_k=50, repeat=1.05`); LFM2-Tool wants greedy (`temp=0`). Granite 4.0 recommends `temp=0, top_p=1, top_k=0`; Llama 3.2 `temp=0.6, top_p=0.9`; Gemma 3 `temp=1.0, top_p=0.95, top_k=64`. All values are now applied as `llama-server` defaults, so clients that do not send their own sampler parameters get the right behavior.

- All models still use the same `liblauncher.so` + `llama-server` command. A preset (six sampler values) is selected by the model's file name and appended to that single command; unknown/imported GGUFs get a generic preset.
- Qwen3.5-0.8B and the Huihui abliterated variant have two presets: non-thinking (default) and thinking (used only when the reasoning toggle is on).
- Reasoning now defaults to off for fresh installs: that matches Qwen3.5-0.8B's default and avoids its documented thinking loops; DeepSeek-R1 still thinks because its template does not use the toggle.
- The global temperature slider was removed; it would silently override the per-model preset. Context, threads, and the reasoning toggle remain global.
- CLI flags are the b11669 spellings: `--temp`, `--top-p`, `--top-k` (0 disables), `--min-p`, `--repeat-penalty`, `--presence-penalty`. `--jinja` and `--reasoning-format deepseek` are already the b11669 server defaults.
- Added coverage for preset values, file-name lookup, and the generated arg list.

## Revision v0.9.5 (2026-10-23) — v0.9.4 field-report follow-up

Field report: GitHub `v094_reports.txt` (SM-S166V, 0.9.4).

- Server threads are now a 2/4/6 radio choice instead of the 1–64 SeekBar. Stored values are normalized (1–2 → 2, 3–4 → 4, 5+ → 6), and old slider values cannot leave the app with an unselectable count.
- Restored the `$HOME/sdcard -> /sdcard` symlink. `sd` now changes through it, so the prompt shows `~/sdcard`; if the link cannot be created, the alias falls back to `cd /sdcard`. `sdl`/`sdc` keep their existing targets.
- `dir` is now plain `ls` instead of `ls -al`: directory dumps are shorter and avoid the long wrapped metadata lines shown in the report. `ll` remains `ls -al` when detail is needed.
- Diagnostics confirmed the v0.9.4 sampler preset (`temp=0.7 top_p=0.8 top_k=20 min_p=0.0 repeat=1.0 presence=1.5`) and `n_slots=1`. With 2 threads, Qwen3.5-0.8B ran at ~10.9 t/s; earlier 4-thread runs ranged ~5.3–9.4 t/s.
- The old `temp=0.70` settings lines and invalid-API-key warnings in the report predate v0.9.4 or come from a client using a stale key.

## Revision v0.9.6 (2026-10-24) — memory diagnostics and catalog pruning

Field data on the SM-S166V showed 760–830 MiB available RAM and 2.0–2.4 GiB of swap in use before a model was loaded. Qwen3.5-0.8B decoded at 5.09 t/s with 2 threads, 3.95 t/s with 4, and 1.92 t/s with 6; the phone was charging during the tests, so thermal state was also a confounder.

- Added battery diagnostics: level, charging state/plug type, battery temperature, power-save mode, and thermal status.
- Added memory diagnostics: `MemAvailable`, total RAM, low-memory flag, and used/total swap from `/proc/meminfo`.
- Logged at app start, server start, diagnostic export, and `onTrimMemory`; server start also records model size, context, and threads.
- Terminal copy no longer inherits stale `wrapped`/`hardBreak` flags when a row is rewritten or cleared, which previously joined a command with the following output.
- Catalog reduced to models at or below 512 MiB: Qwen3.5-0.8B IQ4_XS, Gemma-3-270M-it IQ4_XS, Granite-4.0-350M IQ4_XS, and the Huihui Qwen3.5-0.8B abliterated variant. The 1B+ models were removed because they do not have reliable headroom on this 4 GB device; they can be restored later.
- Qwen3.5 and Huihui notes now recommend 2 threads and suggest 2048 context when free RAM is below 1 GiB.

## Revision v0.9.7 (2026-10-24) — context presets and suggested settings

The v0.9.6 device test (Qwen3.5-0.8B, 2 threads, 2048 context, unplugged) decoded at 13.09 t/s with prompt processing at 28.73 t/s; 4 threads/4096 context had decoded at 3.95 t/s.

- Context is now a fixed seven-choice radio list: 1K, 2K, 4K, 8K, 12K, 16K, 32K. Each choice is colored against currently available RAM (green comfortable, yellow tight, red relies on swap), using the model file size for the estimate.
- A suggested-settings block shows the selected model, selected context estimate, available/total RAM, swap use, and suggested context/threads. The suggestion picks the largest preset that is not red; on this 4 GB device it recommends 2 threads.
- Source defaults remain 4096 context and 4 threads; the suggestion block is advisory. Existing saved settings are mapped to the nearest preset.
- Roadmap Task 3 is capped at four sessions, with explicit per-session switch/new/terminate behavior.

## Release checklist

1. `version.properties` → `versionCode=16`, `versionName=0.9.0`.
2. `python3 scripts/build.py check` clean; `test` clean.
3. `python3 scripts/build.py release`; export APK + source snapshot to `/sdcard/Download/BionicShell/v0.9.0/`.
4. Update roadmap doc: mark model system done between Task 2 and Task 3.
