# Loader Restoration (v0.12.9 shim regression) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. **User override (2026-12-15): no subagents, ever — execute inline with superpowers:executing-plans.**

**Goal:** Restore the glibc/musl loader route broken by the v0.12.9 `LD_PRELOAD` shim, fix the musl preload build, gate ELF ABI/PIE at packaging time, rebuild the two misbuilt prefix binaries, and make the on-device diagnostic report honest exit codes — without changing any loader routing that already works.

**Architecture:** The loaders themselves (`launcher.c`, `resolvefix.c`, fixtures, bundled `ld-linux`/`ld-musl`, runtime assets) are untouched since v0.12.3 (`5912591`) and proven working at v0.12.4 (`dd3d987`, `RESULT=0` in cabinet `v12_4-observations.txt`). v0.12.9 (`3dbdef5`) added ambient `LD_PRELOAD=libbexec.so` (bionic) to all shell/test children (`RuntimePaths.java:106`); `launcher.c:108 execv(loader…)` inherits it, poisoning glibc/musl loads. Fix = per-ABI preload hygiene at that one `execv` boundary, reusing the wrapper pattern already proven on-device (`RuntimeBootstrap.java:923,933`). Everything else is build/packaging/diagnostic hygiene around that unchanged core.

**Tech Stack:** C (`launcher.c`, `bexec.c`), Java (Android, no-Gradle `scripts/build.py`), Python (`scripts/build_native.py`, `scripts/bpkg.py`, `scripts/generate_prefix.py`, unittest suites).

**Spec:** This plan's investigation record (Latchkey logs + git archaeology, 2026-12-15): device `0.12.15 (71)` logs at `/sdcard/Download/BionicShell_File_Cabinet/Logs/` (`runtime-test.txt`, `full-diagnostic.txt`, `regression-test.txt`, probes in `system.log`); working baseline v0.12.4 `dd3d987`; break commits `df5b818` (fixed by `1471ebe`) and `3dbdef5` (open). No separate spec doc exists; this header + Global Constraints are the contract.

## Global Constraints

- NO new mechanisms. Do not add launcher wrappers, new preload libraries, or env redesigns. Restore v0.12.4 behavior around the v0.12.9 shim.
- Do NOT modify: `app/src/main/jni/resolvefix.c`, `app/src/main/jni/runtime/*.c`, `third_party/runtime/**`, `app/src/main/assets/runtime/**`, `--library-path` construction in `launcher.c:303-305`, `bexec.c` dispatch/`blocked()` semantics.
- Keep the bionic shim: `RuntimePaths.java:106-108` (`LD_PRELOAD=…/libbexec.so`, `BIONICSHELL_EXEC_SHIM=1`, `BIONICSHELL_ABI=bionic`) stays. The terminal depends on it (probe-verified, system.log 14:34).
- Keep `1471ebe`'s unconditional runtime-tree copy (`RuntimeBootstrap.java:72-77`: copy `runtime/glibc|musl` whenever the libc file is missing). The staging-marker flaw (`RuntimeBootstrap.java:215` writes `.runtime-version` before `renameTo`) is harmless *only because* of this bypass — do not remove either side without the other.
- Versioning: one bump per verified fix commit (`versionCode` +1, `versionName` next `0.12.x`), following `3dbdef5`/`cda978b` convention. From `71/0.12.15`: Task 1 → `72/0.12.16`, Task 2 → `73/0.12.17`, Task 3 (gate+rebuild, needs `RUNTIME_VERSION` bump, see Task 3) → `74/0.12.18`, Task 4 → `75/0.12.19`, Task 5 → `76/0.12.20`. `RUNTIME_VERSION` (`RuntimeBootstrap.java:21`, currently 20) bumps **only** in Task 3 (forces prefix re-extract with rebuilt `ed`/`gawk`): 20 → 21.
- Host test gate (every task): `python3 scripts/build.py test` — runs `test_check_java6`, `test_fetch_llama`, `test_bpm`, `test_bpkg`, `test_build_recipe`, `test_publish_repo`, `test_generate_prefix` + Java tests (`build.py:399-411`). Expect exit 0.
- Native rebuild (Tasks 1–2): `python3 scripts/build_native.py` (requires NDK sysroot + `gcc`/`aarch64-linux-gnu-gcc` + `musl-gcc`; all present on the build host). `--clean` deletes the 16 known `jniLibs` artifacts (`build_native.py:144-156`).
- Device verification (Tasks 1,3,4,5): install built APK over `com.bionic.shell`, then in-app **Runtime check** → expect `RESULT=0`; **Full diagnostic** → expect `RESULT=0`. Evidence = `runtime-test.txt` + `full-diagnostic.txt` under `/sdcard/Download/BionicShell_File_Cabinet/Logs/` (fetchable via Latchkey `get`).
- Each task = one commit (`fix(<area>): <summary>; v0.12.x (NN)` style, matching `3dbdef5`/`2635323`).

## Review Focus

Spec-silent inputs most likely to bite, each pinned by a test in its owning task:

1. **`LD_PRELOAD` already correct for the mode** (user/wrapper pre-set `libbexec-glibc.so`): launcher must not clobber to a wrong value — Task 1 test asserts exact per-mode value set.
2. **Loader exec failure logging** (loader missing/unexecutable): error path must still print `launcher: cannot exec %s` and return 127 — Task 1 regression check.
3. **Musl preload tolerated-but-wrong today**: after Task 2 rebuild, `exec-musl` must still pass AND `NEEDED` must be musl (`libc.so`, not `libc.so.6`) — Tasks 1+2 device checks.
4. **Static/PIE edge in ELF gate**: shared libs (`.so`) and scripts must not be rejected by the new interp/PIE checks; static test fixtures use `--allow-static` — Task 3 unit tests cover `.so` + static-allowed paths.
5. **Diagnostic false-green**: new exit-code reporting must not turn a real crash (e.g. 139) into a pass to make `RESULT=0` — Task 4 asserts crash codes still FAIL, with code shown.

---

### Task 1: Per-ABI `LD_PRELOAD` hygiene in `launcher.c exec_loader`

**Files:**
- Modify: `app/src/main/jni/launcher.c:49-57` (`set_common_environment`), `app/src/main/jni/launcher.c:92-112` (`exec_loader`), `app/src/main/jni/launcher.c:300-316` (mode dispatch)
- Modify: `app/version.properties` (71/0.12.15 → 72/0.12.16)
- Test: host loader reproduction (below) + device `runtime-test`

**Interfaces:**
- Consumes: `NATIVE_DIR` (static, derived from `/proc/self/exe` in `main`, `launcher.c:265-279`); mode strings `"glibc"`/`"musl"` from `argv[1]`; existing per-ABI preload filenames `libbexec-glibc.so`/`libbexec-musl.so` in `nativeLibraryDir` (same names wrappers use, `RuntimeBootstrap.java:923,933`).
- Produces: `static int exec_loader(const char *loader, const char *library_path, const char *target, int argc, char **argv)` — unchanged signature; new behavior: before `execv(loader, args)`, `LD_PRELOAD` in the process env equals exactly `<NATIVE_DIR>/libbexec-glibc.so` (glibc mode) or `<NATIVE_DIR>/libbexec-musl.so` (musl mode). Bionic mode (`exec_bionic`, `launcher.c:59-90`) untouched.

- [ ] **Step 1: Write the failing reproduction (host)**

```bash
mkdir -p /tmp/opencode/loader-repro
cat > /tmp/opencode/loader-repro/pre.c <<'EOF'
extern int dummy_hook(void); int use_hook(void){return dummy_hook();}
EOF
cat > /tmp/opencode/loader-repro/absent.c <<'EOF'
int dummy_hook(void){return 0;}
EOF
cat > /tmp/opencode/loader-repro/hello.c <<'EOF'
#include <stdio.h>
int main(void){printf("hello fixture\n"); return 0;}
EOF
gcc -O2 -o /tmp/opencode/loader-repro/hello /tmp/opencode/loader-repro/hello.c
gcc -O2 -fPIC -shared -Wl,-soname,libabsent.so.9 -o /tmp/opencode/loader-repro/libabsent.so.9 /tmp/opencode/loader-repro/absent.c
gcc -O2 -fPIC -shared -Wl,-soname,libprebad.so -o /tmp/opencode/loader-repro/libprebad.so /tmp/opencode/loader-repro/pre.c -L/tmp/opencode/loader-repro -l:libabsent.so.9
env -u LD_LIBRARY_PATH LD_PRELOAD=/tmp/opencode/loader-repro/libprebad.so /tmp/opencode/loader-repro/hello; echo "exit=$?"
```

Expected (mechanism proof, already observed): `error while loading shared libraries: libabsent.so.9: cannot open shared object file`, exit 127, no `hello fixture` — the host analogue of device `libc.so: cannot open` (preload dep, not fixture dep).

- [ ] **Step 2: Confirm on-device failure is the current baseline**

Device `runtime-test.txt` (already captured): `FAIL glibc … libc.so: cannot open`, `FAIL musl … Error relocating …libbexec.so`, `RESULT=1`; `OK exec-glibc/exec-musl`. No new device run needed before editing.

- [ ] **Step 3: Implement in `launcher.c`**

In `set_common_environment(const char *abi)` (`launcher.c:49`), after the existing `setenv` calls, set the preload for the two loader modes (leave `bionic` unchanged — it must keep the ambient shim):

```c
if (strcmp(abi, "glibc") == 0) {
    char preload[PATH_MAX];
    snprintf(preload, sizeof(preload), "%s/libbexec-glibc.so", NATIVE_DIR);
    setenv("LD_PRELOAD", preload, 1);
    setenv("GLIBC_TUNABLES", "glibc.pthread.rseq=0", 1);   // existing line, keep
}
if (strcmp(abi, "musl") == 0) {
    char preload[PATH_MAX];
    snprintf(preload, sizeof(preload), "%s/libbexec-musl.so", NATIVE_DIR);
    setenv("LD_PRELOAD", preload, 1);
}
```

Nothing else in `launcher.c` changes: `exec_loader` signature, `--library-path` strings (`launcher.c:304-305,312-313`), and error return 127 stay.

- [ ] **Step 4: Rebuild native + host gate**

Run: `python3 scripts/build_native.py && python3 scripts/build.py test`
Expected: native build succeeds (all 16 artifacts logged); host gate exit 0.

- [ ] **Step 5: Device verification**

Run: `python3 scripts/build.py release`, install APK, run in-app Runtime check.
Expected: `runtime-test.txt` shows `OK glibc`, `OK musl`, all six `OK …-glibc` matrix lines, `RESULT=0`; `exec-glibc/exec-musl/dns-*` still OK; `bionic` still OK. (Regression: loader-missing path still prints `launcher: cannot exec`, exit 127 — Review Focus #2; verify by pointing `glibc` mode at a bogus target in a scratch shell if needed.)

- [ ] **Step 6: Commit**

```bash
git add app/src/main/jni/launcher.c app/src/main/jniLibs app/version.properties
git commit -m "fix(launcher): per-ABI LD_PRELOAD for glibc/musl loader exec; v0.12.16 (72)"
```

(If `jniLibs` is gitignored in this checkout — it is, `.gitignore:16` — stage only `launcher.c` + `version.properties`; rebuilt `jniLibs` are build inputs, not sources. Check `git check-ignore` first and follow the repo's existing practice from `3dbdef5`.)

### Task 2: Build `libbexec-musl.so` with `musl-gcc`

**Files:**
- Modify: `scripts/build_native.py:311-312`
- Modify: `app/version.properties` (72/0.12.16 → 73/0.12.17)
- Test: `readelf -d` assertion (below) + device `exec-musl`

**Interfaces:**
- Consumes: `musl_cc = shutil.which("musl-gcc")` (`build_native.py:130-134`, already required); `host_shared(cc, name, source, define, extra=())` (`build_native.py:283-291`).
- Produces: `libbexec-musl.so` in `app/src/main/jniLibs/arm64-v8a/` with `NEEDED libc.so` (musl), same SONAME/entry points as today. No symbol/API change.

- [ ] **Step 1: Write the failing check**

```bash
readelf -d app/src/main/jniLibs/arm64-v8a/libbexec-musl.so | grep NEEDED
```

Expected (current): `Shared library: [libc.so.6]` (glibc) — identical size (67,336 B) to `libbexec-glibc.so`. FAIL for musl.

- [ ] **Step 2: Implement (one word)**

`build_native.py:311`: change `host_shared(gcc, "libbexec-musl.so", …)` → `host_shared(musl_cc, "libbexec-musl.so", …)`. Keep define `BIONICSHELL_MUSL` (unused by `bexec.c` today; do not add `#ifdef` logic — YAGNI).

- [ ] **Step 3: Rebuild + verify**

Run: `python3 scripts/build_native.py clean…` — actually: `python3 scripts/build_native.py` (or `--clean` first to force), then Step 1 command again.
Expected: `NEEDED libc.so`; `readelf -d libbexec-glibc.so` still `libc.so.6` (unchanged); `python3 scripts/build.py test` exit 0.

- [ ] **Step 4: Device verification**

Run: `python3 scripts/build.py release`, install, Runtime check.
Expected: `OK exec-musl`, `OK musl`, `OK dns-musl` (Review Focus #3); no `Error relocating …libbexec` lines.

- [ ] **Step 5: Commit**

```bash
git add scripts/build_native.py app/version.properties
git commit -m "fix(native): build libbexec-musl with musl-gcc; v0.12.17 (73)"
```

### Task 3: ELF gate (interp value + PIE) and `ed`/`gawk` rebuild

**Files:**
- Modify: `scripts/bpkg.py:213-230` (`elf_header`, `check_elf`)
- Modify: `scripts/generate_prefix.py:67` (re-enable ELF checks)
- Test: `scripts/test_bpkg.py` (extend `fake_elf` harness, lines 198-208)
- Rebuild via: `scripts/build_recipe.py` (`packages/ed/recipe.sh`, `packages/gawk/recipe.sh` → pool `.bpkg`s), then `python3 scripts/build.py prefix`
- Modify: `app/src/main/java/com/bionic/shell/RuntimeBootstrap.java:21` (`RUNTIME_VERSION` 20 → 21), `app/version.properties` (73/0.12.17 → 74/0.12.18)

**Interfaces:**
- Consumes: manifest fields `abi` (`bionic|glibc|musl`), `interp` (`bpkg.py:417-418`: `/system/bin/linker64` iff bionic, else `""`), `needed`; `elf_header(path) -> (aligns, has_interp)` extended to also return `interp` string and `e_type`.
- Produces: `elf_header(path) -> (aligns, has_interp, interp, e_type)`; `check_elf(root, files, allow_static, abi, expected_interp)` — new checks: (a) executable non-shared ELF with `abi=bionic` must have `interp == "/system/bin/linker64"`, else `fail("<rel>: interp <got> != <want> for abi bionic")`; (b) executable non-shared ELF must have `e_type == ET_DYN`, else `fail("<rel>: ET_EXEC rejected (must be PIE)")`. Non-bionic ABIs: interp check skipped (loader-supplied), PIE check still applies. `generate_prefix.load_pool` calls `verify_package(..., check_elf_files=True)` (drop `False`).

- [ ] **Step 1: Write failing tests in `test_bpkg.py`**

Extend `fake_elf(align, with_interp, interp=b"", e_type=3)` to emit a real `PT_INTERP` segment (append interp string + NUL after the 56-byte phdr; set `e_phnum=2`, second phdr `p_type=3`, `p_offset`/`p_filesz` covering it). Add tests:
- `test_check_elf_rejects_glibc_interp_for_bionic`: interp `/lib/ld-linux-aarch64.so.1`, abi `bionic` → `SystemExit` mentioning `interp`.
- `test_check_elf_rejects_et_exec`: `e_type=2` (EXEC), interp `/system/bin/linker64` → `SystemExit` mentioning `ET_EXEC`/`PIE`.
- `test_check_elf_accepts_bionic_pie`: interp `/system/bin/linker64`, `e_type=3` → passes.
- `test_check_elf_skips_shared_and_scripts`: `.so` name with glibc interp → passes (Review Focus #4); existing static-with-`allow_static` tests unchanged.

- [ ] **Step 2: Run to verify FAIL**

Run: `python3 scripts/test_bpkg.py`
Expected: new tests FAIL (no interp-value/PIE rejection exists today).

- [ ] **Step 3: Implement in `bpkg.py`**

Extend `elf_header` to read the `PT_INTERP` bytes (`p_offset`, `p_filesz` at phdr bytes 8:16/32:40 for Elf64) and `e_type` (`data[16:18]`); return 4-tuple. Extend `check_elf` signature + two checks above. Update all callers (`bpkg.py:344-345`, `415-416`, `generate_prefix.py:67` via `verify_package` — pass `manifest["abi"]`/`manifest["interp"]` through `verify_package`). Keep the existing align + static-reject behavior byte-for-byte.

- [ ] **Step 4: Run to verify PASS + gate against current prefix**

Run: `python3 scripts/test_bpkg.py && python3 scripts/build.py test`
Expected: all pass. Then negative control: extract current `prefix.zip` `bin/ed`/`bin/gawk` to a temp tree with a fake manifest and run `check_elf` — expect rejection for both (proves the gate catches the shipped bugs).

- [ ] **Step 5: Rebuild `ed`/`gawk`, regenerate prefix**

```bash
python3 scripts/build_recipe.py packages/ed/recipe.sh --repo build/prefix-pool
python3 scripts/build_recipe.py packages/gawk/recipe.sh --repo build/prefix-pool
python3 scripts/build.py prefix
```

First inspect the two recipes for the provenance bug (missing NDK `CC` propagation — `build_recipe.py:91-101` sets env `CC`; `ed` recipe runs `./configure --host=aarch64-linux-android` relying on env `CC`, `gawk` recipe adds a staging-link workaround suggesting a host-gcc build). Fix only the compiler selection so output is `ET_DYN` + `linker64` interp; no other recipe changes. Verify with `readelf -h/-l` on rebuilt `bin/ed`, `bin/gawk` from the new `prefix.zip`: `DYN`, interp `/system/bin/linker64`. (Note: recipes strip with `$STRIP`; keep that.)

- [ ] **Step 6: Bump + device verification**

Bump `RUNTIME_VERSION` 20→21 and `73/0.12.17`→`74/0.12.18`. Build `release`, install (prefix re-extracts), Runtime check + Full diagnostic.
Expected: `RESULT=0` both; `app-ed`/`app-gawk` pass (Task 4 smoke fix may still be pending — if `app-gawk` still reports `unexpected`, that is H6 evidence for Task 4, not a Task 3 failure; record exit/output).

- [ ] **Step 7: Commit**

```bash
git add scripts/bpkg.py scripts/generate_prefix.py scripts/test_bpkg.py packages/ed/recipe.sh packages/gawk/recipe.sh app/src/main/java/com/bionic/shell/RuntimeBootstrap.java app/version.properties app/src/main/assets/bootstrap/prefix.zip app/src/main/assets/bootstrap/prefix.zip.sha256
git commit -m "fix(bpkg): gate ELF interp/PIE by ABI; rebuild ed/gawk; v0.12.18 (74)"
```

(If `prefix.zip` is gitignored/regenerated at build time per `1d44c61`, follow that practice and stage only sources + `prefix.zip.sha256` if tracked; check `git check-ignore`.)

### Task 4: Honest diagnostic smokes + exit-code reporting

**Files:**
- Modify: `app/src/main/java/com/bionic/shell/FullDiagnostic.java:199-221` (`VERSION_COMMANDS`), `:254-264` (acceptance), `:388-396` (`firstLine`)
- Modify: `app/version.properties` (74/0.12.18 → 75/0.12.19)
- Test: device Full diagnostic (host has no PTY harness — `FullDiagnostic` is Android-only; host gate is compile check)

**Interfaces:**
- Consumes: `runPtyCommand(TerminalSession, String, String, long) -> String` (`FullDiagnostic.java:341-372`, unchanged); marker format `DIAG_<NAME>_DONE=$?` (unchanged).
- Produces: `VERSION_COMMANDS` entries `{"bpm", "bpm version"}` (was `bpm --version`) and `{"dash", "dash -c 'echo dash-ok'"}` (was `dash --version`); acceptance block reports the actual trailing code: fail detail becomes `exit <n>: <firstLine>` for any `n != 0`, pass only on `0`. Public behavior otherwise identical (same markers, same `RESULT` semantics).

- [ ] **Step 1: Confirm current smokes cannot pass (already proven)**

`bpm --version` → `bpm.sh:661 *) bip_help; exit 2`; `dash --version` → exit 2 (`Illegal option --`). Harness accepts only `=0`/`=127` (`FullDiagnostic.java:254`). No code change needed to “reproduce” — cite device log `app-bpm`/`app-dash` FAIL lines.

- [ ] **Step 2: Implement**

In `VERSION_COMMANDS`: replace the two command strings above (names unchanged — markers `DIAG_BPM_DONE`, `DIAG_DASH_DONE` unchanged). In the acceptance block (`:254-264`): parse trailing `=<digits>` from the marker line in `out`; if `0` → pass as today; else → `fail(..., "exit " + code + ": " + firstLine(out))` for *any* code (127, 2, 139, …). Keep `firstLine` (≤120 chars, `:388-396`). Do not touch `runPtyCommand` polling or snapshot logic in this task (H6 delta-miss stays a Task 5 observation, not a rewrite).

- [ ] **Step 3: Host gate**

Run: `python3 scripts/build.py test`
Expected: exit 0 (Java compiles; `test_check_java6` passes — keep Java 6/8-compatible syntax per `check_java6.py`).

- [ ] **Step 4: Device verification**

Run: `python3 scripts/build.py release`, install, Full diagnostic.
Expected: `OK app-bpm`, `OK app-dash`; `app-diffutils`/`app-gawk` either pass or fail with a *numeric* exit (`exit 139: …` / `exit 2: …`) — never bare `unexpected:` (Review Focus #5). Record the numeric code for the H6 follow-up; a crash code still FAILs the gate (`RESULT=1`) — that is correct, not a regression.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/bionic/shell/FullDiagnostic.java app/version.properties
git commit -m "fix(diag): valid bpm/dash smokes; report real exit codes; v0.12.19 (75)"
```

### Task 5: `shim.log` evidence + `zstd` repair noise (small, last)

**Files:**
- Modify: `app/src/main/java/com/bionic/shell/RuntimeBootstrap.java:633-658` (`repairExecBits`), `:887-897` (zstd symlink catch)
- Modify: `app/src/main/java/com/bionic/shell/RuntimePaths.java:109` (`BIONICSHELL_SHIM_LOG` target — only if Step 1 proves the path wrong)
- Modify: `app/version.properties` (75/0.12.19 → 76/0.12.20)
- Test: device startup `system.log` + shim journal presence

**Interfaces:**
- Consumes: `Os.stat`/`Os.lstat` (`android.system.Os`), `isSymbolicLink(File)` / `symlinkTarget(File)` helpers (existing, `RuntimeBootstrap.java`), `BIONICSHELL_SHIM_LOG` journal in `bexec.c:29-46` (unchanged C).
- Produces: `repairExecBits` skips symlinks via `Os.lstat` (no `ENOENT` for `bin/{unzstd,zstd,zstdmt,zstdcat}` chains to `nativeDir/libzstd.so`); zstd symlink failure no longer swallowed — logged via `AppLog.appendLine(AppLog.SYSTEM, "prefix: zstd symlink failed: " + e)` instead of empty catch.

- [ ] **Step 1: Diagnose shim.log absence (read-only first)**

On device: check whether `shim.log` exists under app-private `files/logs/` vs cabinet `Logs/`; check `BIONICSHELL_SHIM_LOG` value in a PTY (`echo $BIONICSHELL_SHIM_LOG`). Outcomes: (a) file in private dir → `RuntimePaths.logs()` fell back (shared storage unavailable at shell spawn) — no code change, document; (b) file nowhere → `open()` in `bexec.c:34` fails (path/SELinux) — fix = point `BIONICSHELL_SHIM_LOG` at `RuntimePaths.tmp()` or logs dir verified writable, one-line change in `RuntimePaths.java:109`; (c) entries present but cabinet copy missed → no action. Pick exactly the branch the evidence shows; do not change `bexec.c`.

- [ ] **Step 2: Implement repair fix**

In `repairExecBits`: if `isSymbolicLink(entry)`, use `Os.lstat` for the mode test (or `continue` — symlink targets in `nativeLibraryDir`/`libexec` don't need chmod). Replace empty `catch (ErrnoException ignored)` in the zstd block (`:894-896`) with the `AppLog` line above.

- [ ] **Step 3: Verify**

Run: `python3 scripts/build.py test` (exit 0); `python3 scripts/build.py release`, install, cold start.
Expected: `system.log` startup has zero `chmod repair skipped …zstd…` lines; `zstd --version` still passes in Full diagnostic; `shim.log` present at the Step-1-determined location with `route=elf …` lines after a terminal session (journal functional).

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/bionic/shell/RuntimeBootstrap.java app/src/main/java/com/bionic/shell/RuntimePaths.java app/version.properties
git commit -m "fix(prefix): lstat symlink repair; surface zstd link errors; v0.12.20 (76)"
```

(Stage `RuntimePaths.java` only if Step 1 branch (b) applies.)

---

## Self-review notes (coverage / consistency / proportion)

- **Spec coverage:** H1→Task 1, H2→Task 2, H3+H4→Task 3, H5→Task 4, zstd noise + missing `shim.log`→Task 5. Open item by design: H6 (`diff` crash-vs-hang) — Task 3 Step 6 + Task 4 Step 4 produce the numeric-exit evidence; no fix task is invented for it (collect evidence first, per systematic-debugging Phase 1).
- **Review Focus:** #1→Task 1 Step 5, #2→Task 1 Step 5, #3→Task 2 Step 4, #4→Task 3 Step 1, #5→Task 4 Step 4. All five pinned.
- **Interfaces:** `exec_loader` signature unchanged (Task 1); `elf_header` 4-tuple + `check_elf(…, abi, expected_interp)` names consistent across Tasks 3 steps; version chain 71→76 continuous; `RUNTIME_VERSION` bump isolated to Task 3.
- **Proportion:** plan ≈ implementation size (one `setenv` block, one word, one checker extension, two smoke strings, one repair tweak). No transcripts: C/Java bodies given only where the exact lines are the decision (Task 1 env block, Task 5 log line).
- **Risks:** (a) Task 3 recipe provenance — if rebuilt `ed` still comes out glibc, the bug is in `build_recipe.py` env propagation (`:186 env["CC"]`), not the recipe; fix there, still one variable. (b) `prefix.zip` may be regenerated by `build.py prefix` from pool — stale pool `.bpkg` for `ed`/`gawk` must be deleted/rebuilt or `build_prefix()` reuses it (`build.py:332-336` skips existing). Delete `build/prefix-pool/pool/{ed,gawk}` before Step 5 if present.
