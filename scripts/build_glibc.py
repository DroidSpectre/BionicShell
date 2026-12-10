#!/usr/bin/env python3
import argparse
import os
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PATCH = ROOT / "scripts" / "patches" / "glibc-2.36-bionicshell-android.patch"
ASSETS = ROOT / "app" / "src" / "main" / "assets" / "runtime" / "glibc"
LOADER = ROOT / "third_party" / "runtime" / "glibc" / "ld-linux-aarch64.so.1"
CC = "aarch64-linux-gnu-gcc"
STRIP = "aarch64-linux-gnu-strip"
CFLAGS = "-O2 -g -DBIONICSHELL_ANDROID"
LDFLAGS = "-Wl,-z,max-page-size=16384"


def run(command, cwd=None):
    print("+ " + " ".join(str(part) for part in command))
    subprocess.run([str(part) for part in command], cwd=cwd, check=True)


def patch_source(source):
    marker = source / "sysdeps" / "nptl" / "dl-tls_init_tp.c"
    if "BIONICSHELL_ANDROID" in marker.read_text():
        print("source already patched")
        return
    run(["patch", "-p1", "-i", PATCH], cwd=source)


def configure(source, build, jobs):
    build.mkdir(parents=True, exist_ok=True)
    environment = os.environ.copy()
    environment.update({"CC": CC, "CFLAGS": CFLAGS, "LDFLAGS": LDFLAGS})
    command = [
        str(source / "configure"),
        "--prefix=/usr",
        "--host=aarch64-linux-gnu",
        "--build=aarch64-linux-gnu",
        "--enable-kernel=4.14",
        "--disable-nls",
        "--disable-werror",
        "--disable-profile",
        "--without-selinux",
    ]
    print("+ " + " ".join(command))
    subprocess.run(command, cwd=build, env=environment, check=True)
    run(["make", "-j%d" % jobs, "MAKEINFO=true"], cwd=build)


def install(build):
    pairs = [
        (build / "elf" / "ld.so", LOADER),
        (build / "libc.so", ASSETS / "libc.so.6"),
        (build / "math" / "libm.so", ASSETS / "libm.so.6"),
        (build / "nptl" / "libpthread.so", ASSETS / "libpthread.so.0"),
        (build / "dlfcn" / "libdl.so", ASSETS / "libdl.so.2"),
        (build / "rt" / "librt.so", ASSETS / "librt.so.1"),
        (build / "resolv" / "libresolv.so", ASSETS / "libresolv.so.2"),
    ]
    for source, target in pairs:
        if not source.exists():
            raise SystemExit("missing build output: %s" % source)
        shutil.copyfile(source, target)
        target.chmod(0o755 if target == LOADER else 0o644)
        run([STRIP, "--strip-unneeded", target])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", required=True,
                        help="extracted glibc 2.36 source tree")
    parser.add_argument("--build-dir", default=str(ROOT / "build" / "glibc-2.36"))
    parser.add_argument("--jobs", type=int, default=os.cpu_count() or 1)
    args = parser.parse_args()
    source = Path(args.source).resolve()
    build = Path(args.build_dir).resolve()
    if not (source / "configure").is_file():
        raise SystemExit("not a glibc source tree: %s" % source)
    patch_source(source)
    configure(source, build, args.jobs)
    install(build)
    print("installed source-patched glibc into %s and %s" % (LOADER, ASSETS))


if __name__ == "__main__":
    main()
