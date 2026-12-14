# BionicShell Prebuilt Prefix — Full Revision Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. No sub-agents — implement natively, step by step, committing per task. **No builds without direct human permission. No push/tag/release until device-green and Gate 4 APPROVE.**

**Goal:** Replace the live first-run install loop with a Termux-methodology prebuilt prefix (cleanroom): host-generated zip containing Tier 0 (bootstrap minimum) + Tier 1 (working Unix day one), extracted atomically on first launch, with a truthful pre-seeded `bpm` database — Tier 2 downloads on demand over HTTPS. Streamlined, efficient, simple (KISS), powerful; no all-in-one APK.

**Architecture:** Host generator (`scripts/generate_prefix.py`, original code) resolves the Tier 0+1 dependency closure from `.bpkg` manifests, extracts payloads into a staging tree, pre-seeds `db.json`/`config.json`, signs the bundled index under a new key, and emits one deterministic `prefix.zip` asset (~25–30 MB; APK ~50 MB class, Termux-scale single-arch). `RuntimeBootstrap` extracts to `usr-staging`, recreates symlinks, verifies checksums, atomically renames to `usr`, then runs a one-shot second stage. `bpm` becomes truthful on day one (`bpm list` shows the bundled closure) and pulls Tier 2 from the signed HTTPS repo (`repo add` → `update` → `install`).

**Tech Stack:** Python (`generate_prefix.py`, `bpkg.py`, `build_recipe.py`, `build.py`), Bash (`bpm.sh`, recipes), Java 8 (`RuntimeBootstrap.java`, `RuntimePaths.java`, `RegressionSelfTest.java`), ECDSA P-256/SHA-256, zstd payloads, `ZipInputStream` extraction.

**Spec:** `docs/PACKAGE-REPO-CATALOG.md` (catalog design record, verified agent survey, lane rationale, §10 first-run landscape: AOSP AVF VM vs proot distros vs Cortex loader-remap vs native bionic); `docs/superpowers/plans/2026-12-10-bionicshell-native-terminal.md` (superseded phases for catalog/runtime; this plan replaces its first-run mechanics).

## Global Constraints

- Cleanroom only: reimplement documented behaviors (prebuilt prefix, staging rename, pre-seeded DB, one-shot second stage). No code copied from Termux, Debian, Alpine, or any agent project.
- Package stays `com.bionic.shell`; signing identity of the *app* unchanged; mainline stays `0.12.x` (next `0.12.6`/`60` after device-green; `0.13+` reserved to `proto_dev/`).
- Native-first: no proot, chroot, qemu, root, VM, or bundled Debian/rootfs image. AOSP's AVF Debian VM and proot-distro/Cortex-style foreign filesystems are explicitly rejected as bases (catalog doc §10); they may only return as optional views behind `bpm`. Bionic backbone only in this plan; glibc/musl agent lanes are project-specific and reopen later per verified artifact (see catalog doc §6.4).
- **Bundle tiers, network-first beyond them (KISS):** BionicShell is an online terminal with a Termux-scale first run. **Tier 0** (bootstrap minimum: `bash` + `bpm` + `curl/openssl/jq/ca-certificates` + coreutils-class essentials) and **Tier 1** (working Unix day one: `git, openssh, tmux, nano, less, ncurses, libevent, libarchive, gzip/xz/bzip2, findutils, diffutils, patch, unzip, ed, dash, lsof` subset, `zstd, openssl-dev`, dependency-closed) are **bundled in `prefix.zip`** so first launch is a complete offline Unix with zero manual steps. **Tier 2** (extra catalog, `nodejs`/`python3` runtimes, agents, large tools) is **never bundled** and downloads on demand over HTTPS via `bpm repo add` / `bpm update` / `bpm install`. No 100 GB all-in-one APK. Offline first-run works by design (Tier 0+1 complete); Tier 2 installs simply wait for connectivity. `INTERNET` (already declared) is required for Tier 2, `git`, websearch, and all data access.
- No push/tag/release until device-verified; local commits only; Gate 4 required before any remote write.
- Every `.bpkg`: license + license file in payload; ELF `p_align >= 16384`; static ELFs rejected unless recipe opts in.
- Signing private key lives outside the repo (0600), never committed, never in the APK; new pubkey ships in `app/src/main/assets/repo/` and `etc/bpm/public.pem`.
- One phase at a time, in dependency order. A phase's host gate must pass before the next phase starts. No builds (recipes, generator runs, APK builds) without direct human permission.

## Review Focus

1. Corrupt/truncated `prefix.zip` extracts partially and is treated as good — user expects staging cleanup + retry, never a half prefix marked complete.
2. Killed mid-extraction leaves staging + prefix double footprint or a stale staging dir that blocks relaunch — expect free-space precheck and idempotent retry.
3. New pubkey signature mismatch bricks `bpm update` (old installs rotate trust on APK install; data wipe documented) — expect loud `doctor` failure, not silent acceptance.
4. Symlink in payload escapes `$PREFIX` (`../`, absolute) — expect rejection at generate time and at extract time.
5. `PATH` flip (`$PREFIX/bin` before `/system/bin`) breaks wrapper/llama resolution — expect `which tar` + llama smoke to pin it.
6. Competitor regression: proot/VM approaches (AOSP Terminal, Cortex) make "native instant" feel slow by comparison — expect the device sheet to measure time-to-prompt (online and offline), our stated differentiators (catalog doc §10.3).
7. Bundle creep past Tier 1 inflates the APK and contradicts KISS — expect Tier 2 (runtimes/agents/large tools) to stay download-only; Tier 0+1 bundle stays Termux-scale (~25–30 MB zip). Offline first-run must still reach the full Tier 1 Unix; Tier 2 installs simply wait for connectivity.

---

## Task 0: New signing keypair + trust rotation

**Files:**
- Create (outside repo): `~/.config/bionicshell/bionicshell-2026-private.pem`, `~/.config/bionicshell/bionicshell-2026-public.pem` (0600 on private)
- Modify: `app/src/main/assets/repo/bionicshell-2026.pub.pem` (replace content; filename kept)
- Modify: `docs/PACKAGE-REPO-CATALOG.md` §3 (record new fingerprint, rotation note; old `dff23c65…` retired)
- Test: `scripts/test_bpkg.py` secret-scan assertion (add case: repo tree contains no `PRIVATE KEY` header)

**Interfaces:**
- Consumes: `scripts/bpkg.py keygen --out-dir <dir> --name bionicshell-2026`
- Produces: sign-key path for Tasks 2–3; pubkey fingerprint for docs/tests

- [ ] **Step 1:** Run keygen into `~/.config/bionicshell/`; record SHA-256 fingerprint of the public PEM (hash only, never key bytes).
- [ ] **Step 2:** Replace `assets/repo/bionicshell-2026.pub.pem` with the new public key; update catalog doc.
- [ ] **Step 3:** Add/run secret-scan test → expect 0 `PRIVATE KEY` headers under repo tree (excluding `.git`).
- [ ] **Step 4:** Commit `feat(repo): rotate signing keypair (new trust root)`.

## Task 1: Missing-Unix recipes (bionic backbone completion)

**Files:**
- Create: `packages/<name>/recipe.sh` per tool below, following `packages/bash/recipe.sh` pattern (pinned URL+SHA-256, `stage()`, license, `PKG_DEPENDS`)
- Modify: `packages/toybox/recipe.sh` — install applet symlinks (`make install` style into `$PREFIX/bin`: `ls, cp, mv, rm, cat, head, tail, wc, sort, grep, sed, awk, find, xargs, sha256sum, mktemp, date, tar`-replacement notes) instead of multicall-only `install_flat`; keep libarchive `bsdtar` as `tar`
- Test: `scripts/test_build_recipe.py` — one case (or table entry) per new recipe

**Scope (Tier 0+1 bundled, Tier 2 download-only):** Tier 0 = existing seed essentials (`bash, bpm, curl, openssl, ca-certificates, jq, zlib`) + toybox-applet coreutils + `tar` handling. Tier 1 = `git, openssh, tmux, nano, less, ncurses, libevent, libarchive, zstd, openssl-dev` (recipes exist) + new recipes `gzip, xz, bzip2, findutils, diffutils, patch, unzip, ed, dos2unix, dash, lsof` subset — all dependency-closed into `prefix.zip`. Tier 2 (`nodejs`/`python3` runtimes, agents, large tools) is out of this task entirely and published to the HTTPS repo later. `procps/util-linux/inetutils/net-tools` partials only where Android permits and only if Tier 1 smoke needs them; honest exclusions documented in `docs/PACKAGES.md`.

- [ ] **Step 1:** For each tool: failing recipe test first → run → FAIL (missing recipe).
- [ ] **Step 2:** Implement `stage()` (fetch+verify+cross-configure+strip+license) → run test → PASS + `bpkg.py verify` OK.
- [ ] **Step 3:** Extend toybox recipe; verify applet symlinks land in stage tree.
- [ ] **Step 4:** Commit per package `feat(packages): <name> bionic recipe`.

## Task 2: Prefix generator (`scripts/generate_prefix.py`)

**Files:**
- Create: `scripts/generate_prefix.py`, `scripts/test_generate_prefix.py`
- Modify: `docs/PACKAGES.md` (bundled-essentials table vs downloadable catalog table; HTTPS repo URL + `repo add` flow)

**Interfaces:**
- Consumes: built pool dir (`pool/<name>/<name>-<ver>-arm64-v8a-bionic.bpkg`), `--sign-key`, `--pubkey`
- Produces: `app/src/main/assets/bootstrap/prefix.zip` + `SHA256SUMS` (Tier 0+1); staging tree with pre-seeded `var/lib/bpm/db.json` (bundled packages installed: version/abi/sha256/payload_sha256/license/files/depends/provides/conflicts), `etc/bpm/config.json` (bundled `file://…/etc/bpm/repo` as offline fallback + HTTPS Tier 2 repo registered), `etc/bpm/repo/{pool/,stable/arm64-v8a/bionic/index.json{,.sig}}` for the bundled subset, symlink manifest, deterministic zip (sorted entries, fixed mtime); Tier 2 catalog published separately via `publish_repo.py` to HTTPS hosting

- [ ] **Step 1:** Failing tests: closure resolution (diamond + missing dep + cycle + conflict), DB seeding truthfulness, symlink round-trip (incl. escape rejection), zip determinism (same inputs → same bytes), tampered payload rejected.
- [ ] **Step 2:** Implement generator (topological extract in closure order; fail closed on ELF/license/ABI/path violations).
- [ ] **Step 3:** Run generator tests → all PASS.
- [ ] **Step 4:** Commit `feat(prefix): host generator for prebuilt bionic prefix`.

## Task 3: Build wiring (`scripts/build.py`)

**Files:**
- Modify: `scripts/build.py` — add `prefix` command (recipes → pool → generate → zip); `apk/check/release` call it; `source_files()` excludes generated `prefix.zip` from the source archive (document why: APK asset, regenerable)
- Test: `scripts/test_bpm.py` — pre-seeded `db.json`/`config.json` survive `bip_init` (no clobber); `scripts/test_publish_repo.py` unchanged

- [ ] **Step 1:** Failing test: `bip_init` over pre-seeded home preserves DB contents.
- [ ] **Step 2:** Implement `prefix` command + wiring.
- [ ] **Step 3:** Run `build.py test` fast suites (excluding 40-min recipe rebuild unless Task 1 changed recipes) → PASS.
- [ ] **Step 4:** Commit `feat(build): prefix generation in build pipeline`.

## Task 4: Runtime rewrite (Java, cleanroom)

**Files:**
- Modify: `app/src/main/java/com/bionic/shell/RuntimeBootstrap.java` — staging extract (`ZipInputStream` → `usr-staging`, symlink recreation via `Os.symlink`, exec chmods for `bin/*, libexec/*`), checksum verify before rename, atomic `renameTo`, one-shot second stage (symlink lock file, postinst hooks registry — ships no-op initially), `RUNTIME_VERSION` bump to 15; delete `bootstrap.sh` exec loop and `bin/bootstrap` wrapper (document removal in `PACKAGES.md`; manual `bootstrap` command retired)
- Modify: `app/src/main/java/com/bionic/shell/RuntimePaths.java` — write env/mkshrc after rename; `PATH=$PREFIX/bin:/system/bin`; `command-not-found` hook (own small script: `bpm search` suggestion on miss)
- Modify: `app/src/main/java/com/bionic/shell/PackageRepository.java` — only if needed to read bundled index from new prefix layout (expected: root path unchanged)
- Test: `RegressionSelfTest.java` — replace `bootstrap` check with `prefix-ready` (bash/bpm/git/tmux/tar present), `prefix-db` (registered count == closure size), `prefix-atomic` (truncated-zip simulation → staging cleaned, retry succeeds), keep `runtime-nocopy`

- [ ] **Step 1:** Failing device checks first (extend RegressionSelfTest, run on current build → FAIL as expected).
- [ ] **Step 2:** Implement extraction + rename + second stage + PATH/mkshrc changes.
- [ ] **Step 3:** Host gate: `build.py check` (incl. `check_java6`) → PASS.
- [ ] **Step 4:** Commit `feat(runtime): atomic prebuilt-prefix first run`.

## Task 5: bpm alignment (no rewrite) + research memo

**Files:**
- Modify: `scripts/bpm.sh` — `bip_init` create-if-absent only (DB + config); `bip_doctor` PATH expectations prefix-first. No behavior redesign.
- Create: `docs/BPM-RESEARCH.md` — bpm vs apk/pacman/apt/mpkg/bpkg patterns (signed index, atomic update, locking, journal rollback, ABI pinning, resolution); gaps + recommended follow-ups. **Documented only.**

- [ ] **Step 1:** Failing `test_bpm.py` cases for init-preservation + doctor.
- [ ] **Step 2:** Minimal `bip_init`/`doctor` fixes.
- [ ] **Step 3:** Write memo; commit `docs(bpm): research memo + init alignment`.

## Task 6: Full gate + device verification (hold rule)

**Files:**
- Modify: `app/version.properties` — `59/0.12.5` local → next local code; bump only after smoke passes
- Modify: `docs/PACKAGES.md` (final first-run table + smoke sheet)

- [ ] **Step 1:** Full host gate `JAVA_HOME=… python3 scripts/build.py check` → all suites green (recipe suite only rerun if recipes changed).
- [ ] **Step 2:** Build local APK fast path (`build.py apk` + manual archive/SHA256SUMS, as in v0.12.5-local) → `/sdcard/Download/BionicShell/v0.12.6-local/`. Verify badging/signer/checksums.
- [ ] **Step 3:** Device sheet (fresh/wiped prefix): no manual bootstrap, fully offline Tier 1 prompt (`which tar grep ls sed awk find xargs`, `git --version`, `tmux -V`, `nano --version`, `ssh -V`, `less --version`, `gzip --version`, `zstd --version` all from the bundle), then online: `bpm update` (valid under new key), `bpm list` (bundled closure truthful), `bpm doctor`, kill-mid-first-run → relaunch recovers. Record File Cabinet logs.
- [ ] **Step 4:** Local commit only. **Stop. Wait for human device-green + Gate 4 APPROVE before any push/tag/release.**

Expected outcome: fresh install launches into a complete Tier 0+1 Unix bundled in the APK (prompt in seconds, fully offline, zero manual steps) with Tier 2 one `bpm install` away over HTTPS; `bpm` DB truthful; agent lanes remain deferred project-specific work.

**Landscape note (2026-12-14 research, catalog doc §10):** Termux is the only shipped native-bionic precedent for this shape; AOSP Terminal (AVF Debian VM, ~550 MB download) and proot distros (Andronix/UserLAnd/proot-distro) trade instant native boot for foreign filesystems, and Cortex (`LD_PRELOAD` Ubuntu remap) is the productionized form of our rejected debian_view. None is a template. Our claimed edges to defend in the device sheet: seconds to prompt offline, Termux-scale lean APK with no VM/rootfs bytes, Tier 2 download-on-demand, single-APK multi-libc.
