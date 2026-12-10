# Task 5: Package Repository and Build Pipeline

- Status: In progress (tooling started 2026-11-23)
- Depends on: Task 4 runtime substrate (v0.10.5 device pass)
- Release target: v0.11.0, one release for Task 5
- Scope: `.bpkg` format, signed repository index, bootstrap package recipes, host build pipeline, and a read-only Settings > Packages status card

## Decisions

- `bpm` will be a shell client using `jq`, `curl`, `tar`, and `zstd` first. Native C is a later optimization only if the shell client becomes a bottleneck.
- Python will be built for both bionic and glibc. Bionic remains the primary tier; glibc is required to evaluate manylinux wheel compatibility in Task 7.
- Java will evaluate OpenJDK first. Only patched builds are acceptable. The November 2026 Java4Shell issue (`CVE-2026-114938`) is an x86-64 AVX-512 bug; the SM-S166V is arm64 and is not affected, but the package must still pin a fixed release and record the patch level.
- Static binaries remain unsupported for app-data install. Dynamic bionic, glibc, and musl packages are supported through the Task 4 loaders.
- No package may omit its license text. A package without `license` and a readable license file is rejected by both the builder and the index generator.
- Repository signatures use ECDSA P-256 with SHA-256, not Ed25519. Android's `minSdk 26` does not guarantee Ed25519 support in `java.security`; ECDSA P-256 is available on every supported Android release and still gives a small key and signature.

## Deliverables

1. `.bpkg` v1 format and a validator that can build, inspect, and verify a package without the app.
2. Signed static repository layout with an ECDSA P-256-signed `index.json` per channel, architecture, and ABI.
3. Bootstrap package set built from pinned upstream sources with NDK r28 for bionic and the glibc/musl cross toolchains for compatibility tiers.
4. Recipe metadata for the seed set, including source URL, SHA-256, version, license, dependencies, and expected binaries.
5. Settings > Packages card showing repository URL, channel, ABI, last index update, signature status, and package count.
6. AppLog events for repository checks, manifest validation, and package inspection.
7. Host tests for package creation, payload hashing, path safety, license enforcement, index generation, and signature verification.

## Package format v1

`.bpkg` is an outer `tar.zst` containing exactly two members:

```
manifest.json
payload.tar.zst
```

`payload.tar.zst` extracts into `$PREFIX` (`$HOME/usr`). It must not contain absolute paths, `..`, or a top-level directory prefix. `manifest.json` describes the payload.

```json
{
  "format": 1,
  "name": "coreutils",
  "version": "9.7",
  "arch": "arm64-v8a",
  "abi": "bionic",
  "interp": "/system/bin/linker64",
  "needed": ["libc.so"],
  "rpath": "$ORIGIN/../lib",
  "min_api": 26,
  "min_glibc": 0,
  "p_align": 16384,
  "sha256": "<sha256 of payload.tar.zst>",
  "size": 123456,
  "depends": ["ca-certificates"],
  "provides": ["coreutils"],
  "conflicts": [],
  "license": "GPL-3.0-or-later",
  "license_file": "share/licenses/coreutils/COPYING",
  "files": ["bin/ls", "bin/cat", "share/licenses/coreutils/COPYING"]
}
```

### Manifest rules

- `format` must be `1`.
- `name` matches `^[a-z0-9][a-z0-9+._-]*$`.
- `version` is the upstream version plus an optional `-rN` package revision.
- `arch` must be `arm64-v8a`.
- `abi` must be `bionic`, `glibc`, or `musl`.
- `p_align` must be a power of two and at least `16384`.
- `min_api` is the minimum Android API for bionic packages; `min_glibc` is the minimum glibc minor for glibc packages.
- `sha256` is the SHA-256 of `payload.tar.zst`, not of the outer `.bpkg`.
- `size` is the byte length of `payload.tar.zst`.
- `depends`, `provides`, and `conflicts` are package names, not paths.
- `license_file` must exist in the payload and must be readable.
- `files` lists every payload file and symlink as a relative POSIX path.
- ELF executables and shared libraries must have every `PT_LOAD` segment aligned to at least `p_align`.
- Executable ELF files without `PT_INTERP` are rejected as static unless the recipe explicitly opts into an unsupported static build.

### Package signature

The index is the trust root. Each `.bpkg` has a SHA-256 in the signed index. An optional detached `<package>.sig` may be published for defense in depth. The app ships the repository public key as an asset and refuses to use an index whose signature does not verify.

## Repository layout

```
repo/
  keys/
    bionicshell-2026.pub.pem
  stable/
    arm64-v8a/
      bionic/
        index.json
        index.json.sig
      glibc/
        index.json
        index.json.sig
      musl/
        index.json
        index.json.sig
  pool/
    coreutils/
      coreutils-9.7-arm64-v8a-bionic.bpkg
      coreutils-9.7-arm64-v8a-bionic.bpkg.sig
    curl/
      curl-8.17.0-arm64-v8a-bionic.bpkg
      curl-8.17.0-arm64-v8a-bionic.bpkg.sig
```

`index.json` is generated from the packages in `pool/` and contains the package name, version, ABI, architecture, file path, package SHA-256, size, license, dependencies, provides, conflicts, minimum API/glibc, and alignment. The index is signed after generation; never sign a stale index.

## Build pipeline

### Host prerequisites

- Python 3.11+.
- `tar` with zstd support.
- `zstd`.
- OpenSSL 3 with ECDSA P-256 support.
- Android NDK r28 for bionic.
- `aarch64-linux-gnu-gcc` for glibc.
- `musl-gcc` for musl.

### Recipe contract

Each package lives in `packages/<name>/` and provides a `recipe.sh` that exports:

```sh
PKG_NAME=coreutils
PKG_VERSION=9.7
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=GPL-3.0-or-later
PKG_DEPENDS=""
PKG_PROVIDES="coreutils"
PKG_CONFLICTS=""
PKG_SOURCE_URL=https://ftp.gnu.org/gnu/coreutils/coreutils-9.7.tar.xz
PKG_SOURCE_SHA256=<pinned sha256>
PKG_MIN_API=26
```

The recipe defines `stage()` and writes the installed tree into `$STAGE`. It must copy the upstream license to `share/licenses/<name>/`. It must not write outside `$STAGE`.

### Stages

1. Fetch and verify the upstream source archive.
2. Cross-compile with the selected ABI toolchain and `-Wl,-z,max-page-size=16384`.
3. Strip binaries and shared libraries.
4. Validate ELF interpreter, `DT_NEEDED`, `DT_RUNPATH`, and `PT_LOAD` alignment.
5. Copy license text and generate `files`.
6. Build `payload.tar.zst` with deterministic tar metadata.
7. Write `manifest.json` with the payload hash and size.
8. Build the outer `.bpkg`, then optionally sign it.
9. Add the package to `pool/`, regenerate the index, and sign the index.
10. Run a host smoke test that extracts the package into a temporary prefix and executes a representative binary through the Task 4 launcher.

### Reproducibility

- Tar entries are sorted.
- Owner/group are normalized to `0/0`.
- Timestamps are normalized to the source commit or `@0`.
- Source URLs are pinned by version and SHA-256.
- Build logs record toolchain versions and the package hash.

## Bootstrap package set

The first wave must make the repository self-hosting enough for `bpm` and for a useful shell.

### Stage 0: bootstrap chain

1. `ca-certificates`
2. `zlib`
3. `openssl`
4. `curl`
5. `tar`
6. `zstd`
7. `jq`
8. `bash`
9. `coreutils`

`bpm` depends on the last six being installed manually or by the bootstrap installer before the first `bpm update`.

The Stage 0 build is complete as of 2026-11-23: `ca-certificates`, `zlib`,
`openssl` + `openssl-dev`, `curl`, `libarchive` (`tar`/`bsdtar`), `zstd`, `jq`,
`bash`, and `toybox` (`coreutils`). GNU tar 1.35 and BusyBox were abandoned because
of bionic API-35 timezone/glob conflicts and OOM/timeouts; libarchive and toybox are
the supported substitutes. The signed local repository contains 10 packages and is
copied to `BionicShell_File_Cabinet/repo` for the Settings card test.

### Stage 1: seed set

`wget`, `unzip`, `zip`, `git`, `openssh`, `nano`, `vim`, `findutils`, `grep`, `sed`, `procps`, `less`.

### Library layer

`ncurses`, `readline`, `pcre2`, `libssh2`, `nghttp2`, `brotli`, `expat`, `libidn2`, `bzip2`, `xz`, `libffi`, `sqlite`, `mpdecimal`.

### Compatibility tiers

- Bionic packages are built first and are the default.
- Glibc packages are built for the Python and manylinux evaluation path.
- Musl packages are built only for packages that cannot be rebuilt cleanly for bionic or glibc.

## App integration: Settings > Packages

Add a read-only card under Settings, before the existing Diagnostics section:

- Repository URL.
- Channel (`stable`).
- ABI (`bionic`).
- Last index update.
- Signature status (`verified`, `missing`, `invalid`).
- Package count.
- Button: **Check repo**.
- Button: **Open package log**.

`Check repo` fetches the index, verifies the ECDSA P-256 signature with the packaged public key, validates the schema, and records one AppLog line per outcome. It must not install anything and must work with no repository configured by showing `not configured`.

The card is deliberately read-only until Task 6. Installation, removal, upgrade, and verification stay in `bpm`; the Settings card only makes repository health visible and testable.

Task 5 reads the signed index from the shared file cabinet
(`BionicShell_File_Cabinet/repo/stable/arm64-v8a/bionic`) and verifies it with the
packaged public key. Network fetch, URL configuration, and repository updates move
to Task 6 so the first card can be tested without a hosted endpoint.

## Testing

### Host tests

- Build a package from a staged tree and verify its payload hash.
- Reject a manifest with a bad ABI, bad alignment, missing license, or unsafe path.
- Reject a package whose payload hash does not match the manifest.
- Generate an index from two packages and verify package ordering and uniqueness.
- Generate an ECDSA P-256 key, sign the index, verify it, and reject a tampered index.
- Reject an executable ELF whose `PT_LOAD` alignment is below 16384.

### Repository tests

- `index.json` signature verifies with the published public key.
- Every index entry points to an existing package with a matching SHA-256.
- A package extracted by hand into a temporary `$PREFIX` runs through the Task 4 launcher.
- `git clone` over HTTPS works from the shell after installing `git`, `openssl`, and `ca-certificates`.

### Device tests

- Install the bootstrap set by hand or with the Task 6 bootstrap path.
- Run `curl https://example.com` and `git clone` from the shell.
- Check Settings > Packages shows `verified`, the expected package count, and the last update time.
- Force an invalid signature or missing index and confirm the card shows the failure and AppLog records it.
- Confirm no package install changes are required for the read-only Task 5 card.

## Release criteria for v0.11.0

- `.bpkg` tooling and tests pass on the host.
- Index signature verifies with the published key.
- Bootstrap packages are published for bionic.
- At least one package is installed by hand and runs on the SM-S166V.
- Settings > Packages reports repository health and signature status.
- AppLog contains the repository check outcome.
- The release notes list known unsupported packages and static-binary policy.

## Risks and mitigations

- **Cross-compile drift:** pin NDK r28 and record compiler versions in build logs.
- **Prefix-bound binaries:** reject packages with absolute Termux paths or hard-coded `/data/data/com.termux`.
- **License mistakes:** block index generation when `license` or `license_file` is missing.
- **Index rollback:** include `generated` and `format`; Task 6 should reject older indexes unless explicitly allowed.
- **Key compromise:** keep the private key outside the repo; support key rotation by publishing a new key ID.
- **OpenJDK security:** pin patched OpenJDK builds only; verify the Java4Shell patch level before packaging. ARM64 is not affected by the x86-64 AVX-512 path, but the runtime must still be current.
- **Static packages:** reject by default; allow only an explicit unsupported opt-in for local testing.

## Implementation checklist

- [x] Record decisions for `bpm`, Python ABI, and Java path.
- [x] Define `.bpkg` v1 and index schema.
- [x] Add `scripts/bpkg.py` for build, verify, index, key generation, signing, and signature verification.
- [x] Add host tests for package, recipe, index, signature, and repository verification.
- [x] Add `scripts/build_recipe.py` and a `packages/_smoke/recipe.sh` fixture.
- [x] Add `packages/ca-certificates/recipe.sh` and build a signed test repository.
- [x] Add `packages/zlib/recipe.sh` and `packages/zstd/recipe.sh`.
- [x] Add `packages/jq/recipe.sh` and `packages/bash/recipe.sh`.
- [x] Add `packages/libarchive/recipe.sh` for `bsdtar`/`tar` and `packages/toybox/recipe.sh` for coreutils applets.
- [x] Add `openssl` and `curl` recipes, then build the complete Stage 0 bootstrap set.
- [x] Add the repository public key to app assets.
- [x] Add Settings > Packages card and AppLog events.
- [x] Build the bionic bootstrap set locally and verify the signed repository.
- [ ] Publish the repository over HTTPS and configure its URL.
- [ ] Run the device smoke test and record `TEST-v0.11.0.txt`.
- [ ] Update roadmap/spec with the v0.11.0 result.
