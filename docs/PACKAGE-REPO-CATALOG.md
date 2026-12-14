# Package repo & catalog for a custom Unix environment

Status: design record (2026-12-14). Decision: **BionicShell builds and
maintains its own catalog.** No distro binary pool is installed directly.
This document records why, how every Linux distribution actually sources
packages, what the public mirrors can and cannot do for us, and why the
catalog is split into three libc lanes.

Cleanroom note: methodologies below are reimplemented from documented
behavior of public systems. No code is copied from Termux, Debian, Alpine,
or any other project into this repository.

## 1. The problem in one paragraph

Linux has no single unified package standard. Each distribution combines
four choices that must all match before a binary package can run:

1. **CPU architecture** — BionicShell targets `arm64-v8a` only.
2. **libc ABI / loader** — bionic (Android), glibc, or musl. A binary
   linked for one loader does not run under another.
3. **Filesystem layout** — expected install prefix and system paths
   (`/usr`, `/etc`, `/var/lib/dpkg`, or a single Android app prefix).
4. **Package-manager database and maintainer scripts** — dpkg, pacman,
   apk, or `bpm`; each records installed files differently and runs
   install scripts with different assumptions.

A shell (bash, mksh, dash) is only the command interpreter. None of the
four layers above is solved by the shell. A stock Debian package fails
outside a Debian-shaped root not because of the shell, but because the
binary underneath expects a glibc loader, `/usr`-style paths compiled in,
and a dpkg database beside it.

## 2. Where every distro's packages actually come from

There is no central Linux warehouse. The chain is the same everywhere:

1. **The upstream author publishes source once.**
   - GNU projects on `ftp.gnu.org`
   - kernel.org projects on `mirrors.edge.kernel.org` (git, nano, ...)
   - GitHub/GitLab releases or tags (most modern projects)
   - Project sites: `curl.se`, `openssl.org`, `invisible-mirror.net`,
     `cdn.openbsd.org` (OpenSSH), `landley.net` (toybox)
   - Language ecosystems: crates.io, PyPI, npm, CPAN

2. **A distro maintainer writes a build recipe** against that source:
   - Debian/Ubuntu: `debian/control` + `debian/rules`
   - Fedora: a `.spec` file
   - Arch: a `PKGBUILD`
   - Alpine: an `APKBUILD`
   - Termux: a `build.sh` per package
   - **BionicShell: `packages/<name>/recipe.sh`**

3. **The distro's build farm compiles it** and publishes source + binary
   + signed index in its own pool.

4. **Mirrors redistribute the distro's pool.** `deb.debian.org`,
   `dl-cdn.alpinelinux.org`, and `packages.termux.dev` are mirrors of
   their own distributions — they are distribution points, not origins.

`linux.org` is a community/news site. It is not a package source for any
distro. AOSP/NDK documentation describes the Android sysroot, headers,
and libraries; it does not publish a general-purpose Unix package
catalog either.

Conclusion: everyone who ships a native environment maintains recipes.
Termux's catalog exists because thousands of maintainer-written recipes
were compiled by their build system. BionicShell's catalog will exist
the same way, at our own pace.

## 3. What BionicShell does today (verified in-tree)

- One recipe per package at `packages/<name>/recipe.sh`. Each pins an
  upstream URL and SHA-256, declares `PKG_DEPENDS`, and defines a
  `stage()` that fetches, verifies, cross-compiles, and stages.
- `scripts/build_recipe.py` selects a toolchain per ABI
  (`toolchain_environment`: bionic → NDK/host clang, glibc →
  `aarch64-linux-gnu-gcc`, musl → `musl-gcc`), sources the recipe,
  runs `stage()`, then packs with `scripts/bpkg.py build` into a
  `.bpkg` (manifest + `payload.tar.zst`, ELF `p_align >= 16384` gate).
- `scripts/publish_repo.py` copies the pool and emits one signed index
  per lane: `stable/arm64-v8a/<abi>/index.json` (+ `.sig`), then
  verifies the whole repo with `bpkg.py verify-repo`.
- `scripts/bpm.sh` installs only from a repo whose configured `abi`
  equals the manifest `abi` (`bip_repo_abi` pin, manifest check at
  install). Default lane is `bionic`.
- The APK bundles a bionic seed (`app/src/main/assets/bootstrap/`,
  11 packages) plus glibc/musl runtime libraries
  (`app/src/main/assets/runtime/{glibc,musl}/`) and multi-libc launchers
  (`liblauncher.so`, `libgloader.so`, `libmloader.so`, wrappers in
  `RuntimeBootstrap.java`). All 18 current recipes declare
  `PKG_ABI=bionic`.

## 4. Why we cannot just link the public mirrors

The three public pools that superficially match our three lanes are:

| Pool | URL | Lane it serves | Why it is not drop-in |
|---|---|---|---|
| Debian | `deb.debian.org` | glibc | Expects `/usr`-layout root, glibc loader, dpkg DB, maintainer scripts |
| Alpine | `dl-cdn.alpinelinux.org` | musl | Expects musl root layout, apk DB, musl loader |
| Termux | `packages.termux.dev` | bionic | Built for `/data/data/com.termux/files/usr` — prefix compiled into binaries |

Public availability does not imply portability:

- **Retargeting a finished binary** means rewriting the ELF interpreter,
  library paths, and every hardcoded prefix string, then translating
  maintainer scripts and the package database. It can appear to work
  for a trivial script package and fail silently later on an unseen
  config path. Rebuilding from source compiles the correct prefix in
  from the start.
- **Termux binaries** are the clearest case: their documentation states
  packages are built for `com.termux` and must be rebuilt for any other
  app package name. Copying their bootstrap into `com.bionic.shell`
  does not work, however attractive the first-run shape is.
- **Debian binaries** are generic, but only inside a Debian-shaped
  filesystem view. That was the quarantined `debian_view` prototype
  (`proto_dev/`, 58 MB base image, APK 21.3 MB → 76.5 MB): feasible,
  heavy, and fragile under Android exec restrictions. It remains a
  possible later optional view, not the native base.

What the mirrors *are* good for: **discovery**. Searching them tells us
what exists, what version is current, and what a package depends on —
before we write our own recipe. They are a map, not a supply line.

## 5. Aliases, masks, and "bridges" for naming conflicts

Shell aliases are interactive-shell text substitution. They do not
reliably apply to scripts, subprocesses, or the package manager itself,
and recursive shadowing is a debugging hazard. Aliases must never be
package-manager infrastructure.

The correct mechanism, already in use, is filesystem-level:

- wrapper scripts and symlinks in `$PREFIX/bin`
- `$PREFIX/bin` ordered before `/system/bin` on `PATH` (the "mask")
- toybox applet symlinks (`ls`, `cp`, `grep`, ...) exposed as links to
  one multicall binary — the automated form of the same idea

Renaming plus links solve command *names*. They do not solve compiled-in
prefix paths, loader choice, or database format. Those require a rebuild.

## 6. The three lanes — do we need three catalogs?

Short answer: **yes, and the code already enforces it. But "three
catalogs" means three signed indexes over one shared pool format — not
three separate package universes.**

### 6.1 What "lane" means here

"Architecture" in casual conversation conflates two axes. BionicShell
has exactly one CPU architecture (`arm64-v8a`) and three libc ABIs:

- `bionic` — Android's libc, via the system linker. Native default.
- `glibc` — GNU libc, via our patched loader (`libgloader.so`) and
  runtime libs in `lib/glibc`.
- `musl` — musl libc, via our loader (`libmloader.so`) and runtime
  libs in `lib/musl`.

A `.bpkg` manifest carries one `abi`. The publisher writes one index
per ABI (`stable/arm64-v8a/bionic/index.json`, `.../glibc/...`,
`.../musl/...`). `bpm` refuses a package whose manifest ABI differs
from the selected repo's ABI. The lanes are therefore physically
separate indexes, but they share one pool format, one signing flow, and
one recipe mechanism (`PKG_ABI` selects the toolchain).

### 6.2 Do we need all three for the Unix catalog?

**No.** The native Unix userland (`bash`, `coreutils` via toybox,
`git`, `tmux`, editors, ...) lives entirely in the **bionic lane**.
glibc and musl packages of the same tools would be duplicates that
users never need, because every native tool runs through bionic
directly. Building the whole Unix catalog three times would triple
recipe labor for zero user benefit.

### 6.3 Do we need all three for the Agent catalog?

**Yes — this is where the lanes earn their keep.** The roadmap's
prebuilt-agent phase (see
`docs/superpowers/plans/2026-12-10-bionicshell-native-terminal.md`,
Phase 3) ships third-party agent binaries that exist only as finished
upstream builds, each tied to one libc:

- Agents published as `linux-arm64-musl` builds → musl lane, run via
  the musl loader.
- Agents published as `linux-arm64` (glibc) builds → glibc lane, run
  via the patched glibc loader.

We cannot rebuild those agents from source as `.bpkg`s the way we build
`git` — they arrive as opaque binaries, and each upstream chooses its
libc. Supporting them requires the glibc and musl lanes to exist as
first-class catalog lanes, with their own signed indexes and loader
routing. That is precisely why `ABIS = ("bionic", "glibc", "musl")` is
wired through `bpkg.py`, `build_recipe.py`, `publish_repo.py`, and
`bpm.sh` today, even though every recipe is currently bionic.

### 6.4 The maintenance rule that follows

- **Bionic lane:** full Unix catalog, built from our recipes. This is
  the default lane and the first-run prefix.
- **glibc / musl lanes:** agent/runtime lane only. Entries are
  upstream-built binaries repacked as `.bpkg`s (payload + manifest,
  runtime libs bundled or resolved in-lane), never a duplicate Unix
  userland. A package enters a glibc/musl lane only when an agent or
  runtime requires that ABI.
- **One recipe, one lane.** `PKG_ABI` mismatch fails the build. Cross-
  lane dependencies are forbidden: a glibc package may depend only on
  glibc packages, because the loader and library path differ.
- **Cost asymmetry is intentional:** maintaining three *indexes* is
  cheap (one publisher, three outputs). Maintaining three *Unix
  catalogs* would be triple waste. We pay for the indexes, not for
  triplicated tools.

So yes: we maintain three catalogs in the index sense. No: we do not
maintain three copies of the Unix system. One native catalog, two
agent lanes.

## 7. On-device builds ("wheels in our shell")

Downloading, hash-verifying, extracting, and packing can already happen
on device (curl/openssl/tar/zstd ship in the seed). Compiling cannot:
the device ships no compiler. An on-device `bpm build` would require a
bundled toolchain package (clang + linker + sysroot + make), on the
order of hundreds of megabytes and minutes of CPU/battery per package,
plus native-build recipe variants. That is a legitimate later layer —
and the honest way to grow it is as a normal bionic `.bpkg` toolchain
built by our own recipes. It is not a shortcut around recipes, and it
is not needed for first-run: first-run ships prebuilt, like every
distro's installed system ships prebuilt.

## 8. Industry context

The userland ecosystem has never unified on one package format, one
libc, or one filesystem layout. Debian, Fedora, Arch, Alpine, Termux,
and Nix each made different trade-offs, and experimentation continues.
BionicShell's stance in that landscape:

- Native-first: bionic is home; no fake root in the default path.
- Multi-libc as a compatibility feature for opaque agent binaries,
  not as three parallel distros.
- Own catalog, own signing key, own recipes — small, verifiable, and
  ours to evolve.
- Public mirrors used for discovery and reference, never installed
  blindly.

That is a defensible position in an unstandardized field: we control
what runs, we can prove what it is, and the lanes exist exactly where
compatibility demands them.

## 9. Related documents

- `docs/PACKAGES.md` — catalog table, repo commands, publishing flow
- `docs/superpowers/plans/2026-12-10-bionicshell-native-terminal.md` —
  phased plan; Phase 3 defines the agent lanes
- `proto_dev/README.md` — quarantined Debian-view prototype record
