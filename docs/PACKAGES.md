# BionicShell Packages

Signed `.bpkg` catalog for the native terminal. Packages are built from
`packages/<name>/recipe.sh` (pinned upstream source + SHA-256), published
as a static repo (`scripts/publish_repo.py`), and installed with `bpm`
(`scripts/bpm.sh`). Trust root is the ECDSA P-256 signed `index.json`.
See `docs/PACKAGE-REPO-CATALOG.md` for the full design record: upstream
sourcing, public-mirror limits, and the bionic/glibc/musl lane split.

## Catalog (v0.12.4 candidate)

| Package | Version | ABI | Depends | License | Device smoke |
|---|---|---|---|---|---|
| bash | 5.3-r1 | bionic | — | GPL-3.0-or-later | `bash --version` |
| ca-certificates | 2026-11-05-r1 | bionic | — | MPL-2.0 | `ls $PREFIX/etc/ssl/certs` |
| zlib | 1.3.1-r1 | bionic | — | Zlib | (library) |
| openssl | 3.5.9-r1 | bionic | ca-certificates | Apache-2.0 | `openssl version` |
| openssl-dev | 3.5.9-r1 | bionic | openssl | Apache-2.0 | (headers; build-time) |
| curl | 8.23.0-r1 | bionic | openssl, zlib, ca-certificates | curl | `curl --version` |
| jq | 1.8.2-r1 | bionic | — | MIT | `echo '{"a":1}' \| jq .a` |
| libarchive | 3.8.11-r1 | bionic | zlib | BSD-2-Clause | `bsdtar --version` |
| toybox | 0.8.15-r1 | bionic | — | BSD-2-Clause | `toybox --version` |
| zstd | 1.5.7-r1 | bionic | — | BSD-3-Clause | `zstd --version` |
| bpm | 0.1.0-r4 | bionic | bash, jq, curl, openssl, ca-certificates | MIT | `bpm doctor` |
| git | 2.56.1-r1 | bionic | openssl, zlib, ca-certificates | GPL-2.0-only | `git --version` |
| openssh | 10.6p2-r1 | bionic | openssl, zlib | ISC | `ssh -V` |
| ncurses | 6.6-r1 | bionic | — | MIT | `tic -V` |
| libevent | 2.1.12-r1 | bionic | — | BSD-3-Clause | (library) |
| tmux | 3.8-r1 | bionic | libevent, ncurses | ISC | `tmux -V` |
| less | 710-r1 | bionic | ncurses | BSD-3-Clause-or-GPL-3.0-or-later | `less --version` |
| nano | 9.3-r1 | bionic | ncurses | GPL-3.0-or-later | `nano --version` |

Notes:

- Delivery model (see `docs/PACKAGE-REPO-CATALOG.md` §9): Tier 0
  (bootstrap minimum) + Tier 1 (working Unix day one) bundled in the
  APK so first launch is a complete offline Unix; Tier 2 (extra
  catalog, runtimes, agents) downloads on demand over HTTPS via
  `bpm repo add` / `bpm update` / `bpm install`. BionicShell is
  network-first beyond first run (packages, `git`, websearch, all
  data access); offline Tier 2 installs wait for connectivity.
- `git` builds single-threaded (`NO_PTHREADS`, bionic lacks
  `pthread_setcancelstate`), `NO_RUST` (optional Rust core skipped),
  `CSPRNG_METHOD=openssl` (bionic `getrandom` is API 28+).
- `openssh` stubs `getrrsetbyname`/`freerrset`/`bzero` compat shims for
  bionic; host keys are generated on-device, never at build time.
- `tmux` uses a fnmatch-based compat `glob` (bionic `glob()` is API 28+).

## Repo commands

```sh
bpm repo add bionicshell https://example.invalid/bionicshell-repo
bpm update
bpm search git
bpm info git
bpm install git
bpm list
bpm verify
bpm remove git
bpm doctor
```

Without a cached index, `install`/`search`/`info` fail with
`no cached repository index; run bpm update` by design — run
`bpm update` (needs connectivity to the configured HTTPS repo)
first, after which installs proceed over the network.

## Publishing a new catalog

```sh
# 1. Build packages into a repo pool (recipes):
python3 scripts/build_recipe.py packages/git/recipe.sh --repo /path/to/repo
# 2. Publish signed static repo:
python3 scripts/publish_repo.py --repo /path/to/repo --out /path/to/stage \
    --sign-key /path/to/private.pem --pubkey /path/to/public.pem
# 3. Serve /path/to/stage over HTTPS; users: bpm repo add + bpm update.
```

## Bundled catalog (v0.12.27)

27 packages bundled in `prefix.zip` (Tier 0+1, first-launch offline Unix):
bash, bpm, bzip2, ca-certificates, curl, dash, diffutils, ed, findutils,
gawk, git, gzip, jq, less, libarchive, libevent, nano, ncurses, openssh,
openssl, openssl-dev, patch, tmux, toybox, xz, zlib, zstd. `findutils`
(GNU find/xargs) bundled since v0.12.27 via gnulib `time_rz` cast-patch
(API-26 `timezone_t` compat); regular files win over applet symlinks.
Not bundled: `unzip` (use `bsdtar`/`bsdunzip`), `lsof`, `dos2unix` (no
recipes yet). Tier 2 (runtimes/agents/toolchains) downloads on demand.

## Offline builds

Recipe source archives are cached under `$BIONIC_WORK_CACHE/<slug>/`
(slug = recipe dir name; ABI variants share the slug, `stage/` is
recreated per run and `*-src` trees are pruned after cached builds —
archives persist). Default unset = fresh temp WORK per run (legacy).
Set `BIONIC_WORK_CACHE=$HOME/.cache/bionicshell/recipes` to reuse
downloads across runs — second builds make zero network calls
(verified with poisoned `curl`; prune behavior covered by
`test_work_cache_reuses_archive`). The `.bpkg` pool defaults to
`$HOME/.cache/bionicshell/prefix-pool` (`BIONIC_POOL_DIR` override),
outside `build/`, so `reset_build()` cannot wipe reuse. Fully-offline
cold build = pre-seed the cache tarballs once, then build with no
network (archives SHA-256-verified by every recipe regardless of cache).


## Tier 2 toolchain (hosted, v0.12.34)

`make` (4.4.1-r1) and `cmake` (3.31.6-r1) build as Tier-2 bionic
packages (not bundled in the APK; install via `bpm repo add` test repo).
cmake cross-build notes (proven 2026-12-27): system cmake drives the
cross configure (bootstrap-stage binary cannot build/install);
`SYSTEM_NAME=Linux` + `VERSION=1` escape hatch; bare compiler paths;
`_GNU_SOURCE`; bundled libuv with `pthread-fixes.c`; `cmAffinity`
Android exclusion; `HAVE_LIBSOCKET=OFF`; system libarchive (bundled
needs `android_lf.h`); bundled `libc++_shared.so` shipped in-package.
Compiler for user code (`clang` on-device) remains the open Tier-2
item — see llama-clone-build.txt in the File Cabinet.
