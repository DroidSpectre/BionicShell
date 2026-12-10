# Task 1 — Settings & Permissions page

Dependency: none (roadmap item 1). One release: v0.7.0.

## Scope

A single hub for grants, status, and navigation, reachable from the terminal drawer.

- New `AppSettingsActivity` ("Settings"), programmatic UI in the style of ServerActivity.
- Sections:
  - **STATUS** — app version, device, Android/SDK, ABI; shell state; server state.
  - **PERMISSIONS** — rows driven by a pure-logic `PermissionMatrix`:
    - Notifications (`POST_NOTIFICATIONS`, API 33+ runtime): request / manage.
    - All files access (`MANAGE_EXTERNAL_STORAGE`, API 30+ special): grant / manage via system dialog.
    - Battery optimization exemption (API 23+ special): request / manage; falls back to the settings list if the direct request is unavailable.
  - **SERVER** — link to the existing server settings screen (kept reachable from ServerActivity too).
  - **DIAGNOSTICS** — link to Logs (system channel).
- Manifest gains `MANAGE_EXTERNAL_STORAGE`, legacy external read/write (for API ≤ 32/29), `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and the new activity.
- AppLog records every permission action and page open.
- Drawer gains a "Settings" entry after "Server".
- `build.py` drops the 35 MiB hard cap (2026-10-22 directive: no size cap); APK size is logged only.

## Deferred to later tasks

- Shell visibility of `/sdcard` and storage-mode behavior: Task 2.
- Wakelock toggle, session prefs: Task 3.
- Device capability toggles: Task 9.
- Font size / colors: Task 10.

## Verification

- Unit tests for `PermissionMatrix` (SDK gating, state mapping, order).
- `python3 scripts/build.py test` passes (includes Java 6 check).
- On device (SM-S166V, Android 16): drawer → Settings shows three permission rows with live state;
  notification request shows the system dialog; all-files opens the system grant screen;
  battery request opens the exemption dialog; state text refreshes after returning; Logs shows the actions.
