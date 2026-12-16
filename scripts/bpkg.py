#!/usr/bin/env python3
"""Build, verify, index, and sign BionicShell .bpkg packages."""

import argparse
import datetime
import hashlib
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
from pathlib import Path

FORMAT = 1
ARCH = "arm64-v8a"
ABIS = ("bionic", "glibc", "musl")
MIN_ALIGN = 16384
MANIFEST = "manifest.json"
PAYLOAD = "payload.tar.zst"
NAME_RE = re.compile(r"^[a-z0-9][a-z0-9+._-]*$")
SHA_RE = re.compile(r"^[0-9a-f]{64}$")
PT_LOAD = 1
PT_INTERP = 3


class BpkgError(Exception):
    pass


def fail(message):
    raise BpkgError(message)


def log(message):
    print("[bpkg] " + message, flush=True)


def run(command, cwd=None, capture=False):
    args = [str(part) for part in command]
    result = subprocess.run(args, cwd=str(cwd) if cwd else None,
                            text=True, capture_output=capture)
    if result.returncode != 0:
        if capture and result.stderr:
            print(result.stderr, end="", file=sys.stderr)
        fail("command failed (%d): %s" % (result.returncode, " ".join(args)))
    return result


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_json(path):
    try:
        return json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as exception:
        fail("cannot read JSON %s: %s" % (path, exception))


def write_json(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, sort_keys=True) + "\n",
                    encoding="utf-8")


def normalize_member(name):
    value = name
    while value.startswith("./"):
        value = value[2:]
    return value.rstrip("/")


def safe_relpath(value):
    if not isinstance(value, str) or not value:
        return False
    if value.startswith("/") or "\\" in value:
        return False
    parts = value.split("/")
    return all(part not in ("", ".", "..") for part in parts)


def normalized_relpath(value, label):
    if not safe_relpath(value):
        fail("%s is not a safe relative path: %r" % (label, value))
    return value


def tar_create(output, root, entries=None):
    command = ["tar", "--zstd", "--sort=name", "--mtime=@0", "--owner=0",
               "--group=0", "--numeric-owner", "-cf", output, "-C", root]
    if entries is None:
        command.append(".")
    else:
        command.extend(entries)
    run(command)


def tar_member_names(path):
    result = run(["tar", "--zstd", "-tf", path], capture=True)
    return [line for line in result.stdout.splitlines() if line]


def tar_members(path):
    members = []
    for line in tar_member_names(path):
        normalized = normalize_member(line)
        if normalized:
            members.append(normalized)
    return members


def tar_member_name(path, member):
    for line in tar_member_names(path):
        if normalize_member(line) == member:
            return line
    fail("archive %s does not contain %s" % (path, member))


def tar_read(path, member):
    actual = tar_member_name(path, member)
    result = subprocess.run(["tar", "--zstd", "-xOf", str(path), actual],
                            capture_output=True)
    if result.returncode != 0:
        fail("cannot read %s from %s" % (member, path))
    return result.stdout


def tar_extract(path, destination, member=None):
    command = ["tar", "--zstd", "--no-same-owner", "-xf", path, "-C", destination]
    if member is not None:
        command.append(tar_member_name(path, member))
    run(command)


def check_members(members, label):
    seen = set()
    for member in members:
        if not safe_relpath(member):
            fail("%s contains unsafe path: %r" % (label, member))
        if member in seen:
            fail("%s contains duplicate path: %s" % (label, member))
        seen.add(member)


def collect_files(root):
    root = Path(root)
    result = []

    def walk(directory):
        try:
            entries = sorted(os.scandir(directory), key=lambda entry: entry.name)
        except OSError as exception:
            fail("cannot scan %s: %s" % (directory, exception))
        for entry in entries:
            path = Path(entry.path)
            relative = path.relative_to(root).as_posix()
            if entry.is_symlink():
                target = os.readlink(path)
                if os.path.isabs(target):
                    fail("absolute symlink: %s -> %s" % (relative, target))
                resolved = (path.parent / target).resolve()
                try:
                    resolved.relative_to(root.resolve())
                except ValueError:
                    fail("symlink escapes package: %s -> %s" % (relative, target))
                result.append(relative)
            elif entry.is_dir(follow_symlinks=False):
                walk(path)
            elif entry.is_file(follow_symlinks=False):
                result.append(relative)
    walk(root)
    return sorted(result)


def elf_header(path):
    try:
        with open(path, "rb") as handle:
            data = handle.read(64)
            if len(data) < 64 or data[:4] != b"\x7fELF":
                return None
            if data[4] != 2 or data[5] != 1:
                return None
            e_type = int.from_bytes(data[16:18], "little")
            e_phoff = int.from_bytes(data[32:40], "little")
            e_phentsize = int.from_bytes(data[54:56], "little")
            e_phnum = int.from_bytes(data[56:58], "little")
            if e_phentsize < 56 or e_phnum < 1:
                return None
            handle.seek(e_phoff)
            aligns = []
            has_interp = False
            interp = ""
            for _ in range(e_phnum):
                header = handle.read(e_phentsize)
                if len(header) < 56:
                    fail("truncated ELF program header: %s" % path)
                p_type = int.from_bytes(header[0:4], "little")
                if p_type == PT_LOAD:
                    aligns.append(int.from_bytes(header[48:56], "little"))
                elif p_type == PT_INTERP:
                    has_interp = True
                    p_offset = int.from_bytes(header[8:16], "little")
                    p_filesz = int.from_bytes(header[32:40], "little")
                    if p_filesz > 0:
                        pos = handle.tell()
                        handle.seek(p_offset)
                        raw = handle.read(p_filesz)
                        handle.seek(pos)
                        interp = raw.split(b"\x00")[0].decode("utf-8", "replace")
            return aligns, has_interp, interp, e_type
    except OSError as exception:
        fail("cannot read ELF %s: %s" % (path, exception))


def check_elf(root, files, allow_static, abi="bionic", expected_interp="/system/bin/linker64"):
    root = Path(root)
    for relative in files:
        path = root / relative
        if path.is_symlink() or not path.is_file():
            continue
        info = elf_header(path)
        if info is None:
            continue
        aligns, has_interp, interp, e_type = info
        for align in aligns:
            if align < MIN_ALIGN or (align & (align - 1)) != 0:
                fail("%s: PT_LOAD p_align=%d is not >= %d and a power of two"
                     % (relative, align, MIN_ALIGN))
        executable = bool(path.stat().st_mode & (stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH))
        shared = ".so" in path.name
        if executable and not shared and not has_interp and not allow_static:
            fail("%s: static executable rejected (use --allow-static for local tests)"
                 % relative)
        if executable and not shared:
            if e_type != 3:
                fail("%s: ET_EXEC rejected (must be PIE)" % relative)
            if abi == "bionic" and has_interp and interp != expected_interp:
                fail("%s: interp %s != %s for abi bionic"
                     % (relative, interp, expected_interp))


def name_list(value, label):
    if value is None:
        return []
    if not isinstance(value, list):
        fail("%s must be a list" % label)
    result = []
    for item in value:
        if not isinstance(item, str) or not NAME_RE.match(item):
            fail("%s contains invalid package name: %r" % (label, item))
        result.append(item)
    return result


def validate_manifest(manifest):
    if not isinstance(manifest, dict):
        fail("manifest must be a JSON object")
    if manifest.get("format") != FORMAT:
        fail("unsupported manifest format: %r" % manifest.get("format"))
    name = manifest.get("name")
    if not isinstance(name, str) or not NAME_RE.match(name):
        fail("invalid package name: %r" % name)
    version = manifest.get("version")
    if not isinstance(version, str) or not version or "/" in version or ".." in version:
        fail("invalid package version: %r" % version)
    if manifest.get("arch") != ARCH:
        fail("unsupported architecture: %r" % manifest.get("arch"))
    if manifest.get("abi") not in ABIS:
        fail("unsupported ABI: %r" % manifest.get("abi"))
    for key in ("interp", "rpath", "license", "license_file"):
        if not isinstance(manifest.get(key), str):
            fail("%s must be a string" % key)
    if not manifest["license"]:
        fail("license is required")
    license_file = normalized_relpath(manifest["license_file"], "license_file")
    if not isinstance(manifest.get("min_api"), int) or manifest["min_api"] < 0:
        fail("min_api must be a non-negative integer")
    if not isinstance(manifest.get("min_glibc"), int) or manifest["min_glibc"] < 0:
        fail("min_glibc must be a non-negative integer")
    align = manifest.get("p_align")
    if not isinstance(align, int) or align < MIN_ALIGN or (align & (align - 1)) != 0:
        fail("p_align must be a power of two >= %d" % MIN_ALIGN)
    sha = manifest.get("sha256")
    if not isinstance(sha, str) or not SHA_RE.match(sha):
        fail("sha256 must be 64 lowercase hexadecimal characters")
    if not isinstance(manifest.get("size"), int) or manifest["size"] < 0:
        fail("size must be a non-negative integer")
    needed = manifest.get("needed")
    if not isinstance(needed, list):
        fail("needed must be a list")
    for item in needed:
        if not isinstance(item, str) or not item:
            fail("needed must contain non-empty strings")
    files = manifest.get("files")
    if not isinstance(files, list) or not files:
        fail("files must be a non-empty list")
    for item in files:
        if not isinstance(item, str):
            fail("files must contain strings")
        normalized_relpath(item, "files")
    if len(set(manifest["files"])) != len(manifest["files"]):
        fail("files contains duplicates")
    if license_file not in manifest["files"]:
        fail("license_file is not listed in files: %s" % license_file)
    name_list(manifest.get("depends"), "depends")
    name_list(manifest.get("provides"), "provides")
    name_list(manifest.get("conflicts"), "conflicts")
    return manifest


def package_members(path):
    members = tar_members(path)
    check_members(members, str(path))
    if sorted(members) != sorted([MANIFEST, PAYLOAD]):
        fail("%s must contain exactly %s and %s" % (path, MANIFEST, PAYLOAD))
    return members


def read_package_manifest(path):
    members = package_members(path)
    manifest_member = MANIFEST if MANIFEST in members else MANIFEST
    data = tar_read(path, manifest_member)
    try:
        manifest = json.loads(data.decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as exception:
        fail("invalid manifest JSON in %s: %s" % (path, exception))
    return validate_manifest(manifest)


def verify_package(path, allow_static=False, check_elf_files=True):
    path = Path(path)
    manifest = read_package_manifest(path)
    with tempfile.TemporaryDirectory(prefix="bpkg-verify-") as temporary:
        temporary = Path(temporary)
        tar_extract(path, temporary, PAYLOAD)
        payload = temporary / PAYLOAD
        if sha256_file(payload) != manifest["sha256"]:
            fail("%s: payload sha256 does not match manifest" % path)
        if payload.stat().st_size != manifest["size"]:
            fail("%s: payload size does not match manifest" % path)
        members = tar_members(payload)
        check_members(members, "payload")
        extracted = temporary / "payload"
        extracted.mkdir()
        tar_extract(payload, extracted)
        files = collect_files(extracted)
        if files != manifest["files"]:
            fail("%s: payload files do not match manifest files" % path)
        if not (extracted / manifest["license_file"]).is_file():
            fail("%s: license file is missing: %s"
                 % (path, manifest["license_file"]))
        if check_elf_files:
            check_elf(extracted, manifest["files"], allow_static,
                      abi=manifest["abi"], expected_interp=manifest["interp"])
    return manifest


def sign_file(key, source, signature):
    run(["openssl", "dgst", "-sha256", "-sign", key,
         "-out", signature, source])


def verify_signature(pubkey, source, signature):
    run(["openssl", "dgst", "-sha256", "-verify", pubkey,
         "-signature", signature, source])


def validate_index(index):
    if not isinstance(index, dict):
        fail("index must be a JSON object")
    if index.get("format") != FORMAT:
        fail("unsupported index format: %r" % index.get("format"))
    for key in ("channel", "arch", "abi", "generated"):
        if not isinstance(index.get(key), str) or not index[key]:
            fail("index %s must be a non-empty string" % key)
    if index["arch"] != ARCH:
        fail("unsupported index architecture: %r" % index["arch"])
    if index["abi"] not in ABIS:
        fail("unsupported index ABI: %r" % index["abi"])
    packages = index.get("packages")
    if not isinstance(packages, list):
        fail("index packages must be a list")
    seen = set()
    for entry in packages:
        if not isinstance(entry, dict):
            fail("index package entry must be an object")
        name = entry.get("name")
        version = entry.get("version")
        if not isinstance(name, str) or not NAME_RE.match(name):
            fail("invalid index package name: %r" % name)
        if not isinstance(version, str) or not version:
            fail("invalid index package version: %r" % version)
        key = (name, version, entry.get("abi"))
        if key in seen:
            fail("duplicate index package: %s %s" % (name, version))
        seen.add(key)
        normalized_relpath(entry.get("file"), "index file")
        sha = entry.get("sha256")
        if not isinstance(sha, str) or not SHA_RE.match(sha):
            fail("invalid index sha256 for %s" % name)
        if not isinstance(entry.get("size"), int) or entry["size"] < 0:
            fail("invalid index size for %s" % name)
    return index


def cmd_build(args):
    root = Path(args.root)
    if not root.is_dir():
        fail("staging root is not a directory: %s" % root)
    files = collect_files(root)
    if not files:
        fail("staging root is empty: %s" % root)
    license_file = args.license_file
    if license_file is None:
        prefix = "share/licenses/%s/" % args.name
        candidates = [item for item in files if item.startswith(prefix)]
        if not candidates:
            fail("license file is required under %s" % prefix)
        license_file = candidates[0]
    license_file = normalize_member(license_file)
    normalized_relpath(license_file, "license_file")
    if license_file not in files:
        fail("license file is missing from staging root: %s" % license_file)
    interp = args.interp
    if interp is None:
        interp = "/system/bin/linker64" if args.abi == "bionic" else ""
    if not args.no_check_elf:
        check_elf(root, files, args.allow_static, abi=args.abi,
                  expected_interp=interp)
    rpath = args.rpath
    if rpath is None:
        rpath = "$ORIGIN/../lib" if args.abi != "bionic" else ""
    with tempfile.TemporaryDirectory(prefix="bpkg-build-") as temporary:
        temporary = Path(temporary)
        payload = temporary / PAYLOAD
        tar_create(payload, root)
        manifest = {
            "format": FORMAT,
            "name": args.name,
            "version": args.version,
            "arch": ARCH,
            "abi": args.abi,
            "interp": interp,
            "needed": args.needed or [],
            "rpath": rpath,
            "min_api": args.min_api,
            "min_glibc": args.min_glibc,
            "p_align": args.p_align,
            "sha256": sha256_file(payload),
            "size": payload.stat().st_size,
            "depends": args.depends or [],
            "provides": args.provides or [args.name],
            "conflicts": args.conflicts or [],
            "license": args.license,
            "license_file": license_file,
            "files": files,
        }
        validate_manifest(manifest)
        write_json(temporary / MANIFEST, manifest)
        output = Path(args.out)
        output.parent.mkdir(parents=True, exist_ok=True)
        tar_create(output, temporary, [MANIFEST, PAYLOAD])
        if args.sign_key:
            sign_file(args.sign_key, output, str(output) + ".sig")
        log("built %s (%d bytes)" % (output, output.stat().st_size))
        print(json.dumps({
            "name": manifest["name"],
            "version": manifest["version"],
            "abi": manifest["abi"],
            "file": str(output),
            "sha256": sha256_file(output),
            "size": output.stat().st_size,
        }, sort_keys=True))


def cmd_verify(args):
    manifest = verify_package(args.package, args.allow_static, not args.no_check_elf)
    if args.pubkey:
        verify_signature(args.pubkey, args.package, args.package + ".sig")
    log("OK %s %s %s" % (manifest["name"], manifest["version"], manifest["abi"]))


def cmd_index(args):
    repo = Path(args.repo)
    pool = repo / "pool"
    if not pool.is_dir():
        fail("repository pool is missing: %s" % pool)
    packages = []
    for path in sorted(pool.rglob("*.bpkg")):
        manifest = verify_package(path, args.allow_static, not args.no_check_elf)
        if manifest["arch"] != args.arch or manifest["abi"] != args.abi:
            continue
        entry = {
            "name": manifest["name"],
            "version": manifest["version"],
            "arch": manifest["arch"],
            "abi": manifest["abi"],
            "file": path.relative_to(repo).as_posix(),
            "sha256": sha256_file(path),
            "size": path.stat().st_size,
            "license": manifest["license"],
            "depends": manifest["depends"],
            "provides": manifest["provides"],
            "conflicts": manifest["conflicts"],
            "min_api": manifest["min_api"],
            "min_glibc": manifest["min_glibc"],
            "p_align": manifest["p_align"],
        }
        packages.append(entry)
    packages.sort(key=lambda item: (item["name"], item["version"]))
    index = {
        "format": FORMAT,
        "channel": args.channel,
        "arch": args.arch,
        "abi": args.abi,
        "generated": datetime.datetime.now(datetime.timezone.utc)
        .strftime("%Y-%m-%dT%H:%M:%SZ"),
        "packages": packages,
    }
    validate_index(index)
    output = Path(args.out) if args.out else repo / args.channel / args.arch / args.abi / "index.json"
    write_json(output, index)
    if args.sign_key:
        sign_file(args.sign_key, output, str(output) + ".sig")
    log("wrote %s (%d packages)" % (output, len(packages)))


def cmd_verify_repo(args):
    repo = Path(args.repo)
    index_path = repo / args.channel / args.arch / args.abi / "index.json"
    signature = Path(args.signature) if args.signature else Path(str(index_path) + ".sig")
    verify_signature(args.pubkey, index_path, signature)
    index = validate_index(read_json(index_path))
    for entry in index["packages"]:
        package = repo / entry["file"]
        if not package.is_file():
            fail("index package is missing: %s" % package)
        if package.stat().st_size != entry["size"]:
            fail("index size mismatch: %s" % package)
        if sha256_file(package) != entry["sha256"]:
            fail("index sha256 mismatch: %s" % package)
        manifest = verify_package(package, args.allow_static, not args.no_check_elf)
        for key in ("name", "version", "abi", "license"):
            if manifest[key] != entry[key]:
                fail("index %s mismatch for %s" % (key, package))
    log("repository OK: %s (%d packages)" % (index_path, len(index["packages"])))


def cmd_sign(args):
    sign_file(args.key, args.input, args.out)
    log("signed %s" % args.input)


def cmd_verify_signature(args):
    verify_signature(args.pubkey, args.input, args.signature)
    log("signature OK: %s" % args.input)


def cmd_verify_index(args):
    verify_signature(args.pubkey, args.index, args.signature)
    validate_index(read_json(args.index))
    log("index signature and schema OK: %s" % args.index)


def cmd_keygen(args):
    directory = Path(args.out_dir)
    directory.mkdir(parents=True, exist_ok=True)
    private = directory / (args.name + "-private.pem")
    public = directory / (args.name + "-public.pem")
    if not args.force and (private.exists() or public.exists()):
        fail("key files already exist in %s (use --force to replace)" % directory)
    run(["openssl", "genpkey", "-algorithm", "EC",
         "-pkeyopt", "ec_paramgen_curve:P-256", "-out", private])
    os.chmod(private, 0o600)
    run(["openssl", "pkey", "-in", private, "-pubout", "-out", public])
    log("private key: %s" % private)
    log("public key: %s" % public)


def build_parser():
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    build = subparsers.add_parser("build", help="build a .bpkg from a staged tree")
    build.add_argument("--root", required=True)
    build.add_argument("--out", required=True)
    build.add_argument("--name", required=True)
    build.add_argument("--version", required=True)
    build.add_argument("--abi", choices=ABIS, default="bionic")
    build.add_argument("--license", required=True)
    build.add_argument("--license-file")
    build.add_argument("--interp")
    build.add_argument("--rpath")
    build.add_argument("--min-api", type=int, default=26)
    build.add_argument("--min-glibc", type=int, default=0)
    build.add_argument("--p-align", type=int, default=MIN_ALIGN)
    build.add_argument("--needed", action="append", default=[])
    build.add_argument("--depends", action="append", default=[])
    build.add_argument("--provides", action="append", default=[])
    build.add_argument("--conflicts", action="append", default=[])
    build.add_argument("--sign-key")
    build.add_argument("--allow-static", action="store_true")
    build.add_argument("--no-check-elf", action="store_true")
    build.set_defaults(func=cmd_build)

    verify = subparsers.add_parser("verify", help="verify a .bpkg")
    verify.add_argument("package")
    verify.add_argument("--pubkey")
    verify.add_argument("--allow-static", action="store_true")
    verify.add_argument("--no-check-elf", action="store_true")
    verify.set_defaults(func=cmd_verify)

    index = subparsers.add_parser("index", help="generate a repository index")
    index.add_argument("--repo", required=True)
    index.add_argument("--channel", default="stable")
    index.add_argument("--arch", default=ARCH)
    index.add_argument("--abi", choices=ABIS, default="bionic")
    index.add_argument("--out")
    index.add_argument("--sign-key")
    index.add_argument("--allow-static", action="store_true")
    index.add_argument("--no-check-elf", action="store_true")
    index.set_defaults(func=cmd_index)

    sign = subparsers.add_parser("sign", help="sign an index or package")
    sign.add_argument("--key", required=True)
    sign.add_argument("--in", dest="input", required=True)
    sign.add_argument("--out", required=True)
    sign.set_defaults(func=cmd_sign)

    verify_signature_parser = subparsers.add_parser(
        "verify-signature", help="verify a detached signature")
    verify_signature_parser.add_argument("--pubkey", required=True)
    verify_signature_parser.add_argument("--in", dest="input", required=True)
    verify_signature_parser.add_argument("--signature", required=True)
    verify_signature_parser.set_defaults(func=cmd_verify_signature)

    verify_index = subparsers.add_parser(
        "verify-index", help="verify an index signature and schema")
    verify_index.add_argument("--pubkey", required=True)
    verify_index.add_argument("--index", required=True)
    verify_index.add_argument("--signature", required=True)
    verify_index.set_defaults(func=cmd_verify_index)

    verify_repo = subparsers.add_parser(
        "verify-repo", help="verify a signed repository and every package")
    verify_repo.add_argument("--repo", required=True)
    verify_repo.add_argument("--channel", default="stable")
    verify_repo.add_argument("--arch", default=ARCH)
    verify_repo.add_argument("--abi", choices=ABIS, default="bionic")
    verify_repo.add_argument("--pubkey", required=True)
    verify_repo.add_argument("--signature")
    verify_repo.add_argument("--allow-static", action="store_true")
    verify_repo.add_argument("--no-check-elf", action="store_true")
    verify_repo.set_defaults(func=cmd_verify_repo)

    keygen = subparsers.add_parser("keygen", help="generate an ECDSA P-256 signing key")
    keygen.add_argument("--out-dir", required=True)
    keygen.add_argument("--name", default="bionicshell-2026")
    keygen.add_argument("--force", action="store_true")
    keygen.set_defaults(func=cmd_keygen)
    return parser


def main(argv=None):
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        args.func(args)
    except BpkgError as exception:
        print("[bpkg] error: " + str(exception), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
