# BionicShell glibc Implementation Research

Evidence review: Third 10×10 deep-research cycle — glibc on Android without proot

Date: 2026-10-31
Status: evidence report; source patch implemented in v0.10.2; no SM-S166V device test
Version baseline: v0.10.1
Implementation: v0.10.2

---

## Abstract

This report reviews whether glibc can be used as a first-class runtime in BionicShell on Android without proot. The prior cycle established that stock glibc dies with SIGSYS on Android app seccomp because glibc calls `set_robust_list` during loader startup and `rseq` registration, both trapped by the app seccomp allowlist. This third 10×10 cycle examines glibc startup order, per-thread/fork `set_robust_list` behavior, source-level patching, seccomp SIGSYS shims, runtime packaging, DNS/NSS integration, child-exec routing, 16 KB page-size handling, existing glibc-on-Android precedents, diagnostics, and licensing. All 100 reference URLs were verified to return HTTP 200. The recommended path is a source-patched glibc 2.36 runtime built with reproducible toolchains, packaged under `$PREFIX/glibc`, invoked via an explicit loader wrapper with `--library-path`, guarded by `GLIBC_TUNABLES=glibc.pthread.rseq=0`, verified with a 10-test device matrix. Device testing remains pending.

## 1 Introduction

BionicShell targets Android 16 (API 36) and already supports bionic and musl runtimes through native-library dir executables. The v0.10.0-B device tests showed stock glibc fails all three glibc checks with `Bad system call` (SIGSYS). The known blocker is Android app seccomp blocking `set_robust_list` and `rseq` at glibc startup before any `LD_PRELOAD` constructor can run. targetSdk 28 removes W^X restrictions but does not change seccomp. This cycle assesses implementation options.

## 2 Method

Ten research questions, ten citations per question (10×10 = 100 entries). Sources graded A (official/Android/generic docs), B (upstream project repo), C (community field report/patch). All URLs verified sequentially with `curl -L` returning HTTP 200. Verification recorded in `CITATION_VERIFICATION_GLIBC.txt`.

## 3 Android execution environment

App processes run under untrusted_app SELinux and seccomp. The final app seccomp allowlist is `SYSCALLS.TXT - SECCOMP_BLOCKLIST + SECCOMP_ALLOWLIST`, applied to zygote-spawned processes. `set_robust_list` and `rseq` are absent from the combined app allowlist on the audited Android 16 source. `clone3`, `statx`, `futex`, `membarrier` are present in common/allowlist. targetSdk 28 removes W^X exec restrictions but does not remove seccomp; stock glibc still traps on SIGSYS.

## 4 Glibc startup anatomy

- `_dl_start` in `elf/rtld.c` calls `__tls_init_tp` early, before preload constructor execution (Q3-2).
- `__tls_init_tp` calls `set_tid_address`, `set_robust_list`, and `rseq_register_current_thread` (Q3-1, Q3-4).
- On generic Linux/aarch64 `kernel-features.h` defines `__ASSUME_SET_ROBUST_LIST`, so per-thread `set_robust_list` in `pthread_create` is unconditional (Q3-10).
- `pthread_create` blocks all signals around thread creation; start_thread runs `rseq`/`set_robust_list` before restoring the signal mask, so a SIGSYS handler cannot reliably handle those traps (Q3-3).
- `_Fork` unconditionally calls `set_robust_list` for the child after fork, another trap site (Q3-5).

Therefore an `LD_PRELOAD` SIGSYS shim arrives too late for the initial loader call and cannot handle the signal-blocked thread creation window alone.

## 5 Fix design space

| Option | Coverage | Risk | Maintainability |
|---|---|---|---|
| Stock glibc | None | High | Low |
| Binary NOP patch (v0.10.1) | Loader + two libc sites | Offset-dependent; version-specific | Medium |
| Source-patched glibc 2.36 | All three sites + rseq off | Requires rebuild cycle; LGPL source release | High |
| Early SIGSYS shim | Unknown syscalls | Not async-signal-safe; blocked signals in thread/fork paths | Low |

Recommended: source-patched glibc with `#ifndef BIONICSHELL_ANDROID` guards around `set_robust_list` and `do_rseq=false`, plus removal of `_Fork` set_robust_list. Binary patch retained as lab fallback only.

## 6 Build and packaging

Build glibc 2.36 with `aarch64-linux-gnu-gcc`, `--enable-kernel=4.14`, `--disable-werror`, and `-Wl,-z,max-page-size=16384` for 16 KB support. Package `ld-linux-aarch64.so.1`, `libc.so.6`, `libm.so.6`, `libpthread.so.0`, NSS modules under `$PREFIX/glibc/lib`. Use explicit loader wrapper `--library-path`; do not rely on `LD_LIBRARY_PATH` for glibc-exec mixed with bionic. Verify `readelf -lW` reports p_align `0x4000` or `0x10000` for all LOAD segments.

## 7 DNS and NSS

glibc reads `/etc/resolv.conf` hard-coded paths. The runtime shim `libresolvefix-glibc.so` forwards `getaddrinfo` to a bionic-based subprocess (launcher resolve mode), avoiding direct `/etc/resolv.conf` rewrites. Glibc NSS modules require `--library-path` placement; private DNS/DoT remains unsupported pending a helper proxy.

## 8 Child-exec routing

`libbexec-glibc.so` interposes `execve`, `execv`, `execvpe`, `posix_spawn`, `posix_spawnp` and strips its own `LD_PRELOAD` before exec'ing a different ABI. glibc internal `spawni.c` may bypass public interposition; static binaries remain out of scope.

## 9 Verification test matrix

1. glibc hello
2. glibc pthread create/join
3. glibc fork + child thread
4. glibc dlopen
5. glibc getaddrinfo DNS
6. glibc child exec across ABIs
7. glibc system()/shbang
8. 16 KB ELF alignment
9. 100-thread stress
10. SIGSYS exit-code capture

## 10 Licensing and compliance

glibc is LGPL-2.1-or-later. A redistributed patched glibc runtime must ship build scripts, patch set, and object files sufficient for relinking, consistent with LGPL obligations (Q10-10).

## Conclusion

A source-patched glibc 2.36 runtime with explicit loader invocation is feasible but unproven on device. The next build should be validated with the 10-test matrix before shipping.

## References

Verified corpus (all 100 entries returned HTTP 200 on 2026-10-31):

Q1-1. Android Developers. (n.d.). Android 10 behavior changes: Removed execute permission. https://developer.android.com/about/versions/10/behavior-changes-10

Q1-2. Android Developers. (n.d.). Application manifest: android:extractNativeLibs. https://developer.android.com/guide/topics/manifest/application-element#extractNativeLibs

Q1-3. Android Developers. (n.d.). ApplicationInfo: nativeLibraryDir. https://developer.android.com/reference/android/content/pm/ApplicationInfo#nativeLibraryDir

Q1-4. Android Open Source Project. (n.d.). SELinux policy: untrusted_app_all.te. https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/main/private/untrusted_app_all.te?format=TEXT

Q1-5. Android Open Source Project. (n.d.). SECCOMP_BLOCKLIST_APP.TXT. https://android.googlesource.com/platform/bionic/+/HEAD/libc/SECCOMP_BLOCKLIST_APP.TXT

Q1-6. Android Open Source Project. (n.d.). SECCOMP_ALLOWLIST_APP.TXT. https://android.googlesource.com/platform/bionic/+/HEAD/libc/SECCOMP_ALLOWLIST_APP.TXT

Q1-7. Android Open Source Project. (n.d.). SECCOMP_ALLOWLIST_COMMON.TXT. https://android.googlesource.com/platform/bionic/+/HEAD/libc/SECCOMP_ALLOWLIST_COMMON.TXT

Q1-8. Android Open Source Project. (n.d.). SYSCALLS.TXT. https://android.googlesource.com/platform/bionic/+/HEAD/libc/SYSCALLS.TXT

Q1-9. Termux. (n.d.). Termux and Android 10. https://github.com/termux/termux-packages/wiki/Termux-and-Android-10

Q1-10. Termux. (n.d.). Frequently asked questions: targetSdk 28. https://wiki.termux.com/wiki/FAQ

Q2-1. Linux man-pages project. (n.d.). seccomp(2). https://man7.org/linux/man-pages/man2/seccomp.2.html

Q2-2. Linux kernel documentation. (n.d.). Seccomp BPF. https://docs.kernel.org/userspace-api/seccomp_filter.html

Q2-3. Linux kernel. (n.d.). include/uapi/linux/seccomp.h. https://github.com/torvalds/linux/blob/master/include/uapi/linux/seccomp.h

Q2-4. Bun. (2025). Turn seccomp SIGSYS traps into ENOSYS so syscall fallbacks run on Android (PR 39775). https://github.com/oven-sh/bun/pull/39775

Q2-5. elizaOS. (n.d.). SIGSYS handler shim for Android arm64 app seccomp filters. https://github.com/elizaOS/eliza/blob/7bddb5d4/packages/app-core/scripts/aosp/seccomp-shim/sigsys-handler-arm64.c

Q2-6. Android Open Source Project. (n.d.). bionic: SIGSYS override during profiling. https://android.googlesource.com/platform/bionic/+/f6edd91%5E%21/

Q2-7. Linux man-pages project. (n.d.). sigaction(2). https://man7.org/linux/man-pages/man2/sigaction.2.html

Q2-8. Linux man-pages project. (n.d.). rt_sigaction(2). https://man7.org/linux/man-pages/man2/rt_sigaction.2.html

Q2-9. Linux man-pages project. (n.d.). signal(7). https://man7.org/linux/man-pages/man7/signal.7.html

Q2-10. Kerrisk, M. (n.d.). seccomp_trap_sigsys.c. The Linux Programming Interface. https://man7.org/tlpi/code/online/dist/seccomp/seccomp_trap_sigsys.c.html

Q3-1. GNU C Library. (n.d.). sysdeps/nptl/dl-tls_init_tp.c. https://raw.githubusercontent.com/bminor/glibc/master/sysdeps/nptl/dl-tls_init_tp.c

Q3-2. GNU C Library. (n.d.). elf/rtld.c. https://raw.githubusercontent.com/bminor/glibc/master/elf/rtld.c

Q3-3. GNU C Library. (n.d.). nptl/pthread_create.c. https://raw.githubusercontent.com/bminor/glibc/master/nptl/pthread_create.c

Q3-4. GNU C Library. (n.d.). sysdeps/unix/sysv/linux/rseq-internal.h. https://raw.githubusercontent.com/bminor/glibc/master/sysdeps/unix/sysv/linux/rseq-internal.h

Q3-5. GNU C Library. (n.d.). sysdeps/nptl/_Fork.c. https://raw.githubusercontent.com/bminor/glibc/master/sysdeps/nptl/_Fork.c

Q3-6. Weimer, F. (2021). nptl: Add glibc.pthread.rseq tunable to control rseq registration. https://sourceware.org/pipermail/glibc-cvs/2021q4/075939.html

Q3-7. GNU C Library. (n.d.). POSIX thread tunables: glibc.pthread.rseq. https://sourceware.org/glibc/manual/latest/html_node/POSIX-Thread-Tunables.html

Q3-8. GNU C Library. (n.d.). Restartable sequences. https://www.sourceware.org/glibc/manual/latest/html_node/Restartable-Sequences.html

Q3-9. Linux man-pages project. (n.d.). set_robust_list(2). https://man7.org/linux/man-pages/man2/set_robust_list.2.html

Q3-10. GNU C Library. (n.d.). sysdeps/unix/sysv/linux/kernel-features.h. https://raw.githubusercontent.com/bminor/glibc/master/sysdeps/unix/sysv/linux/kernel-features.h

Q4-1. GNU C Library. (n.d.). INSTALL. https://raw.githubusercontent.com/bminor/glibc/master/INSTALL

Q4-2. GNU C Library. (n.d.). Testing builds. https://sourceware.org/glibc/wiki/Testing/Builds

Q4-3. Linux From Scratch. (n.d.). Cross-compiling temporary glibc. https://www.linuxfromscratch.org/lfs/view/stable/chapter05/glibc.html

Q4-4. apritzel. (n.d.). cross: AArch64 cross toolchain. https://github.com/apritzel/cross

Q4-5. Bootlin. (n.d.). Bootlin toolchains. https://toolchains.bootlin.com/

Q4-6. xkfan. (n.d.). Building an AArch64 sysroot. https://xkfan.github.io/cross-toolchain/aarch64-sysroot.html

Q4-7. GNU C Library. (n.d.). configure.ac. https://raw.githubusercontent.com/bminor/glibc/master/configure.ac

Q4-8. GNU C Library. (n.d.). NEWS. https://raw.githubusercontent.com/bminor/glibc/master/NEWS

Q4-9. Linux man-pages project. (n.d.). clone(2). https://man7.org/linux/man-pages/man2/clone.2.html

Q4-10. Linux man-pages project. (n.d.). ldconfig(8). https://man7.org/linux/man-pages/man8/ldconfig.8.html

Q5-1. GNU C Library. (n.d.). Dynamic linker. https://www.gnu.org/software/libc/manual/2.40/html_node/Dynamic-Linker.html

Q5-2. GNU C Library. (n.d.). Dynamic linker invocation. https://www.gnu.org/software/libc/manual/2.40/html_node/Dynamic-Linker-Invocation.html

Q5-3. GNU C Library. (n.d.). elf/dl-load.c. https://raw.githubusercontent.com/bminor/glibc/master/elf/dl-load.c

Q5-4. GNU C Library. (n.d.). elf/dl-cache.c. https://raw.githubusercontent.com/bminor/glibc/master/elf/dl-cache.c

Q5-5. GNU C Library. (n.d.). nss/nsswitch.c. https://raw.githubusercontent.com/bminor/glibc/master/nss/nsswitch.c

Q5-6. GNU C Library. (n.d.). Name service switch. https://www.gnu.org/software/libc/manual/html_node/Name-Service-Switch.html

Q5-7. GNU C Library. (n.d.). resolv/res_init.c. https://raw.githubusercontent.com/bminor/glibc/master/resolv/res_init.c

Q5-8. NixOS. (n.d.). patchelf. https://github.com/NixOS/patchelf

Q5-9. GNU C Library. (n.d.). Testing builds. https://sourceware.org/glibc/wiki/Testing/Builds

Q5-10. rexroze. (n.d.). OpenCode native Termux: How it works. https://github.com/rexroze/opencode-native-termux/blob/main/docs/HOW-IT-WORKS.md

Q6-1. Android Open Source Project. (n.d.). DNS resolver module. https://source.android.com/docs/core/ota/modular-system/dns-resolver

Q6-2. Android Developers. (n.d.). DnsResolver. https://developer.android.com/reference/android/net/DnsResolver

Q6-3. Android Developers. (n.d.). LinkProperties: getDnsServers(). https://developer.android.com/reference/android/net/LinkProperties#getDnsServers()

Q6-4. Android Open Source Project. (n.d.). bionic getaddrinfo.c. https://raw.githubusercontent.com/aosp-mirror/platform_bionic/main/libc/dns/net/getaddrinfo.c

Q6-5. Android Open Source Project. (n.d.). bionic res_send.c. https://raw.githubusercontent.com/aosp-mirror/platform_bionic/main/libc/dns/resolv/res_send.c

Q6-6. GNU C Library. (n.d.). resolv/res_send.c. https://raw.githubusercontent.com/bminor/glibc/master/resolv/res_send.c

Q6-7. Termux. (n.d.). DNS resolution in glibc packages (Issue 1174). https://github.com/termux/termux-packages/issues/1174

Q6-8. DEAD1nsane. (n.d.). libresolvefix.c. https://raw.githubusercontent.com/DEAD1nsane/opencode-termux-musl/master/scripts/libresolvefix.c

Q6-9. theonuverse. (n.d.). bionilux. https://github.com/theonuverse/bionilux

Q6-10. Linux man-pages project. (n.d.). resolv.conf(5). https://man7.org/linux/man-pages/man5/resolv.conf.5.html

Q7-1. Linux man-pages project. (n.d.). execve(2). https://man7.org/linux/man-pages/man2/execve.2.html

Q7-2. Linux man-pages project. (n.d.). posix_spawn(3). https://man7.org/linux/man-pages/man3/posix_spawn.3.html

Q7-3. Linux man-pages project. (n.d.). dlsym(3). https://man7.org/linux/man-pages/man3/dlsym.3.html

Q7-4. Android Open Source Project. (n.d.). bionic linker.cpp. https://raw.githubusercontent.com/aosp-mirror/platform_bionic/main/linker/linker.cpp

Q7-5. Termux. (n.d.). termux-exec. https://github.com/termux/termux-exec

Q7-6. Termux. (n.d.). termux-exec README. https://raw.githubusercontent.com/termux/termux-exec/master/README.md

Q7-7. Termux. (n.d.). ExecIntercept.c. https://raw.githubusercontent.com/termux/termux-exec-package/master/lib/termux-exec_nos_c/tre/src/termux/api/termux_exec/service/ld_preload/direct/exec/ExecIntercept.c

Q7-8. GNU C Library. (n.d.). sysdeps/unix/sysv/linux/spawni.c. https://raw.githubusercontent.com/bminor/glibc/master/sysdeps/unix/sysv/linux/spawni.c

Q7-9. rexroze. (n.d.). Cross-libc LD_PRELOAD failure notes. https://github.com/rexroze/opencode-native-termux/blob/main/docs/HOW-IT-WORKS.md

Q7-10. Linux man-pages project. (n.d.). ld.so(8). https://man7.org/linux/man-pages/man8/ld.so.8.html

Q8-1. Android Developers. (n.d.). Support 16 KB page sizes. https://developer.android.com/guide/practices/page-sizes

Q8-2. Android Developers. (n.d.). zipalign. https://developer.android.com/tools/zipalign

Q8-3. Android Open Source Project. (n.d.). 16 KB page size. https://source.android.com/docs/core/architecture/16kb-page-size/16kb

Q8-4. Android Open Source Project. (n.d.). 16 KB backcompat option. https://source.android.com/docs/core/architecture/16kb-page-size/16kb-backcompat-option

Q8-5. Android Open Source Project. (n.d.). Optimize for 16 KB. https://source.android.com/docs/core/architecture/16kb-page-size/optimize

Q8-6. Android Open Source Project. (2025). Android 16 release notes. https://source.android.com/docs/whatsnew/android-16-release

Q8-7. Linux man-pages project. (n.d.). elf(5). https://man7.org/linux/man-pages/man5/elf.5.html

Q8-8. Android Open Source Project. (n.d.). bionic linker_phdr.cpp. https://raw.githubusercontent.com/aosp-mirror/platform_bionic/main/linker/linker_phdr.cpp

Q8-9. GNU C Library. (2024). Allow glibc to be compiled without EXEC_PAGESIZE. https://sourceware.org/pipermail/glibc-cvs/2024q1/084611.html

Q8-10. GNU C Library. (2025). 16 KB page size support follow-up. https://sourceware.org/pipermail/glibc-cvs/2025q1/087301.html

Q9-1. theonuverse. (n.d.). bionilux. https://github.com/theonuverse/bionilux

Q9-2. rexroze. (n.d.). OpenCode native Termux. https://github.com/rexroze/opencode-native-termux/blob/main/docs/HOW-IT-WORKS.md

Q9-3. DEAD1nsane. (n.d.). OpenCode Termux musl. https://github.com/DEAD1nsane/opencode-termux-musl

Q9-4. Maxython. (n.d.). glibc-for-termux. https://github.com/Maxython/glibc-for-termux

Q9-5. liuw1535. (n.d.). DroidDeck PRoot performance. https://github.com/liuw1535/DroidDeck-chroot/blob/main/docs/development/proot-performance.md

Q9-6. Thr45hx. (n.d.). patch_glibc_seccomp.py. https://raw.githubusercontent.com/Thr45hx/camoufox-termux-native/main/patch_glibc_seccomp.py

Q9-7. Termux. (n.d.). termux-packages. https://github.com/termux/termux-packages

Q9-8. Termux. (n.d.). termux-app. https://github.com/termux/termux-app

Q9-9. Termux. (n.d.). PRoot. https://github.com/termux/proot

Q9-10. musl libc. (n.d.). musl libc. https://musl.libc.org/

Q10-1. Android Developers. (n.d.). ProcessBuilder. https://developer.android.com/reference/java/lang/ProcessBuilder

Q10-2. Android Developers. (n.d.). android.system.Os. https://developer.android.com/reference/android/system/Os

Q10-3. Android Developers. (n.d.). Logcat. https://developer.android.com/tools/logcat

Q10-4. Linux man-pages project. (n.d.). readelf(1). https://man7.org/linux/man-pages/man1/readelf.1.html

Q10-5. Linux man-pages project. (n.d.). objdump(1). https://man7.org/linux/man-pages/man1/objdump.1.html

Q10-6. Linux man-pages project. (n.d.). strace(1). https://man7.org/linux/man-pages/man1/strace.1.html

Q10-7. Linux man-pages project. (n.d.). ldd(1). https://man7.org/linux/man-pages/man1/ldd.1.html

Q10-8. Android Open Source Project. (n.d.). SELinux. https://source.android.com/docs/security/features/selinux

Q10-9. GNU C Library. (n.d.). Testing the GNU C Library. https://sourceware.org/glibc/wiki/Testing/Testsuite

Q10-10. Free Software Foundation. (2007). GNU Lesser General Public License, version 2.1. https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html

Full per-entry verification log: `research/CITATION_VERIFICATION_GLIBC.txt`.
