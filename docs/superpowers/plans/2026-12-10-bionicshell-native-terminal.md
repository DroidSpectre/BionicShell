# BionicShell Native Terminal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. No sub-agents — implement natively, step by step, committing per task.

**Goal:** Grow the frozen v0.12.3 base into a complete no-proot Android terminal — catalog first, then runtimes, then prebuilt agents, then device bridge — one verified layer at a time, with no Debian/rootfs bloat and no single-utility app builds.

**Architecture:** Keep the existing multi-libc substrate (`liblauncher.so` + `libbexec*` + `libresolvefix*` + patched glibc/musl loaders in `nativeLibraryDir`, `$PREFIX=$HOME/usr`). Extend the existing signed `.bpkg`/`bpm` system (not a second manager): build each package from a `packages/<name>/recipe.sh`, publish a signed static repo, and let `bpm` install into `$PREFIX`. Bionic lane first; glibc/musl lanes use the same recipes/manifests once `bpm` learns non-bionic ABIs.

**Tech Stack:** Java 8 (Android, `minSdk 26`, `targetSdk 36`), C JNI (`liblauncher`, `libbexec*`, `libresolvefix*`), Bash (`scripts/bpm.sh`, `scripts/bootstrap.sh`), Python (`scripts/bpkg.py`, `scripts/build_recipe.py`, `scripts/build.py`), ECDSA P-256/SHA-256 index signatures, zstd payloads.

**Spec:** `docs/superpowers/plans/2026-10-22-dependency-roadmap.md` (Tasks 4–8), `docs/superpowers/plans/2026-11-23-task5-package-repo.md`, `docs/superpowers/plans/2026-11-24-task6-bpm-client.md` in `/root/BionicShell`.

## Global Constraints

- Base is frozen: GitHub `main` @ `5912591` = v0.12.3 (`versionCode=57`, `versionName=0.12.3`); local `e1c52da` (proto_dev isolation) is a fast-forward child, not yet pushed.
- Package stays `com.bionic.shell`; signing identity unchanged; installs update in place.
- Mainline versions stay on `0.12.x` (`0.12.4`/`58`, `0.12.5`/`59`, …). `0.13+` is reserved to `proto_dev/` prototypes and is never used on `main`.
- No proot, chroot, qemu, root, or bundled rootfs/Debian image in the APK. Catalog bytes download on demand; APK stays lean (~21–25 MB class).
- Every `.bpkg` must carry `license` + readable `license_file` in payload; every ELF `PT_LOAD` `p_align ≥ 16384`; static ELFs rejected unless recipe opts in.
- One phase at a time, in dependency order. A phase's device gate must pass before the next phase starts. No agent/Vane/llama-specific builds until the terminal layers below them pass.
- Publish flow: Gates 1–3 + secret scan (×2) → Gate 4 `APPROVE` → push/tag/release. Local `/tmp` clones are never authoritative; work happens in `/root/BionicShell`.

## Review Focus (most likely to bite; each pinned in its owning task)

1. Corrupt/tampered `.bpkg` or `index.json` is accepted — user expects hard rejection before any file lands in `$PREFIX` (Task 2).
2. Interrupted `bpm install` leaves half-copied files — user expects journal rollback to a clean prefix (Task 2).
3. Unsafe payload paths (`/abs`, `../`, backslash) escape `$PREFIX` — user expects rejection at build *and* install (Task 3).
4. Bionic-built binary is routed through the glibc/musl loader (or vice versa), or `bpm` rejects every non-bionic package outright (hardcoded `m_abi = "bionic"` today) — user expects ABI checked against the selected repo lane (Tasks 2, 6).
5. Fresh install has no usable tools offline — user expects bundled bootstrap to work with the network unplugged, remote repo only for additions (Task 5).

---

## File Structure

**Create (mainline):**
- `packages/git/recipe.sh`, `packages/openssh/recipe.sh`, `packages/ncurses/recipe.sh`, `packages/libevent/recipe.sh`, `packages/tmux/recipe.sh`, `packages/less/recipe.sh`, `packages/nano/recipe.sh` — one pinned recipe per package (metadata + `stage()`), following `packages/bash/recipe.sh` / `packages/curl/recipe.sh`.
- `scripts/publish_repo.py` — stages `repo/pool/…` + signed `stable/arm64-v8a/bionic/index.json{,.sig}` from built `.bpkg`s (thin wrapper over `bpkg.py index/sign/verify-repo`; no new format).
- `scripts/test_publish_repo.py` — host test: build smoke repo → publish → `verify-repo` passes; tampered index fails.

**Modify:**
- `scripts/bpm.sh` — ABI-aware install checks (replace hardcoded `m_abi = "bionic"` with the repo's configured ABI; keep bionic default). Tests: `scripts/test_bpm.py`.
- `scripts/test_bpm.py` — remove ephemeral `/tmp/opencode/bionic-repo` fixture; generate its signed test repo in `setUp` from `_smoke` + bootstrap-class fixtures.
- `scripts/bpkg.py` — only if a task proves a gap (expected: none for Phase 1; format v1 stands).
- `app/version.properties` — bump once per verified phase release (`0.12.4`/`58` first).
- `docs/PACKAGES.md` (new) — catalog table: package, version, ABI, deps, license, device-smoke command.

**Unchanged:** `app/src/main/java/com/bionic/shell/{RuntimePaths,RuntimeBootstrap,PackageRepository,PackageManifest}.java` and `app/src/main/jni/*` in Phase 1 (bionic-only catalog needs no routing changes). `proto_dev/` stays gitignored except its README.

---

### Task 0: Land the proto_dev isolation commit

**Files:**
- Modify: none (commit `e1c52da` already exists locally in `/root/BionicShell`)

**Interfaces:**
- Consumes: Gate 4 approval from human partner (required before any push, per guardrails).
- Produces: remote `main` at `e1c52da`; all later tasks branch from it.

- [ ] **Step 1: Re-present Gate 4** with recorded remote SHA `6055b07…`, local HEAD `e1c52da…`, remote-only 0 / local-only 1, force `no`. Wait for `APPROVE`.
- [ ] **Step 2: Push fast-forward** — `git push origin main`; verify with `ls-remote` (must equal `e1c52da…`).

Expected: `main` advances by exactly the `.gitignore` + `proto_dev/README.md` commit; artifacts remain ignored.

### Task 1: Make `bpm` host tests hermetic

**Files:**
- Modify: `scripts/test_bpm.py:13-16` (`SOURCE_REPO`/`PUBKEY` constants), `setUp`/`configure`
- Test: `scripts/test_bpm.py` (all existing tests must pass with no `/tmp/opencode/*` dependency)

**Interfaces:**
- Consumes: `scripts/bpkg.py` CLI (`build`, `index`, `sign`, `verify-repo`), `packages/_smoke/recipe.sh`.
- Produces: `BpmTest.setUp` generates a signed repo under the test temp dir; `configure(repo_url)` unchanged signature.

- [ ] **Step 1: Write the failing setup** — replace `SOURCE_REPO = Path("/tmp/opencode/bionic-repo")` with a `setUpClass` that builds `_smoke` (+ a stub `bash` entry) via `build_recipe.py`, indexes, and signs into `tempfile` space. Keep every existing assertion (`test_update_search_info_and_dependency_install`, `test_tampered_index_rejected`, `test_corrupt_cached_package_rejected`, `test_interrupted_install_recovery`, …).
- [ ] **Step 2: Run to verify failure mode** — `python3 scripts/test_bpm.py` → passes *without* `/tmp/opencode/bionic-repo` present (rename it away first to prove hermeticity).
- [ ] **Step 3: Minimal fix** — wire keygen (`bpkg.py keygen`) + `index --sign-key` into the fixture; no `bpm.sh` behavior change in this task.
- [ ] **Step 4: Run to verify pass** — `python3 scripts/test_bpm.py` → `OK` (all tests).
- [ ] **Step 5: Commit** — `test: make bpm host tests hermetic (generate signed repo in setUp)`.

Expected outcome: host tests reproduce anywhere; tamper/corrupt/rollback tests still prove rejection.

### Task 2: ABI-aware `bpm` install checks

**Files:**
- Modify: `scripts/bpm.sh` (`bip_install_one` manifest checks; `bip_repo_add` ABI field)
- Test: `scripts/test_bpm.py` (new `test_glibc_package_rejected_on_bionic_repo` + `test_glibc_package_installs_on_glibc_repo`)

**Interfaces:**
- Consumes: `~/.bpm/config.json` repo entries `{name,url,channel,arch,abi}` (existing schema), `bip_repo_abi()` (existing).
- Produces: `bpm install` accepts a package iff `manifest.abi == selected repo abi`; error text names both values. Bionic default behavior unchanged.

- [ ] **Step 1: Write failing tests** — build one `glibc` fixture `.bpkg` (via `bpkg.py build --abi glibc` over the smoke payload); assert bionic-repo install exits non-zero with the ABI mismatch message, and a glibc-configured repo accepts it (`already installed`/install OK path with host-side extraction stubs as in existing tests).
- [ ] **Step 2: Run to verify failure** — `python3 scripts/test_bpm.py BpmTest.test_glibc_package_rejected_on_bionic_repo` → FAIL (currently hardcoded `bionic` check rejects both or misreports).
- [ ] **Step 3: Implement** — in `bip_install_one`, replace `[ "$m_abi" = "bionic" ]` with comparison against `bip_repo_abi "$repo_name"`; thread `repo_name` through the existing `bip_install_one "$name" "$repo_name"` call (already parameterized). No manifest-format change.
- [ ] **Step 4: Run to verify pass** — full `test_bpm.py` green, including dependency-chain and rollback tests.
- [ ] **Step 5: Commit** — `feat(bpm): honor selected repo ABI on install`.

Expected outcome: multi-lane catalog is *installable* per-lane without weakening the bionic default; Phase 3 prebuilts unblocked.

### Task 3: Package recipes — git + openssh (seed catalog core)

**Files:**
- Create: `packages/git/recipe.sh`, `packages/openssh/recipe.sh`
- Test: `scripts/test_build_recipe.py` (add `test_git_recipe_builds_package`, `test_openssh_recipe_builds_package` following `test_smoke_recipe_builds_package`)

**Interfaces:**
- Consumes: `scripts/build_recipe.py` (metadata vars `PKG_NAME/VERSION/REVISION/ABI/LICENSE/LICENSE_FILE/MIN_API/MIN_GLIBC/INTERP/RPATH/NEEDED/DEPENDS/PROVIDES/CONFLICTS/SOURCE_URL/SOURCE_SHA256` + `stage()`), existing `openssl`/`zlib`/`ca-certificates` `.bpkg`s in `repo/pool` (extract via `tar --zstd` as `packages/curl/recipe.sh:extract_package` does).
- Produces: `repo/pool/git/git-<ver>-arm64-v8a-bionic.bpkg`, `repo/pool/openssh/openssh-<ver>-arm64-v8a-bionic.bpkg`; manifests with `depends` naming bootstrap packages only.

- [ ] **Step 1: Write failing recipe tests** — for each: `build_recipe.main([recipe, '--repo', tmp]) == 0`, then `bpkg.verify_package(path)`; assert `name`, `abi == 'bionic'`, `license_file in files`, exact `files` contains `bin/git` / `bin/ssh` respectively.
- [ ] **Step 2: Run to verify failure** — `python3 scripts/test_build_recipe.py` → FAIL (missing recipe).
- [ ] **Step 3: Implement recipes** (minimal, following `curl/recipe.sh`):
  - `git`: `PKG_DEPENDS="openssl zlib ca-certificates"`, `--with-curl` off initially (plain https clone via git's own transport is a follow-up verification, not a v1 promise), strip binary, ship `share/licenses/git/COPYING`.
  - `openssh`: `PKG_DEPENDS="openssl zlib"`, portable/openssh-portable tarball, `--with-ssl-dir` from extracted openssl root, strip, ship license file.
- [ ] **Step 4: Run to verify pass** — `test_build_recipe.py` green; `bpkg.py verify` OK on both artifacts; `readelf -lW` shows `p_align ≥ 0x4000` and `PT_INTERP` absent-or-bionic (enforced by `bpkg.py check_elf`).
- [ ] **Step 5: Commit** — `feat(packages): git + openssh bionic recipes`.

Expected outcome: two real catalog packages build reproducibly and pass format/ELF/license gates on the host.

### Task 4: Terminal utilities — ncurses/libevent, then tmux/less/nano

**Files:**
- Create: `packages/ncurses/recipe.sh`, `packages/libevent/recipe.sh`, `packages/tmux/recipe.sh`, `packages/less/recipe.sh`, `packages/nano/recipe.sh`
- Test: same pattern in `scripts/test_build_recipe.py` (one test per recipe)

**Interfaces:**
- Consumes: Task 3 recipes' extraction pattern; `PKG_DEPENDS` chains (`tmux → libevent ncurses`, `less/nano → ncurses`).
- Produces: five more verified `.bpkg`s; `tmux`/`less` smoke binaries in payloads.

- [ ] **Step 1–2: Failing tests first**, one recipe at a time (start with `ncurses`, the dependency root). Run `test_build_recipe.py` → FAIL per recipe.
- [ ] **Step 3: Implement in dependency order** — `ncurses` (terminfo + `libncursesw`), `libevent`, then `tmux`, `less`, `nano`. Each `stage()` mirrors `curl`: pinned `PKG_SOURCE_SHA256`, `sha256sum -c`, cross-configure `--host=aarch64-linux-android --prefix="$STAGE"`, strip, license file, no `share/man` bloat (strip docs like `curl` does).
- [ ] **Step 4: Verify per package** — recipe test green + `bpkg verify` OK before moving to the next.
- [ ] **Step 5: Commit per package** — `feat(packages): <name> bionic recipe` (reviewer can reject one without losing others).

Expected outcome: editor/pager/multiplexer layer exists as downloadable packages, not APK-bundled stubs.

### Task 5: Signed remote repo publishing (download-on-first-use)

**Files:**
- Create: `scripts/publish_repo.py`, `scripts/test_publish_repo.py`
- Modify: `docs/PACKAGES.md` (catalog table), `scripts/bpm.sh` help text only if a new flag is truly needed (expected: none — `repo add` exists)

**Interfaces:**
- Consumes: `bpkg.py index --repo <dir> --channel stable --arch arm64-v8a --abi bionic --sign-key <key>`, `bpkg.py verify-repo --pubkey <pub>`.
- Produces: `publish_repo.py --repo <built-repo> --out <stage-dir> --sign-key <key> --pubkey <pub>` → `<out>/pool/**`, `<out>/stable/arm64-v8a/bionic/index.json{,.sig}`; exit 0 only if `verify-repo` passes.

- [ ] **Step 1: Write failing test** — stage smoke+git fixtures → publish → assert `index.json` validates, signature verifies, tampering one payload byte makes `verify-repo` fail.
- [ ] **Step 2: Run to verify failure.**
- [ ] **Step 3: Implement** `publish_repo.py` as a thin orchestrator (copy pool, call `bpkg index`, call `verify-repo`); signing key stays outside the repo tree (env/arg only, never committed).
- [ ] **Step 4: Verify** — `test_publish_repo.py` green; plus host HTTP smoke: `python3 -m http.server` over the stage dir → `bpm update` (with `BPM_SHELL=sh` harness as in `test_bpm.py`) succeeds and `bpm search git` lists it.
- [ ] **Step 5: Commit** — `feat(repo): signed static repo publisher`.

Expected outcome: catalog is consumable over HTTPS via the existing `bpm repo add` flow; APK bootstrap remains the offline seed (Review Focus #5).

### Task 6: Device gate + v0.12.4 release

**Files:**
- Modify: `app/version.properties` (`57/0.12.3` → `58/0.12.4`) — *only in this task*
- Modify: `docs/PACKAGES.md` (final catalog rows + smoke commands)

**Interfaces:**
- Consumes: Tasks 1–5 artifacts; `scripts/build.py` (`test`/`check`/`release`), `RuntimeSelfTest`/`RegressionSelfTest` device matrices.
- Produces: signed APK + source zip in `/sdcard/Download/BionicShell/v0.12.4/`; catalog repo published per Task 5.

- [ ] **Step 1: Host gate** — `python3 scripts/build.py check` (java6 check + fetch_llama + bpm tests + JUnit) → all pass. `python3 scripts/test_bpkg.py scripts/test_build_recipe.py scripts/test_publish_repo.py` → OK.
- [ ] **Step 2: Bump + build** — set `58/0.12.4`; `python3 scripts/build.py release` → APK + source published to Downloads; `sha256sum -c` OK.
- [ ] **Step 3: Device gate (install over v0.12.3, same package)** — Settings → Runtime check: every line `OK …`, ends `RESULT=0`; `regression-test` → `RESULT=0`; then shell smokes: `bpm doctor`, `bpm update` (remote repo), `bpm install git`, `git --version`, `tmux -V`, `less --version`, `nano --version`, `ssh -V`. Record exact outputs in AppLog/commit message.
- [ ] **Step 4: Commit + Gate 4** — one release commit; present Gate 4 (fetch/lease, both scans clean, test tails) and wait for `APPROVE` before push/tag/release.

Expected outcome: v0.12.4 is a *terminal*, not a demo — full seed catalog installable/upgradable/removable from the signed repo, all prior matrices still green.

---

## Later phases (separate plans, started only after the gate above)

- **Phase 2 — Runtimes:** `nodejs` (`--abi` parameterized via Task 2; verify `node -e`), then `python3` (bionic + glibc wheel lanes), then `clang/make/cmake`. Gate: `pip install` smoke + compile-and-run C.
- **Phase 3 — Prebuilt agents:** OpenCode `linux-arm64-musl` via musl loader, Grok `linux-arm64` (glibc ≥2.28) via patched glibc loader. Gate: `--version` + trivial task against local llama.cpp. Requires ABI-generalized `bpm` (Task 2) — already sequenced.
- **Phase 4 — Device bridge:** `shim` capabilities as `$PREFIX/bin` commands (clipboard/notify/battery/storage/TTS), permission-matrix gated. Gate: each capability + denied-permission error path.
- **Phase 5 — Optional views (off by default):** download-on-first-use Alpine musl view behind `bpm` only if catalog pace demands it. Never bundled into the APK.
