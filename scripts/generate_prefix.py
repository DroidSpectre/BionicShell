#!/usr/bin/env python3
"""Generate the prebuilt bionic prefix zip (cleanroom).

Resolves the dependency closure of the requested root packages from
.bpkg manifests in a built pool, extracts payloads in topological
order into a staging tree, pre-seeds the bpm database and config,
signs the bundled index, and writes one deterministic zip.

Layout inside prefix.zip (paths are prefix-relative):
  bin/..., lib/..., sbin/..., share/...   payload files (Tier 0+1)
  SYMLINKS.txt                             "target<-link" per line
  var/lib/bpm/db.json                      pre-seeded installed DB
  etc/bpm/config.json                      repos (bundled file + HTTPS)
  etc/bpm/repo/pool/<name>/*.bpkg          bundled subset (offline)
  etc/bpm/repo/stable/<arch>/<abi>/index.json{,.sig}
  etc/bpm/public.pem                       trust root for bpm update
"""

import argparse
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import bpkg  # noqa: E402

SYMLINKS_NAME = "SYMLINKS.txt"
ZIP_DATE = (1980, 1, 1, 0, 0, 0)


class PrefixError(Exception):
    pass


def fail(message):
    raise PrefixError(message)


def log(message):
    print("[prefix] " + message, flush=True)


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_pool(repo):
    """Map name -> (bpkg_path, manifest). Fails on duplicates."""
    pool = Path(repo) / "pool"
    if not pool.is_dir():
        fail("repository pool is missing: %s" % pool)
    packages = {}
    for path in sorted(pool.rglob("*.bpkg")):
        manifest = bpkg.verify_package(path, check_elf_files=True)
        name = manifest["name"]
        if name in packages:
            fail("duplicate package in pool: %s" % name)
        packages[name] = (path, manifest)
    return packages


def resolve_closure(packages, roots):
    """Topological order (deps first). Fails on missing/cycle/conflict."""
    order = []
    state = {}  # name -> "visiting" | "done"

    def visit(name, stack):
        if name not in packages:
            fail("missing dependency: %s (needed by %s)" % (name, " -> ".join(stack) or "<root>"))
        mark = state.get(name)
        if mark == "done":
            return
        if mark == "visiting":
            fail("dependency cycle: %s -> %s" % (" -> ".join(stack), name))
        state[name] = "visiting"
        for dep in packages[name][1].get("depends", []):
            visit(dep, stack + [name])
        state[name] = "done"
        order.append(name)

    for root_name in roots:
        visit(root_name, [])
    # Conflicts: no installed package may conflict with another installed.
    provides = {}
    for name in order:
        for provided in packages[name][1].get("provides", [name]):
            provides.setdefault(provided, name)
    for name in order:
        for conflict in packages[name][1].get("conflicts", []):
            owner = provides.get(conflict)
            if owner is not None and owner != name:
                fail("conflict: %s conflicts with installed %s" % (name, owner))
    return order


def payload_member_list(bpkg_path):
    """This package's payload members (files + symlinks), obtained
    by extracting into a PRIVATE temp dir and listing there.
    Never rglob the shared staging destination: every package
    staged after the first inherited all previously staged files
    in its DB entry, so `bpm remove` saw thousands of bogus
    "shared" files and crawled (per-file jq over the DB)."""
    files, symlinks = [], []
    with tempfile.TemporaryDirectory(prefix="prefix-payload-") as td:
        dest = Path(td) / "tree"
        dest.mkdir()
        with tempfile.TemporaryDirectory(prefix="prefix-pkg-") as td2:
            td2p = Path(td2)
            bpkg.tar_extract(bpkg_path, td2p)
            bpkg.tar_extract(td2p / bpkg.PAYLOAD, dest)
        for path in sorted(dest.rglob("*")):
            rel = path.relative_to(dest).as_posix()
            if path.is_symlink():
                symlinks.append((rel, os.readlink(path)))
                files.append(rel)
            elif path.is_file():
                files.append(rel)
    return sorted(files), symlinks


def extract_payload(bpkg_path, destination):
    """Extract outer .bpkg then payload.tar.zst into destination.
    Returns THIS package's (files, symlinks) -- from the payload tar,
    never an rglob of the shared destination (see above)."""
    files, symlinks = payload_member_list(bpkg_path)
    with tempfile.TemporaryDirectory(prefix="prefix-pkg-") as td:
        td = Path(td)
        bpkg.tar_extract(bpkg_path, td)
        payload = td / bpkg.PAYLOAD
        bpkg.tar_extract(payload, destination)
    return files, symlinks


def collect_tree_files(staging):
    """All files + symlinks under staging (sorted, zip-relative)."""
    entries = []
    for path in sorted(staging.rglob("*")):
        rel = path.relative_to(staging).as_posix()
        if path.is_symlink() or path.is_file():
            entries.append(rel)
    return entries


def write_deterministic_zip(staging, output, symlinks_text):
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    members = collect_tree_files(staging)
    if SYMLINKS_NAME not in members:
        members.append(SYMLINKS_NAME)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for rel in sorted(set(members)):
            if rel == SYMLINKS_NAME:
                info = zipfile.ZipInfo(rel, date_time=ZIP_DATE)
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = 0o100644 << 16
                zf.writestr(info, symlinks_text)
                continue
            source = staging / rel
            info = zipfile.ZipInfo(rel, date_time=ZIP_DATE)
            info.compress_type = zipfile.ZIP_DEFLATED
            mode = source.lstat().st_mode
            if source.is_symlink():
                info.external_attr = 0o120777 << 16
                info.compress_type = zipfile.ZIP_STORED
                zf.writestr(info, os.readlink(source))
            else:
                # writestr with explicit ZipInfo: zf.write() would stamp
                # the source mtime, which is epoch-0 from bpkg tar_create
                # and rejected by zipfile (pre-1980). Bytes are identical.
                info.external_attr = (mode & 0xFFFF) << 16
                zf.writestr(info, source.read_bytes())
    return output


def generate(repo, roots, out_zip, sign_key, pubkey, channel, arch, abi,
             https_repo_url=None):
    packages = load_pool(repo)
    order = resolve_closure(packages, list(roots))
    log("closure (%d): %s" % (len(order), ", ".join(order)))

    # ABI pin: every bundled package must match the requested lane.
    for name in order:
        if packages[name][1]["abi"] != abi:
            fail("abi mismatch: %s is %s, want %s" % (name, packages[name][1]["abi"], abi))

    with tempfile.TemporaryDirectory(prefix="prefix-gen-") as td:
        staging = Path(td) / "tree"
        staging.mkdir(parents=True)
        all_symlinks = {}  # link_rel -> target (later packages win, like cp -a order)

        db_packages = {}
        bundled_repo = staging / "etc" / "bpm" / "repo"
        file_owner = {}  # rel path -> package name (regular files only)
        for name in order:
            bpkg_path, manifest = packages[name]
            dest = staging
            files, links = extract_payload(bpkg_path, dest)
            link_set = {rel for rel, _ in links}
            for rel in files:
                if rel not in link_set:
                    file_owner[rel] = name
            for link_rel, target in links:
                # Regular files win over symlinks at the same path,
                # regardless of closure order (e.g. toybox applet
                # symlink bin/diff must not shadow diffutils' file).
                if link_rel in file_owner:
                    continue
                all_symlinks[link_rel] = target
            # A regular file extracted later evicts an earlier symlink
            # record (and any stale symlink on disk under that path).
            for rel in list(all_symlinks):
                if rel in file_owner:
                    del all_symlinks[rel]
            # Copy the .bpkg itself into the bundled repo subset.
            rel_file = Path("pool") / name / bpkg_path.name
            bundled_path = bundled_repo / rel_file
            bundled_path.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(bpkg_path, bundled_path)
            db_packages[name] = {
                "version": manifest["version"],
                "abi": manifest["abi"],
                "arch": manifest["arch"],
                "sha256": sha256_file(bpkg_path),
                "payload_sha256": manifest["sha256"],
                "license": manifest["license"],
                "installed_at": "1970-01-01T00:00:00Z",
                "files": files,
                "depends": manifest.get("depends", []),
                "provides": manifest.get("provides", [name]),
                "conflicts": manifest.get("conflicts", []),
            }
            log("staged %s %s (%d files)" % (name, manifest["version"], len(files)))

        # Signed bundled index (subset pool only).
        index_cmd = [sys.executable, str(HERE / "bpkg.py"), "index",
                     "--repo", str(bundled_repo),
                     "--channel", channel, "--arch", arch, "--abi", abi,
                     "--sign-key", str(sign_key), "--no-check-elf"]
        result = subprocess.run(index_cmd, text=True, capture_output=True)
        if result.returncode != 0:
            fail("index generation failed: %s %s" % (result.stdout, result.stderr))

        # DB + config pre-seed.
        db_dir = staging / "var" / "lib" / "bpm"
        db_dir.mkdir(parents=True, exist_ok=True)
        (db_dir / "db.json").write_text(
            json.dumps({"format": 1, "packages": db_packages}, indent=2, sort_keys=True) + "\n")

        etc_dir = staging / "etc" / "bpm"
        etc_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(pubkey, etc_dir / "public.pem")
        # Bundled-repo URL must be device-relative, not a literal
        # "$HOME/..." template: bip_fetch copies file:// paths
        # verbatim. RuntimePaths sets HOME=$PREFIX and PREFIX is the
        # app prefix, so use the sentinel "file://RELATIVE" (= $PREFIX)
        # rewritten by bpm at init; legacy "$HOME/usr" configs normalize too.
        repos = [{"name": "bionicshell", "url": "file://RELATIVE/etc/bpm/repo",
                  "channel": channel, "arch": arch, "abi": abi}]
        if https_repo_url:
            repos.append({"name": "bionicshell-remote", "url": https_repo_url,
                          "channel": channel, "arch": arch, "abi": abi})
        # trust_keys: relative "<prefix>/etc/bpm/public.pem" resolved
        # by bpm against $PREFIX at first use (bip_trust_keys).
        config = {"format": 1, "default_repo": "bionicshell", "repos": repos,
                  "trust_keys": ["etc/bpm/public.pem"]}
        (etc_dir / "config.json").write_text(
            json.dumps(config, indent=2, sort_keys=True) + "\n")

        # Symlinks manifest (our format): "target<-link" per line, sorted.
        lines = sorted("%s<-%s" % (target, link) for link, target in all_symlinks.items())
        symlinks_text = ("\n".join(lines) + "\n") if lines else ""

        write_deterministic_zip(staging, out_zip, symlinks_text)

    digest = sha256_file(out_zip)
    sums_path = Path(str(out_zip) + ".sha256")
    sums_path.write_text("%s  %s\n" % (digest, Path(out_zip).name))
    log("wrote %s (%s)" % (out_zip, digest))
    return out_zip


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True, help="built repo dir containing pool/")
    parser.add_argument("--out", required=True, help="output prefix.zip path")
    parser.add_argument("--sign-key", required=True)
    parser.add_argument("--pubkey", required=True)
    parser.add_argument("--root", action="append", required=True,
                        help="root package name (repeatable)")
    parser.add_argument("--channel", default="stable")
    parser.add_argument("--arch", default="arm64-v8a")
    parser.add_argument("--abi", default="bionic", choices=["bionic", "glibc", "musl"])
    parser.add_argument("--https-repo-url", default=None,
                        help="optional HTTPS Tier 2 repo registered in config.json")
    args = parser.parse_args(argv)
    try:
        generate(args.repo, args.root, args.out, args.sign_key, args.pubkey,
                 args.channel, args.arch, args.abi, args.https_repo_url)
    except (PrefixError, bpkg.BpkgError, OSError) as exception:
        print("[prefix] error: %s" % exception, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
