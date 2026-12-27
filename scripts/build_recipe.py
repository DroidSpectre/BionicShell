#!/usr/bin/env python3
"""Run a package recipe and build a .bpkg from its staged tree."""

import argparse
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ARCH = "arm64-v8a"
ABIS = ("bionic", "glibc", "musl")
METADATA = (
    "PKG_NAME",
    "PKG_VERSION",
    "PKG_REVISION",
    "PKG_ABI",
    "PKG_LICENSE",
    "PKG_LICENSE_FILE",
    "PKG_MIN_API",
    "PKG_MIN_GLIBC",
    "PKG_INTERP",
    "PKG_RPATH",
    "PKG_NEEDED",
    "PKG_DEPENDS",
    "PKG_PROVIDES",
    "PKG_CONFLICTS",
    "PKG_SOURCE_URL",
    "PKG_SOURCE_SHA256",
)


class RecipeError(Exception):
    pass


def fail(message):
    raise RecipeError(message)


def log(message):
    print("[recipe] " + message, flush=True)


def run(command, cwd, env, capture=False):
    result = subprocess.run([str(part) for part in command], cwd=str(cwd),
                            env=env, text=True, capture_output=capture)
    if result.returncode != 0:
        if capture and result.stderr:
            print(result.stderr, end="", file=sys.stderr)
        fail("command failed (%d): %s" % (result.returncode, " ".join(str(p) for p in command)))
    return result


def can_run(path):
    if not path or not Path(path).is_file():
        return False
    try:
        return subprocess.run([str(path), "--version"], stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL).returncode == 0
    except OSError:
        return False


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
        if sysroot.is_dir():
            return candidate, sysroot
    return None, None


def toolchain_environment(abi):
    result = {}
    if abi == "bionic":
        ndk, sysroot = find_ndk()
        if ndk is None:
            log("Android NDK not found; recipe must provide its own compiler")
            return result
        bin_dir = ndk / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin"
        ndk_clang = bin_dir / "aarch64-linux-android26-clang"
        if can_run(ndk_clang):
            result["CC"] = str(ndk_clang)
            result["CFLAGS"] = "-O2 -fPIC"
        else:
            host_clang = shutil.which("clang")
            if host_clang is None:
                fail("NDK clang cannot run and no host clang is available")
            result["CC"] = ("%s --target=aarch64-linux-android26 --sysroot=%s "
                            "-fuse-ld=lld -rtlib=compiler-rt"
                            % (host_clang, sysroot))
            result["CFLAGS"] = "-O2 -fPIC -D__ANDROID_API__=26"
        result["AR"] = str(shutil.which("aarch64-linux-gnu-ar") or "ar")
        result["RANLIB"] = str(shutil.which("aarch64-linux-gnu-ranlib") or "ranlib")
        result["STRIP"] = str(shutil.which("aarch64-linux-gnu-strip") or "strip")
        result["NDK"] = str(ndk)
        result["SYSROOT"] = str(sysroot)
        result["LDFLAGS"] = "-Wl,-z,max-page-size=16384"
    elif abi == "glibc":
        result["CC"] = str(shutil.which("aarch64-linux-gnu-gcc") or "aarch64-linux-gnu-gcc")
        result["AR"] = str(shutil.which("aarch64-linux-gnu-ar") or "aarch64-linux-gnu-ar")
        result["RANLIB"] = str(shutil.which("aarch64-linux-gnu-ranlib")
                              or "aarch64-linux-gnu-ranlib")
        result["STRIP"] = str(shutil.which("aarch64-linux-gnu-strip")
                              or "aarch64-linux-gnu-strip")
        result["CFLAGS"] = "-O2 -fPIC"
        result["LDFLAGS"] = "-Wl,-z,max-page-size=16384"
    elif abi == "musl":
        result["CC"] = str(shutil.which("musl-gcc") or "musl-gcc")
        result["AR"] = str(shutil.which("ar") or "ar")
        result["RANLIB"] = str(shutil.which("ranlib") or "ranlib")
        result["STRIP"] = str(shutil.which("strip") or "strip")
        result["CFLAGS"] = "-O2 -fPIC"
        result["LDFLAGS"] = "-Wl,-z,max-page-size=16384"
    return result


def source_recipe(recipe, env, script):
    command = ["bash", "-c", script, "recipe", str(recipe)]
    return run(command, recipe.parent, env, capture=True).stdout


def read_metadata(recipe, env):
    script = "set -e; source \"$1\"; printf '%s\\0' " + " ".join(
        '"${%s}"' % name for name in METADATA)
    output = source_recipe(recipe, env, script)
    values = output.split("\0")
    if values and values[-1] == "":
        values.pop()
    if len(values) != len(METADATA):
        fail("recipe metadata has %d values, expected %d" % (len(values), len(METADATA)))
    return dict(zip(METADATA, values))


def words(value):
    return [part for part in value.replace(",", " ").split() if part]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recipe")
    parser.add_argument("--repo", default="repo")
    parser.add_argument("--out")
    parser.add_argument("--abi", choices=ABIS)
    parser.add_argument("--cc")
    parser.add_argument("--jobs", default="")
    parser.add_argument("--sign-key")
    parser.add_argument("--allow-static", action="store_true")
    parser.add_argument("--keep-work", action="store_true")
    args = parser.parse_args(argv)

    recipe = Path(args.recipe).resolve()
    if not recipe.is_file():
        fail("recipe not found: %s" % recipe)
    repo = Path(args.repo).resolve()
    output_override = Path(args.out).resolve() if args.out else None
    sign_key = str(Path(args.sign_key).resolve()) if args.sign_key else None
    # Offline protocol: BIONIC_WORK_CACHE pins a stable per-package WORK
    # root (slug = recipe dir name, e.g. packages/gzip -> "gzip";
    # ABI variants share the slug) so downloaded archives persist
    # across runs (recipes only read $WORK/<archive>). stage/ and
    # *-src trees are recreated per run and pruned after cached builds
    # (archives + markers kept). Without it, WORK is a fresh tempdir
    # (deleted after, legacy behavior).
    cache_root = os.environ.get("BIONIC_WORK_CACHE", "")
    if cache_root:
        slug = recipe.parent.name or recipe.stem
        work = Path(cache_root) / slug
        work.mkdir(parents=True, exist_ok=True)
        stage = work / "stage"
        if stage.exists():
            shutil.rmtree(stage)
        stage.mkdir()
        _cached_work = True
    else:
        work = Path(tempfile.mkdtemp(prefix="bionicshell-recipe-"))
        stage = work / "stage"
        stage.mkdir()
        _cached_work = False
    env = dict(os.environ)
    env.update({
        "ARCH": ARCH,
        "STAGE": str(stage),
        "PREFIX": str(stage),
        "WORK": str(work),
        "RECIPE_DIR": str(recipe.parent),
        "REPO": str(repo),
        "JOBS": args.jobs,
    })
    if args.abi:
        env["ABI"] = args.abi
    else:
        env.pop("ABI", None)
    if args.cc:
        env["CC"] = args.cc
    try:
        metadata = read_metadata(recipe, env)
        if not metadata["PKG_NAME"]:
            fail("recipe did not set PKG_NAME")
        if not metadata["PKG_VERSION"]:
            fail("recipe did not set PKG_VERSION")
        if not metadata["PKG_LICENSE"]:
            fail("recipe did not set PKG_LICENSE")
        abi = args.abi or metadata["PKG_ABI"] or "bionic"
        if abi not in ABIS:
            fail("unsupported ABI: %s" % abi)
        if metadata["PKG_ABI"] and metadata["PKG_ABI"] != abi:
            fail("recipe ABI %s does not match requested ABI %s"
                 % (metadata["PKG_ABI"], abi))
        env["ABI"] = abi
        if not args.cc:
            env.update(toolchain_environment(abi))
        log("staging %s %s (%s)" % (metadata["PKG_NAME"], metadata["PKG_VERSION"], abi))
        source_recipe(recipe, env, "set -e; source \"$1\"; stage")
        version = metadata["PKG_VERSION"]
        revision = metadata["PKG_REVISION"]
        if revision and not version.endswith("-r" + revision):
            version += "-r" + revision
        output = output_override if output_override else (
            repo / "pool" / metadata["PKG_NAME"] /
            ("%s-%s-%s-%s.bpkg" % (metadata["PKG_NAME"], version, ARCH, abi)))
        command = [sys.executable, str(Path(__file__).with_name("bpkg.py")),
                   "build", "--root", stage, "--out", output,
                   "--name", metadata["PKG_NAME"], "--version", version,
                   "--abi", abi, "--license", metadata["PKG_LICENSE"],
                   "--min-api", metadata["PKG_MIN_API"] or "26",
                   "--min-glibc", metadata["PKG_MIN_GLIBC"] or "0"]
        if metadata["PKG_LICENSE_FILE"]:
            command += ["--license-file", metadata["PKG_LICENSE_FILE"]]
        if metadata["PKG_INTERP"]:
            command += ["--interp", metadata["PKG_INTERP"]]
        if metadata["PKG_RPATH"]:
            command += ["--rpath", metadata["PKG_RPATH"]]
        for key, flag in (("PKG_NEEDED", "--needed"),
                          ("PKG_DEPENDS", "--depends"),
                          ("PKG_PROVIDES", "--provides"),
                          ("PKG_CONFLICTS", "--conflicts")):
            for value in words(metadata[key]):
                command += [flag, value]
        if sign_key:
            command += ["--sign-key", sign_key]
        if args.allow_static:
            command += ["--allow-static"]
        log("building %s" % output)
        run(command, work, env)
        return 0
    finally:
        if args.keep_work:
            log("work kept at %s" % work)
        elif _cached_work:
            # Prune bulky per-run trees; keep archives/markers cached.
            # NB: *-src glob also catches staging trees like
            # cmake-pristine-data/src roots named *-src at top level
            # only; nested build dirs survive via keep_work debugging.
            for stale in sorted(work.glob("*-src")) + [stage]:
                if stale.exists():
                    shutil.rmtree(stale, ignore_errors=True)
            log("work cache pruned at %s" % work)
        else:
            shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except RecipeError as exception:
        print("[recipe] error: " + str(exception), file=sys.stderr)
        sys.exit(1)
