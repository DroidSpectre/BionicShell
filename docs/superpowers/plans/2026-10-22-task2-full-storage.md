# Task 2 — Full storage access

Dependency: Task 1 (Settings & Permissions page). One release: v0.8.0.

## Decisions

- Shared root: `/sdcard/BionicShell` (resolved through `Environment.getExternalStorageDirectory()`), user-visible in file managers.
- `$HOME` (shell cwd) stays app-private; `$PREFIX` will stay app-private when packages land (Task 4-6).
- New models and logs live in the shared root; existing app-private models stay usable and are still listed (no automatic multi-hundred-MB copy).
- Logs migrate: on first launch with access, legacy log files are copied into the shared logs dir; new lines go there.
- Legacy devices (API ≤ 29) get a runtime `READ/WRITE_EXTERNAL_STORAGE` row; API 30+ uses all-files access.

## Implementation

- `SharedStorage`: root/models/logs/exports, availability (all-files on API 30+, write permission below), `ensure()`.
- `RuntimePaths`: models/logs resolve to shared storage when available; legacy getters; `.mkshrc` gains `dir`, `sd`, `sdl`, `sdc` helpers; environment exports `BIONIC_ROOT`.
- `ModelRepository`: lists shared models first, then legacy app-private models, de-duplicated by name; imports write to the primary (shared) dir.
- `AppLog`: picks the shared logs dir when available and copies legacy files once.
- `PermissionMatrix`: add `KIND_LEGACY_STORAGE` (API 23-29) with max-SDK filtering; shared state helper gains the legacy flag.
- `AppSettingsActivity`: legacy storage row + action; STORAGE section shows shared root, resolved models and logs paths.
- Log fixes from the v0.7.0 device run: format saved temperature, suppress "log read error/output ended" on intentional server stop.

## Verification

- Unit tests: matrix SDK boundaries (29/30, 32/33), legacy state, existing 86 tests.
- Device: grant all files on the Settings page; shell `ls /sdcard` and `ls /sdcard/BionicShell` work;
  new model imports land in `/sdcard/BionicShell/models`; after an app restart logs appear in
  `/sdcard/BionicShell/logs`; `dir`/`sd`/`sdl`/`sdc` aliases work; server start/stop log is clean.
