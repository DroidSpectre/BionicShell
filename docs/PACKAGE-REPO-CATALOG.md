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
- Trust root rotated 2026-12-14: new ECDSA P-256 keypair generated
  with `bpkg.py keygen`; public fingerprint (SHA-256 of PEM file)
  `a22aa53fa0609c7962abbd5ab7c478628cc7b67fdfe6f4a2ad8285c7e3bdd447`,
  shipped at `app/src/main/assets/repo/bionicshell-2026.pub.pem`.
  Private key lives at `~/.config/bionicshell/` (0600, outside the
  repo, never committed or shipped). Previous key
  (`dff23c65…`, private half lost — only the public half survived)
  is retired. Until the prefix generator re-signs the bundled index
  (plan Task 2), the old seed index intentionally fails verification
  under the new pubkey.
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
upstream builds, each tied to one libc. We cannot rebuild those agents
from source as `.bpkg`s the way we build `git` — and several are closed
source — they arrive as opaque binaries, and each upstream chooses its
libc. Supporting them requires the glibc and musl lanes to exist as
first-class catalog lanes, with their own signed indexes and loader
routing. That is precisely why `ABIS = ("bionic", "glibc", "musl")` is
wired through `bpkg.py`, `build_recipe.py`, `publish_repo.py`, and
`bpm.sh` today, even though every recipe is currently bionic.

**Correction (verified 2026-12-14).** An earlier draft of this section
stated "OpenCode `linux-arm64-musl` via musl loader, Grok
`linux-arm64` (glibc) via patched glibc loader" (carried from the
roadmap). Direct inspection disproves the OpenCode half:

- The OpenCode binary running in this development environment
  (v1.19.6, `/usr/local/bin/opencode`) is **dynamically linked glibc**:
  interpreter `/lib/ld-linux-aarch64.so.1`, `NEEDED libc.so.6`,
  resolved via `ldd` in a Debian 12 (bookworm) proot. Verified by
  `readelf`/`ldd` on the binary itself.
- OpenCode's published assets confirm it ships **both** lanes:
  `opencode-linux-arm64.tar.gz` (glibc) and
  `opencode-linux-arm64-musl.tar.gz` (musl), per
  `github.com/anomalyco/opencode/releases` and `opencode.ai/docs`.
  Either lane can host it; glibc is the default proof.

The representative agent survey below replaces assumption with
per-project evidence. Lane assignments follow the *published artifact*,
never the roadmap's shorthand. This correction validates the
architecture rather than weakening it: both task lanes are required
because real agents land in both.

#### Verified agent survey (2026-12-14)

Method: GitHub release asset names + installer scripts + (where
downloaded) `readelf` interpreter checks. `arm64`/`aarch64` only.

| Agent | Source | Published Linux arm64 builds | Lane for BionicShell | Notes |
|---|---|---|---|---|
| **OpenCode** (Anomaly/SST) | MIT, TypeScript/Bun | `opencode-linux-arm64.tar.gz` **and** `opencode-linux-arm64-musl.tar.gz` (plus `opencode-native` Rust preview, `aarch64-unknown-linux-gnu`, no musl build; OpenCode 2 desktop `.deb`/`.rpm`/AppImage) | glibc (default) or musl | Local proof: installed v1.19.6 is glibc-dynamic in Debian proot. Both lanes viable; pick glibc first. ~75–132 MB per asset. |
| **Kilo Code** (Kilo-Org) | MIT, OpenCode fork | `kilo-linux-arm64.tar.gz` **and** `kilo-linux-arm64-musl.tar.gz` (+ baseline variants, VSIX, npm `@kilocode/cli`) | glibc or musl | Direct OpenCode lineage (§packages `@opencode-ai/*`). Mirrors OpenCode's dual-lane publishing. |
| **Claude Code** (Anthropic) | Proprietary binary, open installer | `claude-linux-arm64.tar.gz` **and** `claude-linux-arm64-musl.tar.gz`; signed apt/dnf/apk repos | glibc or musl | Docs require Ubuntu 20.04+/Debian 10+/Alpine 3.19+; wrong-libc binary fails with missing `ld-linux`. Reputable reference for dual-lane publishing. |
| **Codex CLI** (OpenAI) | Apache-2.0, Rust | **`codex-aarch64-unknown-linux-musl.tar.gz` only** (statically linked musl; PyPI wheels `manylinux` glibc + `musllinux` variants) | musl | Strongest proof musl lane is required: no glibc GitHub binary. Needs `bubblewrap` sandbox binary (`bwrap-aarch64-unknown-linux-musl`) alongside. |
| **Pi** (earendil-works) | MIT, TypeScript/Node+Bun bundle | `pi-linux-arm64.tar.gz` only (124 MB Bun executable, ELF interp `/lib/ld-linux-aarch64.so.1` — verified by header read; native `.node` addons glibc-linked against system libs). npm path requires Node ≥22.19 | glibc (bundled binary) / bionic-via-Node (npm) | No musl asset published. Official Termux guide installs via `pkg install nodejs git` + npm under Termux bionic — i.e. the *JS* agent runs on the backbone, only the bundled binary needs glibc. Model for backbone-first integration. |
| **Grok Build** (xAI) | Apache-2.0 Rust source (`github.com/xai-org/grok-build`); release binary closed, shipped only via `x.ai/cli/install.sh` (no GitHub Releases) | `linux-aarch64` single platform string in both installers; no musl/glibc suffix in artifact names (stable `1.0.112`, 182 MB) | **Deferred — further research required; do not catalog** | No lane differentiation established: nothing yet proves Grok needs a task lane at all. One interrupted header check during analysis reported "statically linked, no INTERP" (Rust `musl` static builds are common), but the probe was deleted before confirmation and is **not** recorded as verified fact. Correct status: unverified. Future gate if revisited: fresh download + `readelf -l`/`-d` + `ldd` + loader smoke — only with explicit permission. Until then Grok Build is out of the catalog plan entirely. |
| **DeepSeek Harness** (`dsh`) | MIT, Node/pnpm, Cordis plugin harness | No standalone Linux binary releases (GitHub 404 on latest-release API = no releases); run via `npx @deepseek-ai/dsh` or source build (Node ^22.19/24). Desktop: macOS/Windows only | **bionic backbone** (Node runtime) | Not a lane candidate at all: it is a JS harness. Integration = Node.js bionic package + `dsh` npm payload, same shape as Pi-on-Termux. Developer-preview stability warning applies. |
| **Hermes Agent** (Nous Research) | MIT (repo present), Python | No Linux binary assets (latest release v1.0.4 ships no arm64 binaries); install = source script `~/.hermes/hermes-agent/` + `~/.local/bin/hermes` wrapper; gateway + TUI | **bionic backbone** (Python runtime) | Python-source agent: needs a bionic Python package, then runs as scripts. No ELF lane involved. Always-on gateway design conflicts with Android lifecycle — evaluate as CLI-only first. |
| **Dots** (OpenAI) | **Closed service, not open source** | No downloadable binary at all: cloud agents ("your dot") with their own cloud computer, ChatGPT Pro/Business/Enterprise plans | **None — out of scope** | Verified closed (openai.com/index/introducing-dots, learn.chatgpt.com/docs/dots). Cannot be cataloged, repacked, or self-hosted. Listed here so the name is never confused with an installable agent. |
| **Goose** (AAIF/Linux Foundation) | Apache-2.0, Rust | `goose-aarch64-unknown-linux-gnu.tar.gz` **and** `goose-aarch64-unknown-linux-musl.tar.gz` (+ vulkan variants, `.rpm`s) — verified v1.63.0 asset names | glibc (default) or musl | Dual-lane publishing like OpenCode/Kilo. Either task lane works; header proof still required before any repack. |
| **Crush** (Charm) | FSL-1.1-MIT (source-available, not OSI) | Single Go binary | TBD — verify; license review first | Go binaries are typically static (no libc interp) → may run on bionic directly without any lane. License is not OSI open source; decision needed before shipping. |
| **Cline / Qwen Code / Aider** | Apache-2.0 | IDE/CLI agents; Aider is Python (`pip`), Cline/Qwen are npm/Node shapes | Likely **bionic backbone** (Node/Python) | No verified standalone arm64 ELF lane yet. Same treatment as Pi/Hermes: backbone runtime first, binary never assumed. |
| **Roo Code / Continue** | Apache-2.0 but dead | Roo archived 2026-05-15; Continue read-only/unmaintained | **Exclude** | Documented so they are not rebuilt from stale lists. |

Patterns the survey establishes:

1. **Dual-lane publishing is the industry norm** for Bun/Node agents
   (OpenCode, Kilo, Claude Code each ship glibc *and* musl arm64
   assets). We will always need both task lanes available.
2. **Musl-only exists in production** (Codex CLI). A glibc-only
   catalog would exclude it; a musl-only catalog would exclude Pi's
   bundled binary. (Grok Build is deferred pending research and is
   not counted either way.)
3. **Many agents need no lane at all.** Node/Python harnesses (Pi via
   npm, DeepSeek Harness, Hermes) run on the bionic backbone once the
   runtime exists. Static Go binaries (Crush class) may need no libc
   lane either. The backbone absorbs these; lanes are only for
   dynamically-linked opaque binaries.
4. **Closed artifacts stay out until verified** (Dots fails at step
   one: no artifact exists; Grok Build is deferred for lack of a
   verified lane need). "Published by a reputable source" is
   necessary but not sufficient: readable release provenance +
   `readelf` proof + loader smoke are the gate.

### 6.4 The maintenance rule that follows

- **Bionic backbone (default lane):** full Unix catalog, built from our
  recipes, plus JS/Python *runtimes* (`nodejs`, `python3`) whose
  script agents (Pi-npm, DeepSeek Harness, Hermes, Aider class) ride
  on top. This is the first-run prefix and the integration path for
  everything that can run as interpreted code.
- **glibc / musl task lanes (project-specific, for now):** opaque-
  binary lanes only, scoped per project as needed — never a general
  Unix catalog. Entries are upstream-built binaries repacked as
  `.bpkg`s (payload + manifest, runtime libs bundled or resolved
  in-lane). A package enters a glibc/musl lane only when a verified
  agent artifact requires that ABI (OpenCode/Kilo/Claude: either;
  Codex: musl; Pi-bundled: glibc). Grok Build has no verified lane
  need and is deferred out of scope until further research proves
  otherwise.
- **One recipe, one lane.** `PKG_ABI` mismatch fails the build. Cross-
  lane dependencies are forbidden: a glibc package may depend only on
  glibc packages, because the loader and library path differ.
- **Cost asymmetry is intentional:** maintaining three *indexes* is
  cheap (one publisher, three outputs). Maintaining three *Unix
  catalogs* would be triple waste. We pay for the indexes, not for
  triplicated tools.
- **Verification before cataloging:** every agent artifact gets
  `readelf -l` (interpreter), `readelf -d` (`NEEDED`), size/hash pin,
  and a loader `--version` smoke on device. Unverified = uncataloged.

So yes: we maintain three catalogs in the index sense. No: we do not
maintain three copies of the Unix system. One bionic backbone, two
project-specific task lanes for binaries we could not otherwise run.

**Refocus (2026-12-14).** Agent research is paused. The main
BionicShell development plan is the bionic backbone revision only:
full Unix first-run prefix (Termux-methodology shape, cleanroom
implementation), new signing key, atomic staging extraction, and a
truthful pre-seeded `bpm` database — see
`docs/superpowers/plans/2026-12-14-bionicshell-prebuilt-prefix.md`.
glibc/musl agent lanes reopen only per-project, with verified
artifacts, after the backbone is device-green. No agent binary —
Grok Build included — is on the critical path.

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

## 9. Delivery model — Tier 0+1 bundled, Tier 2 downloads

Clarification (2026-12-14): "offline" describes only the first-run
bootstrap, never the product. BionicShell is a **network-first**
terminal (KISS: streamlined, efficient, simple, powerful) with a
Termux-scale bundled first run:

- **Tier 0 — bootstrap minimum (bundled):** `bash` + `bpm` +
  `curl`/`openssl`/`jq`/`ca-certificates` + coreutils-class essentials.
  Enough to reach a prompt and fetch everything else.
- **Tier 1 — working Unix day one (bundled):** Tier 0 plus `git`,
  `openssh`, `tmux`, `nano`, `less`, `ncurses`, `libevent`,
  `libarchive`, `gzip`/`xz`/`bzip2`, `findutils`, `diffutils`, `patch`,
  `unzip`, `ed`, `dash`, `lsof` subset, `zstd`, `openssl-dev`,
  dependency-closed (~28 packages). First launch is a complete
  offline Unix with zero manual steps — the Termux first-run promise.
  Bundled zip ~25–30 MB; APK ~50 MB class (single-arch, arm64 only).
- **Tier 2 — everything else (downloaded):** extra catalog packages,
  `nodejs`/`python3` runtimes, agents, large tools — never bundled.
  Pulled on demand over HTTPS via `bpm repo add` → `bpm update` →
  `bpm install`. `git`, websearch, package management, and all data
  access assume the network (`INTERNET` already declared).
- No all-in-one 100 GB APK. Offline degrades gracefully (full Tier 1
  prompt + `bpm` still usable; Tier 2 installs wait for connectivity)
  but is never the intended steady state beyond first run.

Termux works the same way: a ~31 MB bootstrap zip in the APK carrying
its working day-one set, then `pkg install` pulls from the network
forever after. AOSP and proot distros invert it (huge first download)
— heavier, not leaner.

## 10. First-run landscape — every Android Linux methodology

Research record (2026-12-14). Question: besides Termux, is there any
other original bionic-native shell, and what does each first run
include? Answer first: **Termux remains the only shipped,
bionic-native, prebuilt-prefix methodology.** Everything else is a VM,
a proot fake-root, an `LD_PRELOAD` path-remap, or an emulator. This
section diffs them so the backbone plan covers its bases knowingly,
not by accident.

### 10.1 AOSP Linux Terminal (Android 15 QPR1+ → 16/17)

Not a bionic shell. `com.android.virtualization.terminal` boots a
**Debian VM via AVF (crosvm) with its own guest kernel**: enable
"Linux development environment" in Developer Options (hidden,
Pixel/AVF devices only), launch Terminal, download a **~500–630 MB**
Debian image from Google, boot it, connect a WebView to `ttyd` inside
the guest over HTTP, network via Android tethering, shared folder at
`/mnt/shared`. First-run contents = full Debian base as user `droid`
with working `apt` (and Weston GUI apps from 16 QPR2 via gfxstream).
Costs: VM boot time, RAM cap, multi-GB disk, no camera/sensors,
experimental stability. Its image recipe (`build/debian/build.sh` in
AOSP Virtualization) is public — relevant only if an optional view is
ever revived. For BionicShell (no VM, no rootfs, no download) it is a
contrasting pole, not a template: it proves Google chose Crostini-style
virtualization and abandoned the native path we occupy.


### 10.2 The families

**A. Bionic-native (our family).**
- *Termux* — prebuilt prefix zip → staging extract → atomic rename →
  pre-seeded dpkg DB → second-stage postinsts. ~30 direct packages +
  closure; `apt` functional day one; offline first run; seconds.
- *BionicShell today* — bundled `.bpkg` seed → live install loop at
  first launch (`bootstrap.sh`, 9 packages, ~2 s); `bpm` DB created
  empty afterward (untruthful). The prebuilt-prefix plan converges
  this to Termux's shape cleanroom-style.
- *Single-agent native ports* (`opencode-bionic`, `cline-termux`) —
  prove Bun/opentui agents can be rebuilt for bionic (patched JIT,
  16K-aligned `.so`s). Ports, not shells; Termux-hosted.

**B. proot fake-root distros (stock glibc/musl binaries, ptrace).**
Termux `proot-distro`, Andronix (9 distros, downloads rootfs then
`apt`, ~5–30 min), UserLAnd (proot/VM/QEMU modes), AnLinux
(paste-into-Termux scripts), Debian Noroot (legacy), Linux Deploy
(root), RedTerm, LowLevelIDE (Alpine minirootfs), libtermux-android.
First run everywhere: download a full rootfs → fake chroot →
distro's own manager. Costs: ptrace overhead (~10–25×), download
required, Android 12+ phantom-process kills. Family trait: the
*distro* owns the filesystem; the app only provides proot + terminal.

**C. Loader/path-remap native distros (no proot, no VM).**
- *Cortex Terminal* — ships an Ubuntu 26.04 arm64 rootfs and runs
  **stock Ubuntu binaries** on the host kernel via an `LD_PRELOAD`
  path mapper (`/usr`, `/etc` → app storage). Productionized cousin
  of our quarantined `debian_view` idea; `apt` with Ubuntu archive
  day one. Reintroduces the foreign-filesystem world we rejected —
  useful as existence proof, not as substrate.
- *mo-jit Terminal* (pre-alpha) — ARM64→ARM64 JIT + in-process syscall
  gate over a Debian rootfs; ~2× speed claim, unproven at scale.
- *Z2Term* — Alpine/Ubuntu/Arch/Kali in one APK with GUI tab and
  Android-automation helpers; rootfs-download model.

**D. Emulators (explicit non-bionic).**
- *Ghostty Android* — Alpine/Debian via a bundled arm64 emulator;
  its README explicitly excludes "Native, Termux-like
  Android-compatible userland." The honest opposite pole.

### 10.3 First-run diff

| Axis | Termux | AOSP Terminal | proot distros | BionicShell today | Planned prefix |
|---|---|---|---|---|---|
| Kernel | Host, native | Guest (VM) | Host, ptrace fake-root | Host, native | Host, native |
| Libc | bionic (rebuilt) | glibc (Debian) | glibc/musl (stock) | bionic (rebuilt) | bionic (rebuilt) |
| Payload | ~31 MB zip in APK | ~550 MB download | ~200 MB–2 GB download | 6.7 MB seed in APK | ~25 MB zip in APK |
| To prompt | Seconds | Minutes | Minutes | ~2 s (9 pkgs) | Seconds |
| Manager day one | `apt`, DB seeded | `apt`, Debian DB | `apt/apk`, distro DB | `bpm` after loop; DB empty | `bpm`, DB pre-seeded |
| Day-one tools | ~30 + closure | Debian base (100s) | Distro base + extras | 9 (no git/editor) | 18 + new recipes (~28) |
| Offline | Yes | No | No | Yes | Yes |
| Kill mid-setup | Retry clean | VM recovery wipe | Half rootfs | Half prefix, silent | Retry clean (atomic) |

### 10.4 What this means for the plan

- The prebuilt-prefix methodology has exactly one proven native
  precedent (Termux). Adopting its *shape* cleanroom-style is the
  lowest-risk path to a truthful first run; deviating needs evidence
  Termux does not provide.
- AOSP/Cortex/proot all buy catalog size with a foreign filesystem
  (VM image, stock rootfs, or remapped `/usr`). We rejected that trade
  deliberately (`proto_dev/` record). If catalog pace ever demands
  it, it returns as an optional view behind `bpm` — never as the base.
- Our remaining differentiation: native speed without VM/proot, plus
  multi-libc task lanes in one APK. Nobody else ships that combination.
- Agent-lane note: Goose now verified dual-lane (gnu + musl arm64
  assets, v1.63.0), joining OpenCode/Kilo/Claude. Crush remains
  unverified (single `Linux_arm64` asset, FSL license). Grok Build
  remains deferred. None of this is on the backbone critical path.
