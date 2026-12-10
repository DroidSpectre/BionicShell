# BionicShell Runtime, Packages, Storage, and Device Access

- Date: 2026-10-22
- Status: Approved direction; supersedes the 35 MB size cap and the phase list in the 2026-10-19 design
- Device: SM-S166V (Galaxy A16 5G), Android 16/API 36, arm64
- Hard constraints: no PRoot/chroot/qemu; no companion apps; sideload distribution; Java 6 style; clean-room app code

## 1. Decisions

1. **No APK size cap.** Bias to small, efficient design; large runtimes install on demand as packages instead of shipping in the APK.
2. **No PRoot, ever.** No ptrace syscall translation, no chroot, no proot-distro, no qemu. Direct loaders only.
3. **Full storage and device access, self-contained.** One app owns everything; no Termux:API-style second app.
4. **Package management is ours.** Official Termux `.deb`s are prefix-bound to `/data/data/com.termux/files/usr` and are not relocatable; Alpine `.apk` needs musl plus an FHS root (proot without a rebuild). Therefore: own package format, own repo, own apt-style client (`bpm`), packages built from upstream sources.
5. **Language runtimes and agent CLIs are packages**, not APK payload: Node, Python, C/C++ toolchain, Java; Pi, Hermes, OpenCode, Codex.
6. **bionic is the primary ABI.** glibc and musl are compatibility tiers served by loaders we control.

### 1.1 Decisions added 2026-11-23

7. **`bpm` starts as a shell client.** Use `jq`, `curl`, `tar`, and `zstd` from the bootstrap package set; rewrite in C only if the shell implementation becomes a bottleneck.
8. **Python targets both bionic and glibc.** Bionic is the primary tier; glibc is required to evaluate manylinux wheel compatibility in Task 7.
9. **Java evaluates OpenJDK first, with patched builds only.** The November 2026 Java4Shell issue (`CVE-2026-114938`) is an x86-64 AVX-512 bug; arm64 is not affected, but packaging must pin a fixed OpenJDK release and record its patch level. Re-evaluate the D8 + `app_process` path if OpenJDK packaging proves too large or too risky.
10. **Repository signatures use ECDSA P-256 with SHA-256.** Android `minSdk 26` does not guarantee Ed25519 support in `java.security`; ECDSA P-256 is available on every supported Android release. The private key stays outside the repo.

## 2. Runtime substrate (no proot)

All executables that can be exec'd directly live in the APK as native libraries (`nativeLibraryDir/*.so`); everything else is launched through them.

| Component | Form | Role |
|---|---|---|
| `liblauncher.so` | APK native lib (multi-call) | `bionic <path>`: exec `/system/bin/linker64 <path>` (kernel only ever execs the system linker, so app-data PIE binaries run); `glibc <path>`/`musl <path>`: exec the loader libs with the target as argv; `shim <name>`: device-bridge client |
| `libgloader.so` | glibc `ld-linux-aarch64.so.1` packaged as native lib | runs glibc binaries with `--library-path $PREFIX/lib`; supports `--preload` |
| `libmloader.so` | musl `ld-musl-aarch64.so.1` packaged as native lib | runs musl binaries with `-L`/`LD_LIBRARY_PATH` |
| `libbexec.so` | `LD_PRELOAD` exec shim | rewrites child `execve`/`posix_spawn`: scripts run via our `sh`, ELFs re-enter `liblauncher.so` with the right loader |
| `libresolvefix.so` | `LD_PRELOAD` DNS shim | forwards `getaddrinfo()`/`gethostbyname()` to bionic/netd; generated `$PREFIX/etc/resolv.conf` as fallback |
| `ca-certificates` package | package | sets `SSL_CERT_FILE`/`CURL_CA_BUNDLE`/`NODE_EXTRA_CA_CERTS` into `$PREFIX/etc/ssl` |

Known limits (documented, not hidden):
- **Static binaries cannot be exec'd from app data** (no interpreter to route through) and cannot be `LD_PRELOAD`ed. Policy: static packages are unsupported for install; rebuild as dynamic, or bundle a needed static tool as an APK native lib.
- Raw `syscall(SYS_execve)` bypasses `libbexec.so`; rare in packaged software.
- `io_uring` is blocked by Android seccomp: packages whose networking depends on it (Bun) need an HTTP-proxy fallback.
- Unprivileged user namespaces / bubblewrap / Landlock are unavailable: agent sandboxes must be disabled or patched.
- 16 KB page alignment is enforced by the package manifest at install time.
- `PATH=$PREFIX/bin:$HOME/bin:/system/bin`; `$PREFIX/bin` wrappers are tiny scripts/functions that call `liblauncher.so` modes.

**Fallback lever (decision gate):** if device validation fails, build a `targetSdk 28` flavor — the F-Droid Termux model, where Android still allows direct exec of app-data files. Kept documented until Task 4 passes on the SM-S166V.

## 3. Package system

### 3.1 Format
- `.bpkg`: outer `tar.zst` containing exactly `manifest.json` and `payload.tar.zst`.
- Payload: `payload.tar.zst` extracted to `$PREFIX` (`$HOME/usr`); no absolute paths, `..`, or top-level prefix.
- Manifest (`manifest.json`): `format=1`, `name`, `version`, `arch=arm64-v8a`, `abi=bionic|glibc|musl`, `interp`, `needed[]`, `rpath`, `min_api`, `min_glibc`, `p_align`, `sha256` (payload archive), `size`, `depends[]`, `provides[]`, `conflicts[]`, `license`, `license_file`, `files[]`.
- Repository index: `index.json` (+ detached ECDSA P-256 signature); per-package `.bpkg` files may also have detached signatures.
- Client DB: `~/.bpm/db.json`; lockfile at `~/.bpm/lock`.
- Static executables are rejected by default; dynamic bionic/glibc/musl packages are supported through the Task 4 loaders.

### 3.2 Repository and build pipeline
- Cross-compile with Android NDK r28 (+ glibc/musl cross for the compatibility tiers) in CI/Docker.
- Recipes are our own build scripts per package; `termux-packages` and Alpine `APKBUILD` are consulted as references, upstream sources are compiled unmodified where possible.
- Every package ships its upstream license text; `bpm` refuses packages without a license field.
- Repo hosted as static files (signed index + blobs); no server component.

### 3.3 Seed package set (first wave)
`coreutils`, `bash`, `curl`, `wget`, `tar`, `unzip`, `zip`, `git`, `openssh`, `nano`, `vim`, `ca-certificates`, `findutils`, `grep`, `sed`, `procps`, `less`.

### 3.4 Client UX
`bpm update`, `bpm search`, `bpm info`, `bpm install`, `bpm remove`, `bpm upgrade`, `bpm repo add/remove`, `bpm verify`. Dependency resolution is a simple topological solver over `depends[]`; conflicts rejected at verify time.

## 4. Device access bridge (self-contained)

- In-app `LocalServerSocket`; `liblauncher.so shim <capability>` is the client; JSON request/response; responses stream to stdout.
- Capabilities, v1: battery, build/device info, storage info, clipboard, TTS, vibrate, toast, share, open URL, wakelock, notification. v2: location, camera, mic, contacts, SMS, sensors, notification listener, accessibility, usage stats. v3: wireless-ADB pairing (shell UID tools: `pm`, `am`, `dumpsys`, `input`) — user-enabled, off by default.
- Every capability is listed on the Settings & Permissions page with its runtime-permission state, and only works after the user grants it there.
- All calls are logged to AppLog with capability, caller, and result.

## 5. Storage

- `MANAGE_EXTERNAL_STORAGE` (all-files) plus legacy `READ/WRITE_EXTERNAL_STORAGE` for API ≤ 32, requested through the Settings & Permissions page.
- Shell sees real `/sdcard` paths; `$PREFIX` stays in app-private storage.
- Models, exports, and logs move to a user-visible location; SAF import remains for one-off files.
- Optional `INPUT`/`OUTPUT` dropbox folders (Aetherix-Alpine style) only if the user wants them.

## 6. Session durability

- Shell runs under a foreground service with an optional wakelock and a battery-optimization exemption flow on the Settings & Permissions page.
- Up to 8 sessions; session list in the drawer; reattach by id across process restarts where possible; per-session exit never kills the others.

## 7. Research basis (2026-10-22)

- Termux: ~3,019 aarch64 packages in `main`; `.deb` with absolute prefix paths, `PT_INTERP=/system/bin/linker64`, absolute `DT_RUNPATH`; no relocation mechanism; bootstrap and packages must be rebuilt for a different prefix.
- Exec rules: Android 10+ blocks exec of app-data files for targetSdk ≥ 29; `termux-exec` rewrites exec to `/system/bin/linker64 <path>` (dynamic PIE only); APK native libs are exec-able including static binaries.
- Bundled-runtime precedent and pitfalls: community projects run OpenCode via musl loader + `libresolvefix` + HTTP proxy because Bun `io_uring` fails on Android.
- Agent CLIs: Pi (`earendil-works/pi`) is JS/WASM on Node ≥ 22.19 with an official Termux path → bionic Node package; Hermes (`NousResearch/hermes-agent`) is Python + Node with Android wheels; OpenCode v1 is a Bun binary (fragile), v2 has a Node build path; Codex is static Rust whose bwrap sandbox cannot work on Android without patches; Grok is static Rust, untested.

## 8. Device validation (2026-11-22)

- Device: SM-S166V, Android 16/API 36, arm64.
- Build: v0.10.5 (versionCode 36), debug-signed.
- Runtime matrix: 15/15 checks `OK`, `RESULT=0` on v0.10.2 (bionic, glibc, musl, shebang, exec-bionic, exec-glibc, exec-musl, dns-glibc, dns-musl, pthread, fork, dlopen, system, align, stress). v0.10.3 keeps the same runtime substrate; v0.10.5's regression harness re-ran it twice on device, both 15/15 `OK` with `RESULT=0`. Report: `/sdcard/Download/BionicShell_File_Cabinet/logs/runtime-test.txt`.
- llama.cpp: Qwen3.5-0.8B-IQ4_XS, 4096 context, 2 threads; model loaded and the server reached ready on `127.0.0.1:8080` on v0.10.3.
- Launcher fix: `liblauncher.so` now tries a direct `execv()` of the target first and falls back to `/system/bin/linker64`. Direct exec keeps `/proc/self/exe` at `nativeLibraryDir/libllama-server.so`, so `ggml_backend_load_all()` finds the packaged `libggml-cpu-*.so` backends. App-data targets still use the linker fallback.
- Decision: stay on `targetSdk 36`; the `targetSdk 28` fallback is not needed.
- Regression harness: new Settings > Runtime > Run regression check button and a `regression-test` shell command that automates the matrix twice, starts/stops the selected model server, sends one chat completion, opens four shells, checks the fifth is rejected, and verifies `sleep 600` child cleanup when a shell is closed. Report written to `regression-test.txt`. Device run on v0.10.4 exposed a shell-cleanup failure because `PtyNative_hangup` did not kill background sessions; v0.10.5 fixed it by signalling the shell session and its children before closing the PTY. Device run on v0.10.5 passed all automated checks with `RESULT=0` and `SKIP count=1` (manual UI switching).
- Remaining QA: manual shell-tab switching, crash/log audit, and any UI-only checks.

## 9. Open decisions

1. Per-package license review before any third-party binary is redistributed.
2. OpenJDK package size/ABI strategy and the exact patched release after `CVE-2026-114938`.

Resolved 2026-11-24: `bpm` v1 uses bash + `jq` + `curl` + `openssl`, an app-private
`~/.bpm/` DB/lock/cache, backup-and-swap rollback with a journal, `bpm repo` URL
configuration, and is bundled in the APK while also published as a self-updating
`.bpkg`. See `plans/2026-11-24-task6-bpm-client.md`.

Resolved: static binaries are rejected by default for app-data install; an explicit unsupported local-test opt-in may exist in the builder.
