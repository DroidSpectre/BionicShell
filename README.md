# BionicShell

**A terminal + PTY shell environment for Android — without proot.**

**For phone owners who want a real terminal on the phone itself:**
BionicShell runs native terminal sessions (no proot), installs a small
signed package set (`bash`, `curl`, `jq`, …) with its `bpm` manager, and
can run small LLMs fully on-device. This release is the pre-Debian base
line — simpler and smaller; Debian/Vane features from later versions are
intentionally not included here (see Status note).

![Version](https://img.shields.io/badge/version-0.12.28-blue) ![License](https://img.shields.io/badge/license-Apache--2.0-green)

> **Current release:** [`v0.12.25`](https://github.com/DroidSpectre/BionicShell/releases/tag/v0.12.25) (latest signed GitHub tag; newer exports in device Downloads `BionicShell/v0.12.x/`)
> — verify with `SHA256SUMS`, then follow [Install](#install).

Package: `com.bionic.shell` · Version: `0.12.28` (`versionCode=84`, loader restoration + package hardening + offline caches; see Releases)

## Why use it

- A native PTY terminal (no proot) with sessions, selection, and crash-tolerant logging.
- Signed bootstrap packages (`bash`, `curl`, `jq`, `openssl`, `zstd`, …) installed into `$PREFIX` by `bpm` from a bundled, signature-checked pool.
- Dual runtime tiers (glibc + musl loaders) so both library worlds run on one device.
- Optional llama.cpp inference entirely on-device (payload fetched separately; not vendored in this source snapshot).

## Status

- Version: **0.12.28** (`versionCode=84`) — first fully-green diagnostics since v0.12.4 (runtime 15/15, regression + full-diagnostic `RESULT=0`, device-verified 2026-12-17); offline WORK/pool caches + `findutils` bundled.
- Download: GitHub Releases (latest signed tag `v0.12.25`; `v0.12.26+` exports in device Downloads `BionicShell/v0.12.x/` with `SHA256SUMS`).
- Builds are Gradle-free ECJ/D8 (`scripts/build.py`); unit tests run on a portable JRE. APKs are debug-signed for manual install.
- Works on arm64 Android 8+ devices; tested on current Samsung phones.

> **Scope notice:** Debian package access (`bpm debian`, bookworm view) and
> Vane integration landed in `v0.13.0`+ (APK 77 MB). This repository's `main`
> intentionally stops at the pre-Debian `v0.12.x` base. See `docs/` plans,
> `research/BionicShell_Glibc_Implementation_Research.md`, and the on-device
> `/sdcard/Download/BionicShell/v0.13.0/` notes for that later line.

## What it does

- **PTY sessions:** `MainActivity` + `PtyNative` drive a real pseudo-terminal; sessions survive with selection, resize, and log capture (`AppLog`, `CrashLog`).
- **Package system:** recipes under `packages/<name>/recipe.sh` build signed `.bpkg` files into `app/src/main/assets/bootstrap/pool/`; `scripts/bpm.sh`/`bpkg.py` manage the on-device prefix and the bundled-repo fallback (`PackageRepository` checks `etc/bpm/repo/<channel>/<arch>/index.json` first).
- **Runtime tiers:** glibc + musl loaders under `third_party/runtime/` are copied into the APK (`libgloader.so`/`libmloader.so`) and unpacked to `$PREFIX/lib/{glibc,musl}` on first use. Bionic binaries always use the device linker.
- **LLM payload (optional):** `LlamaController`/`LlamaService` expect llama.cpp `.so` files fetched by `scripts/fetch_llama.py` into `app/src/main/jniLibs/` (gitignored; `libzstd.so` is the only tracked native lib). Without the payload the shell still runs; LLM features stay inert.

## Install

1. Download `BionicShell-v0.12.3.apk` from the [v0.12.3 Release](https://github.com/DroidSpectre/BionicShell/releases/tag/v0.12.3) and verify:

   ```sh
   sha256sum -c SHA256SUMS
   ```

2. Tap the APK in the file manager (allow installs from that source).
3. Open BionicShell, grant storage (All-files on Android 11+) when prompted, then start a session.

First launch unpacks the bootstrap pool into the app prefix; `bpm` then manages packages offline from the bundled index.

## For developers: building from source

Gradle-free (ECJ → D8 → apksigner). From a checkout:

```sh
git clone https://github.com/DroidSpectre/BionicShell.git
cd BionicShell
python3 scripts/build.py apk        # or: check | test | release | info
```

Toolchain (env-overridable, see `scripts/build.py` header + `scripts/env.sh`):

| Variable | Default | Purpose |
|---|---|---|
| `ANDROID_HOME` | `/opt/android-sdk` | SDK (build-tools 36.0.0, `android.jar`) |
| `JAVA_HOME` | `/usr/lib/jvm/java-17-openjdk-arm64` | `javac`/`java` |
| `BIONIC_BUILD_TOOLCHAIN` | `/opt/bionic-build` (ECJ 3.40, JUnit 4.13.2, Hamcrest) | ECJ compile + JUnit |
| `BIONIC_KEYSTORE` / `BIONIC_KEY_ALIAS` / passes | `~/.android/com-bionic-shell-debug.keystore` | Debug signing (create with `keytool`; never commit) |
| `BIONIC_DOWNLOADS` | `/sdcard/Download/BionicShell` | Release export dir (`release` command) |

Native helpers (`scripts/build_native.py`) need `aarch64-linux-gnu-gcc` + `musl-gcc`; the llama payload needs `python3 scripts/fetch_llama.py --variant generic`.

This app's builder is project-local (`scripts/build.py`, ECJ-based). The shared generic pipeline for plain javac apps lives in [Aetherix-BuildPipeline](https://github.com/DroidSpectre/Aetherix-BuildPipeline) — new no-Gradle apps should start there. The musl loader appears twice *by design* (asset `libc.so` ≡ `third_party/.../ld-musl-aarch64.so.1`, documented in `third_party/runtime/README.md`) — do not “dedupe” it away or the native build fails its completeness check.

## Verify

```sh
python3 scripts/build.py check   # single gate: java6 + fetch-llama + bpm + bpkg + recipes + publisher + unit tests
sha256sum -c SHA256SUMS          # inside the release directory
```

Script tests also live under `scripts/test_*.py` (bpkg, bpm, build_recipe, check_java6, fetch_llama, publish_repo).

## Components

| Piece | Path | Purpose |
|---|---|---|
| Terminal UI | `MainActivity.java`, `TerminalRenderer.java`, `ScreenBuffer.java` | PTY view, selection, rendering |
| Session/native | `PtyNative.java`, `ShellService.java`, `RuntimeBootstrap.java` | PTY lifecycle, prefix bootstrap |
| Packages | `PackageRepository.java`, `PackageManifest.java`, `scripts/bpm.sh`, `scripts/bpkg.py` | Signed `.bpkg` pool + on-device manager |
| Recipes | `packages/*/recipe.sh` | Per-package build recipes (bash, curl, openssl, …) |
| Runtimes | `assets/runtime/{glibc,musl}`, `third_party/runtime/` | Loader tiers copied to `$PREFIX/lib` |
| LLM (optional) | `LlamaController.java`, `ModelDownloader.java`, `scripts/fetch_llama.py` | llama.cpp payload + model handling |
| Build | `scripts/build.py`, `build_native.py`, `build_glibc.py` | ECJ/D8 pipeline, native/glibc helpers |

Design history: `docs/superpowers/plans/`, `docs/superpowers/specs/`, `research/`.

## Security model

- Packages are signature-checked (`index.json.sig`, `assets/repo/bionicshell-2026.pub.pem` — public key only; the signing private key never ships).
- No network by default except what installed packages (curl/openssl) do themselves; the shell itself exposes no server. `allowBackup=false`.
- Storage access is All-files on modern Android (same caveat as any file manager: this app can see shared storage — it cannot read other apps' private data, and uses no root).
- Debug-key signing for manual installs; use a dedicated release key before any wider distribution. See `docs/SECURITY` history in plans/specs.

## Troubleshooting

| Symptom | Check |
|---|---|
| Session won't start / missing payload | Reinstall; check logcat + in-app log; LLM payload absence only disables AI features |
| `bpm` finds no packages | Bundled index present? `etc/bpm/repo/<channel>/<arch>/index.json` fallback (v0.12.2+) — reinstall clears prefix corruption |
| App won't install | Allow installs from file manager; verify `SHA256SUMS`; signature must match prior debug cert for in-place updates |
| GitHub push rejected | Load `github-guardrails` (LatchKey toolkit) — see LatchKey `docs/github-toolkit/07-troubleshooting.md` |

## License

Apache License 2.0 — see [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE).
Copyright 2026 Droid Spectre and BionicShell contributors; the `NOTICE`
carries the citation, human-contribution statement, and AI-assistance
disclosure. Bundled runtime/package payloads keep their upstream
licenses (musl/glibc, bootstrap `.bpkg`s, zstd BSD, llama.cpp MIT) —
see in-tree `LICENSE*` files and `NOTICE` for the full list.
