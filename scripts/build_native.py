#!/usr/bin/env python3
import argparse
import os
import platform
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JNI = ROOT / "app" / "src" / "main" / "jni"
OUT = ROOT / "app" / "src" / "main" / "jniLibs" / "arm64-v8a"
ASSETS = ROOT / "app" / "src" / "main" / "assets"
LOADERS = ROOT / "third_party" / "runtime"
API = "26"
TARGET = "aarch64-linux-android"


def log(message):
    print("[native] " + message, flush=True)


def find_ndk():
    candidates = []
    for key in ("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT", "NDK_HOME"):
        value = os.environ.get(key)
        if value:
            candidates.append(Path(value))
    sdk = Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk"))
    ndk_dir = sdk / "ndk"
    if ndk_dir.is_dir():
        candidates.extend(sorted(ndk_dir.iterdir(), reverse=True))
    for candidate in candidates:
        sysroot = candidate / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "sysroot"
        libdir = sysroot / "usr" / "lib" / TARGET / API
        clang = candidate / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin" / (
            TARGET + API + "-clang")
        if libdir.is_dir():
            return candidate, sysroot, libdir, clang
    raise SystemExit("no Android NDK r27+ sysroot found (set ANDROID_NDK_HOME)")


def can_run(path):
    if not path.is_file():
        return False
    try:
        return subprocess.run([str(path), "--version"], stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL).returncode == 0
    except OSError:
        return False


def find_gcc():
    for name in ("aarch64-linux-gnu-gcc", "aarch64-linux-gnu-gcc-12"):
        path = shutil.which(name)
        if path:
            return Path(path)
    return None


def run(command):
    log(" ".join(str(part) for part in command))
    subprocess.run([str(part) for part in command], check=True)


def check_runtime_assets():
    required = [
        LOADERS / "glibc" / "ld-linux-aarch64.so.1",
        LOADERS / "musl" / "ld-musl-aarch64.so.1",
        ASSETS / "runtime" / "glibc" / "libc.so.6",
        ASSETS / "runtime" / "musl" / "libc.so",
        ASSETS / "runtime" / "LICENSE-glibc.txt",
        ASSETS / "runtime" / "LICENSE-musl.txt",
    ]
    missing = [str(path) for path in required if not path.is_file()]
    if missing:
        raise SystemExit("missing runtime asset(s):\n  " + "\n  ".join(missing))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--clean", action="store_true")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    ndk, sysroot, libdir, clang = find_ndk()
    log("NDK: %s" % ndk)
    host = platform.machine()
    log("host: %s" % host)
    check_runtime_assets()

    use_clang = can_run(clang)
    use_host_clang = False
    gcc = find_gcc()
    if use_clang:
        compiler = clang
        crtbegin_so = crtend_so = crtbegin_dynamic = crtend_android = None
        log("compiler: NDK clang (%s)" % clang)
    elif host == "aarch64":
        host_clang = shutil.which("clang")
        if host_clang is not None and can_run(Path(host_clang)):
            compiler = Path(host_clang)
            use_host_clang = True
            crtbegin_so = libdir / "crtbegin_so.o"
            crtend_so = libdir / "crtend_so.o"
            crtbegin_dynamic = libdir / "crtbegin_dynamic.o"
            crtend_android = libdir / "crtend_android.o"
            for path in (crtbegin_so, crtend_so, crtbegin_dynamic, crtend_android):
                if not path.is_file():
                    raise SystemExit("missing bionic startup object: %s" % path)
            log("compiler: host clang (%s) + bionic sysroot" % compiler)
        elif gcc is not None:
            compiler = gcc
            crtbegin_so = libdir / "crtbegin_so.o"
            crtend_so = libdir / "crtend_so.o"
            crtbegin_dynamic = libdir / "crtbegin_dynamic.o"
            crtend_android = libdir / "crtend_android.o"
            for path in (crtbegin_so, crtend_so, crtbegin_dynamic, crtend_android):
                if not path.is_file():
                    raise SystemExit("missing bionic startup object: %s" % path)
            log("compiler: host GCC (%s) + bionic sysroot" % gcc)
        else:
            raise SystemExit(
                "NDK clang cannot run on host %s and no host clang or "
                "aarch64-linux-gnu-gcc fallback found" % host)
    else:
        raise SystemExit(
            "NDK clang cannot run on host %s and no aarch64-linux-gnu-gcc fallback found" % host)

    musl_cc = shutil.which("musl-gcc")
    if gcc is None:
        raise SystemExit("aarch64-linux-gnu-gcc is required for the glibc tier")
    if musl_cc is None:
        raise SystemExit("musl-gcc is required for the musl tier (install musl-tools)")

    if args.check:
        run([compiler, "--version"])
        run([gcc, "--version"])
        run([musl_cc, "--version"])
        log("sysroot: %s" % sysroot)
        return

    OUT.mkdir(parents=True, exist_ok=True)
    if args.clean:
        for name in (
                "libpty.so", "liblauncher.so", "libbexec.so",
                "libbexec-glibc.so", "libbexec-musl.so",
                "libresolvefix-glibc.so", "libresolvefix-musl.so",
                "libfixture-bionic.so", "libfixture-exec-bionic.so",
                "libfixture-glibc.so", "libfixture-exec-glibc.so",
                "libfixture-dns-glibc.so", "libfixture-musl.so",
                "libfixture-exec-musl.so", "libfixture-dns-musl.so",
                "libgloader.so", "libmloader.so"):
            path = OUT / name
            if path.exists():
                path.unlink()

    common = [
        compiler,
        "-O2",
        "-Wall",
        "-Wextra",
        "-Werror=implicit-function-declaration",
        "-fstack-protector-strong",
        "-I", sysroot / "usr" / "include",
        "-I", sysroot / "usr" / "include" / TARGET,
        "-Wl,-z,relro",
        "-Wl,-z,now",
        "-Wl,-z,max-page-size=16384",
    ]

    if use_clang:
        common += ["--target=" + TARGET + API, "-D_FORTIFY_SOURCE=2"]
    elif use_host_clang:
        common += [
            "--target=" + TARGET + API,
            "--sysroot=" + str(sysroot),
            "-D_FORTIFY_SOURCE=2",
            "-nostdlib",
        ]
    else:
        common += [
            "-Wno-attributes",
            "-U_FORTIFY_SOURCE",
            "-D_FORTIFY_SOURCE=0",
            "-D_Nonnull=",
            "-D_Nullable=",
            "-D_Null_unspecified=",
            "-D__BIONIC_VERSIONER=1",
            "-DBIONIC_IOCTL_NO_SIGNEDNESS_OVERLOAD=1",
            "-nostdlib",
        ]

    pty = OUT / "libpty.so"
    pty_command = common + [
        "-fPIC",
        "-shared",
        "-Wl,-soname,libpty.so",
        "-Wl,--no-undefined",
        "-o", pty,
        JNI / "pty.c",
    ]
    if not use_clang:
        pty_command += [crtbegin_so, crtend_so, "-L", libdir, "-lc"]
    run(pty_command)

    launcher = OUT / "liblauncher.so"
    launcher_command = common + [
        "-fPIE",
        "-pie",
        "-Wl,--no-undefined",
        "-o", launcher,
        JNI / "launcher.c",
    ]
    if not use_clang:
        launcher_command += [
            "-Wl,--dynamic-linker=/system/bin/linker64",
            crtbegin_dynamic,
            crtend_android,
            "-L", libdir,
            "-lc",
        ]
    run(launcher_command)

    def android_executable(name, source, abi):
        output = OUT / name
        command = common + [
            '-DABI="%s"' % abi,
            "-fPIE",
            "-pie",
            "-Wl,--no-undefined",
            "-o", output,
            source,
        ]
        if not use_clang:
            command += [
                "-Wl,--dynamic-linker=/system/bin/linker64",
                crtbegin_dynamic,
                crtend_android,
                "-L", libdir,
                "-lc",
            ]
        run(command)
        return output

    def android_shared(name, source, soname, extra=()):
        output = OUT / name
        command = common + [
            "-fPIC",
            "-shared",
            "-Wl,-soname," + soname,
            "-Wl,--no-undefined",
            "-o", output,
            source,
        ] + list(extra)
        if not use_clang:
            command += [crtbegin_so, crtend_so, "-L", libdir, "-lc", "-ldl"]
        run(command)
        return output

    android_artifacts = [
        android_executable("libfixture-bionic.so", JNI / "runtime" / "hello.c", "bionic"),
        android_executable("libfixture-exec-bionic.so",
                            JNI / "runtime" / "exec_parent.c", "bionic"),
    ]
    android_artifacts.append(android_shared(
        "libbexec.so", JNI / "bexec.c", "libbexec.so"))

    def host_executable(cc, name, source, abi, shared=False, soname=None, extra=()):
        output = OUT / name
        command = [
            cc, "-O2", "-Wall", "-Wextra", '-DABI="%s"' % abi,
            "-Wl,-z,relro", "-Wl,-z,now", "-Wl,-z,max-page-size=16384",
        ]
        if shared:
            command += ["-fPIC", "-shared", "-Wl,-soname," + soname]
        else:
            command += ["-fPIE", "-pie"]
        command += ["-o", output, source] + list(extra)
        run(command)
        return output

    def host_shared(cc, name, source, define, extra=()):
        output = OUT / name
        command = [
            cc, "-O2", "-Wall", "-Wextra", "-fPIC", "-shared",
            "-Wl,-soname," + name, "-Wl,-z,relro", "-Wl,-z,now",
            "-D" + define, "-o", output, source,
        ] + list(extra)
        run(command)
        return output

    host_artifacts = [
        host_executable(gcc, "libfixture-glibc.so",
                        JNI / "runtime" / "hello.c", "glibc"),
        host_executable(gcc, "libfixture-exec-glibc.so",
                        JNI / "runtime" / "exec_parent.c", "glibc"),
        host_executable(gcc, "libfixture-dns-glibc.so",
                        JNI / "runtime" / "dns_lookup.c", "glibc"),
        host_executable(gcc, "libfixture-matrix-glibc.so",
                        JNI / "runtime" / "glibc_matrix.c", "glibc",
                        extra=("-pthread",)),
        host_executable(musl_cc, "libfixture-musl.so",
                        JNI / "runtime" / "hello.c", "musl"),
        host_executable(musl_cc, "libfixture-exec-musl.so",
                        JNI / "runtime" / "exec_parent.c", "musl"),
        host_executable(musl_cc, "libfixture-dns-musl.so",
                        JNI / "runtime" / "dns_lookup.c", "musl"),
        host_shared(gcc, "libbexec-glibc.so", JNI / "bexec.c",
                    "BIONICSHELL_GLIBC"),
        host_shared(musl_cc, "libbexec-musl.so", JNI / "bexec.c",
                    "BIONICSHELL_MUSL"),
        host_shared(gcc, "libresolvefix-glibc.so", JNI / "resolvefix.c",
                    "BIONICSHELL_GLIBC"),
        host_shared(musl_cc, "libresolvefix-musl.so", JNI / "resolvefix.c",
                    "BIONICSHELL_MUSL"),
    ]

    shutil.copyfile(LOADERS / "glibc" / "ld-linux-aarch64.so.1",
                    OUT / "libgloader.so")
    shutil.copyfile(LOADERS / "musl" / "ld-musl-aarch64.so.1",
                    OUT / "libmloader.so")

    strip = shutil.which("aarch64-linux-gnu-strip")
    if strip is None and use_clang:
        strip = str(ndk / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin" / "llvm-strip")
        if not Path(strip).is_file():
            strip = None
    artifacts = [pty, launcher] + android_artifacts + host_artifacts
    if strip is not None:
        for path in artifacts:
            run([strip, "--strip-unneeded", path])

    for path in artifacts:
        os.chmod(str(path), 0o755)
        log("%s (%d bytes)" % (path, path.stat().st_size))
    for name in ("libgloader.so", "libmloader.so"):
        path = OUT / name
        os.chmod(str(path), 0o755)
        log("%s (%d bytes)" % (path, path.stat().st_size))


if __name__ == "__main__":
    main()
