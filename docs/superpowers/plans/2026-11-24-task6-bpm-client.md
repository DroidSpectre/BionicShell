# Task 6: bpm Client

- Date: 2026-11-24
- Status: v0.12.1 built with corrected JNI symbols for `com.bionic.shell`; device verification pending. v0.12.0 PTY failure root-caused to stale `Java_com_bionic_shell_PtyNative_*` exports in `libpty.so`.
- Depends on: Task 5 (`plans/2026-11-23-task5-package-repo.md`)
- Scope: shell client for signed `.bpkg` repositories, implemented as `bash` + `jq` + `curl` + `openssl` first
- Device: SM-S166V, Android 16/API 36, arm64

## Approved decisions

1. `bpm` v1 is a bash client using `jq`, `curl`, `tar`, `zstd`, and `openssl`; Python/C are later optimizations only.
2. DB, cache, temp, backups, and lock live in app-private `~/.bpm/`.
3. Installs use backup-and-swap; a journal supports rollback after interrupted installs.
4. Repositories are configured with `bpm repo add/remove/list` and `~/.bpm/config.json`.
5. `bpm` is bundled in the APK and also published as a self-updating `.bpkg`.

## Layout

```
$HOME = app-private home
$PREFIX = $HOME/usr

~/.bpm/
  config.json
  db.json
  lock
  install.journal
  db.journal
  cache/
  tmp/
  backup/
  trust/
$PREFIX/bin/bpm             # wrapper
$PREFIX/bin/bootstrap       # Stage 0 installer wrapper
$PREFIX/lib/bpm/bpm.sh      # implementation
$PREFIX/lib/bpm/bootstrap.sh
$PREFIX/etc/bpm/public.pem  # bundled trust key
```

## Bootstrap

Because `bpm` itself needs `bash`, `jq`, `curl`, `openssl`, and a zstd-capable
`tar`, the APK bundles `bootstrap`. Run `bootstrap` once in the terminal to
verify and extract the Stage 0 packages from the local repository into
`$PREFIX`. It uses fixed SHA-256 pins embedded in `scripts/bootstrap.sh` and
works with either GNU `--zstd` or Android toybox `-Z`. Android tar needs an
external `zstd` executable; the APK ships `libzstd.so` as a native library and
the runtime links `$PREFIX/bin/zstd` to it so toybox can execute it. The APK
bundles the signed Stage 0 repository under `assets/bootstrap` and the runtime
copies it to `$PREFIX/etc/bpm/repo`, so bootstrap never depends on shared-storage
permissions. `PATH`
puts `/system/bin` before `$PREFIX/bin` so system coreutils are not shadowed
by app-data toybox symlinks; packaged ELF tools are invoked through aliases and
`bpm` functions that call `liblauncher.so`.

## Command surface

- `bpm help`
- `bpm version`
- `bpm list`
- `bpm update`
- `bpm search <term>`
- `bpm info <package>`
- `bpm install <package>`
- `bpm remove <package>`
- `bpm upgrade [package]`
- `bpm repo add <name> <url>`
- `bpm repo remove <name>`
- `bpm repo list`
- `bpm verify`

## Repository access

- Repo URL points to the repository root.
- Index path is `<url>/<channel>/<arch>/<abi>/index.json`.
- `update` downloads the index and detached signature, verifies ECDSA P-256/SHA-256 with a configured trust key, caches the index, and writes `index.meta.json`.
- Package path is `<url>/<file>` where `file` is the index entry path such as `pool/bash/bash-5.3-r1-arm64-v8a-bionic.bpkg`.
- Offline `install` fails with `no cached repository index; run bpm update`.

## Schema

`~/.bpm/config.json`:

```json
{
  "format": 1,
  "default_repo": "bionicshell",
  "repos": [
    {
      "name": "bionicshell",
      "url": "file:///sdcard/Download/BionicShell_File_Cabinet/repo",
      "channel": "stable",
      "arch": "arm64-v8a",
      "abi": "bionic"
    }
  ],
  "trust_keys": ["/path/to/public.pem"]
}
```

`~/.bpm/db.json`:

```json
{
  "format": 1,
  "packages": {
    "curl": {
      "version": "8.23.0-r1",
      "abi": "bionic",
      "arch": "arm64-v8a",
      "sha256": "...",
      "payload_sha256": "...",
      "license": "curl",
      "installed_at": "2026-11-24T00:00:00Z",
      "files": ["bin/curl"],
      "depends": ["openssl", "zlib", "ca-certificates"],
      "provides": ["curl"],
      "conflicts": []
    }
  }
}
```

## Dependency model

- Dependencies are resolved from `depends[]`.
- `provides[]` is used for virtual dependencies such as `sh`.
- `conflicts[]` is checked before install.
- A simple visiting set rejects dependency cycles.
- Dependencies are installed before their dependents.

## Install flow

1. Acquire `~/.bpm/lock`.
2. Resolve target and dependencies.
3. Check installed providers, conflicts, and cycles.
4. Fetch `.bpkg` into `~/.bpm/cache/`.
5. Verify SHA-256 against the signed index.
6. Extract `manifest.json` and `payload.tar.zst`.
7. Validate manifest format, name, version, arch, ABI, `p_align >= 16384`, license, license file, and payload hash.
8. Reject unsafe paths.
9. Back up files that will be overwritten and journal all changes.
10. Copy payload into `$PREFIX`.
11. Atomically update `db.json`.
12. Clear journal and DB journal.
13. On interruption, the next bpm invocation rolls back filesystem and DB changes.

## Packaging and APK integration

- `packages/bpm/recipe.sh` builds `bpm-0.1.0-r1-arm64-v8a-bionic.bpkg`.
- `scripts/build.py` injects `scripts/bpm.sh` into the APK as `assets/bpm/bpm.sh`.
- `RuntimeBootstrap` version 5 copies the script to `$PREFIX/lib/bpm/bpm.sh`, copies the bootstrap script to `$PREFIX/lib/bpm/bootstrap.sh`, copies the public key to `$PREFIX/etc/bpm/public.pem`, and writes `$PREFIX/bin/bpm` and `$PREFIX/bin/bootstrap`. `.mkshrc` defines `bpm` and `bootstrap` aliases that invoke the wrappers through `/system/bin/sh` because Android blocks direct exec of shell scripts in app data.

## Tests

Host tests in `scripts/test_bpm.py`:

- version and help
- offline install clear failure
- update, search, info
- dependency chain install (`curl` → `openssl`, `zlib`, `ca-certificates`)
- remove refusal when required by an installed package
- corrupt cached package rejected
- tampered index rejected
- repo add/list/remove
- interrupted install recovery

`scripts/build.py test|check|release` now runs `test_bpm.py`.


## Play Protect investigation (2026-11-25)

- Device notification: "Your device is at risk. Harmful app found by Google Play Protect. 'BionicShell' can put your device at risk."
- v0.11.13 signed with a unique key (`CN=BionicShell Debug`, SHA-256 `89acbf71...`). Install flow changed to "App scan recommended" then "Harmful app blocked" after Google's scan. Signature is not the root cause.
- Aetherix-Alpine v0.4.4 (`/sdcard/Download/Terminal_Project/Aetherix-Alpine_v04x_series/`) was analyzed via LatchKey: same high-risk permissions, custom debug key (`53052064...`), Gradle build, bundles an 8.5 MB Alpine rootfs, `proot-arm64`, `libproot.so`, `libproot-loader.so`, and `libdexec.so` with execve interception (`TERMUX_EXEC__EXECVE_CALL__INTERCEPT`) plus ptrace. It is not known to have been flagged. Therefore exec hooking alone is not a sufficient explanation.
- Built two static-content isolation variants with the unique key held constant:
  - `v0.11.13-nohooks`: excludes `libbexec*.so` and `libresolvefix*.so`; keeps all native launcher libs and bundled assets.
  - `v0.11.13-noassets`: excludes `assets/bootstrap` and `assets/runtime`; keeps all native libraries.
- Both isolation variants were scanned and blocked as harmful; neither exec hooks nor bundled payloads alone explains the verdict.
- Built `v0.11.13-pkgtest` from an isolated source copy: fresh package `com.bionic.shell`, fresh key `CN=Bionic Shell Debug` SHA-256 `485dbf49...`, all code/native libs/assets otherwise identical to v0.11.13. It installed cleanly, confirming the Play Protect verdict was tied to the old `com.bionic.shell` identity.
- Main repo permanently migrated to `com.bionic.shell` and `CN=Bionic Shell Debug`; bpm package rebuilt as `0.1.0-r4` with the corrected HOME fallback, bootstrap pin updated, and `RUNTIME_VERSION` bumped to 13.
- v0.12.0 PTY failure: `app/src/main/jni/pty.c` still exported `Java_com_bionic_shell_PtyNative_*` JNI symbols while Java classes moved to `com.bionic.shell`, so `PtyNative.open` threw `UnsatisfiedLinkError`. Fixed in v0.12.1 by exporting `Java_com_bionic_shell_PtyNative_*`; verified in the APK.
- Play Protect: v0.11.13-pkgtest installed cleanly, but v0.12.0 was flagged again. APK diff shows only bpm r3→r4, bpm.sh/bootstrap index changes, `RUNTIME_VERSION` 12→13, and version strings. No single content change explains the verdict; rescan/reputation remains possible. Needs device retest of v0.12.1.
- Next: install `v0.11.13-pkgtest` and record the Play Protect verdict. A clean verdict isolates package/key reputation as the root cause; a harmful verdict points to the remaining custom native runtime layer.

## Remaining work

- [x] Implement command surface and DB/config.
- [x] Implement signed index update and verification.
- [x] Implement dependency resolution, conflicts, provides, and cycles.
- [x] Implement install checks, payload verification, and rollback journal.
- [x] Add host tests.
- [x] Add bundled APK script/wrapper and self-updating package recipe.
- [x] Add bundled Stage 0 bootstrap script/wrapper.
- [x] Emit a source archive next to every built APK.
- [ ] Device test `bpm doctor` and `bpm update` through the terminal after installing Stage 0 packages (v0.11.13).
- [ ] Publish repository over HTTPS and configure its URL.
- [x] Release v0.11.10 (tabs/drawer navigation).
- [x] Release v0.11.11 (bpm launcher fallback, `bpm doctor`, UI polish); device run exposed noexec app-data and `command -v` function-lookup bugs.
- [x] Release v0.11.12 (noexec-safe launcher resolution, fixed host fallback guard); device run exposed Play Protect harmful-app warning.
- [ ] Release v0.11.13 (unique BionicShell debug signing key) and record whether Play Protect still flags the app.
