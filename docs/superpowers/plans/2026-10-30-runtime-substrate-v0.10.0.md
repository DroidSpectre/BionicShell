# v0.10.0 Runtime Substrate

- Date: 2026-10-30
- Device gate: SM-S166V, Android 16/API 36, arm64
- Scope: Task 4 in the dependency roadmap; no package repository, no `bpm`, no agent CLIs yet.
- Constraint: no PRoot, chroot, qemu, root, or companion app.
- Versioning: releases use `0.x.y`, and follow-up fixes increment the patch number. Letter suffixes such as `-A`/`-B` are reserved for parallel trial builds, not for fixes.

## Deliverables

1. `liblauncher.so` is the multi-call entry point:
   - `bionic <path>` runs a dynamic PIE through `/system/bin/linker64`.
   - `glibc <path>` runs through the packaged glibc loader.
   - `musl <path>` runs through the packaged musl loader.
   - `script <path>` runs a shell script through `/system/bin/sh`.
   - `resolve <host> [service]` is the bionic DNS helper used by the glibc/musl DNS shim.
   - `shim <capability> [args...]` is the Unix-socket client used by the future device bridge.
   - Unknown names resolve to `nativeLibraryDir/lib<name>.so`, preserving the earlier llama.cpp launcher path.
2. `libgloader.so` (Debian glibc 2.36 loader) and `libmloader.so` (musl 1.2.3 loader) are APK native libs. Their matching libc/libm/libpthread/libdl/librt/libresolv files are copied from assets to `$PREFIX/lib/{glibc,musl}` on first use.
3. `libbexec.so`, `libbexec-glibc.so`, and `libbexec-musl.so` intercept child `execve`/`execv`/`execvp`/`posix_spawn` calls and re-enter the matching loader when the target is an app-data ELF or shell script. The shim is opt-in through `BIONICSHELL_EXEC_SHIM=1` until the device matrix is green.
4. `libresolvefix-glibc.so` and `libresolvefix-musl.so` intercept `getaddrinfo`/`gethostbyname[2]`, ask the bionic `resolve` helper, and rebuild the result list. The helper process clears `LD_PRELOAD` to prevent recursion.
5. `RuntimePaths` creates `$PREFIX={bin,lib,libexec,etc,tmp,var}`, puts `$PREFIX/bin` first in `PATH`, and exports `BIONICSHELL_*` loader/launcher variables.
6. `RuntimeBootstrap` copies the runtime libraries from assets, writes launcher/loader wrappers, fixture wrappers, and `runtime-test` into `$PREFIX/bin`.
7. Settings > Runtime > Run runtime check runs the fixture matrix and shows the captured output. The same matrix is available as the `runtime-test` shell command.
8. `PackageManifest` records the required fields: `name`, `version`, `arch`, `abi`, `interp`, `needed[]`, `rpath`, `min_api`, `min_glibc`, `p_align`, `sha256`, `provides[]`, `conflicts[]`, `license`, `files[]`.

## Fixture matrix

| Check | What it proves |
|---|---|
| `hello-bionic` | dynamic bionic PIE execs from app data via `/system/bin/linker64` |
| `hello-glibc` | packaged glibc loader + libc run a host-linked PIE |
| `hello-musl` | packaged musl loader + libc run a musl PIE |
| shebang script | `/system/bin/sh` scripts run from `$PREFIX/tmp` |
| `exec-bionic` | bionic child exec is rerouted by `libbexec.so` |
| `exec-glibc` | glibc child exec is rerouted by `libbexec-glibc.so` |
| `exec-musl` | musl child exec is rerouted by `libbexec-musl.so` |
| `dns-glibc` | glibc `getaddrinfo("example.com")` reaches Android DNS through the helper |
| `dns-musl` | musl `getaddrinfo("example.com")` reaches Android DNS through the helper |

All ELF artifacts are built with a 16 KB maximum page size; the glibc and musl loaders already have 64 KB `PT_LOAD` alignment. The build fails if the vendored loader/lib assets are missing.

## Device test

1. Install over v0.9.9-A and open Settings > Runtime.
2. Tap **Run runtime check**. The expected result ends with `RESULT=0`; every line must start with `OK`.
3. Run `runtime-test` in a shell and compare.
4. Start/stop Qwen3.5-0.8B and verify the llama server still starts, becomes ready only after `/health`, and stops cleanly.
5. Only if a check fails: record the exact failing line and open the `targetSdk 28` fallback decision. Do not silently switch SDK levels.

## Known limits for this release

- Android 10+ blocks `execve()` of files in the writable app home directory for apps targeting API 29+. The `$PREFIX/bin` wrappers are therefore shell scripts invoked through `/system/bin/sh`; interactive shells expose them as functions in `.mkshrc`. The launchers, loaders, and shims live in the read-only native library directory, where execution remains permitted.
- The glibc/musl tiers currently carry only the runtime libraries needed by the fixtures. Package payloads and their extra libraries arrive with Task 5.
- Android app seccomp traps `set_robust_list` with SIGSYS. glibc calls it during loader startup, before `LD_PRELOAD` handlers can run, so the vendored glibc loader and libc are patched by `scripts/patch_glibc.py` to skip those three syscall sites. Bump `RuntimeBootstrap.RUNTIME_VERSION` whenever the patched binaries change so existing installs recopy them. Robust-mutex owner-death cleanup is unavailable in the glibc tier as a result.
- Android app seccomp also omits `rseq` from the app allowlist. The shell environment, glibc launcher, and direct glibc wrappers export `GLIBC_TUNABLES=glibc.pthread.rseq=0` so glibc does not attempt the trapped registration. If a future glibc path triggers another blocked syscall, add a SIGSYS fallback rather than another blind binary patch.
- `posix_spawn` is handled for app-data targets only when file actions/attributes are empty; complex spawns fall back to the platform call.
- The exec shim is opt-in. It becomes default after the device matrix validates it.
- The shim client only implements the transport; the in-app capability server is Task 9.
- No real package is installed or executed in this release.
