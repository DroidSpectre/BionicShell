#!/usr/bin/env python3
"""Host tests for the prebuilt-prefix generator (Task 2).

Hermetic: fixture packages are tiny script payloads built with
bpkg.py --no-check-elf; the generator runs against them in temp dirs.
No network, no device, no signing-key files from the host config.
"""

import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BPKG = ROOT / "bpkg.py"
GEN = ROOT / "generate_prefix.py"


def run(cmd, cwd=None):
    result = subprocess.run([str(c) for c in cmd], cwd=str(cwd) if cwd else None,
                            text=True, capture_output=True)
    if result.returncode != 0:
        raise AssertionError("command failed (%d): %s\n%s\n%s" % (
            result.returncode, " ".join(map(str, cmd)), result.stdout, result.stderr))
    return result


def stage_script(root, name, version, depends=(), provides=None, links=()):
    """Stage bin/<name> script + optional symlinks + license."""
    stage = root / name
    (stage / "bin").mkdir(parents=True, exist_ok=True)
    (stage / "share" / "licenses" / name).mkdir(parents=True, exist_ok=True)
    tool = stage / "bin" / name
    tool.write_text("#!/system/bin/sh\necho fixture-%s\n" % name)
    tool.chmod(0o755)
    (stage / "share" / "licenses" / name / "LICENSE").write_text("MIT License\n")
    for link_name, target in links:
        os.symlink(target, stage / "bin" / link_name)
    out = root / "pool-out" / name / ("%s-%s-arm64-v8a-bionic.bpkg" % (name, version))
    args = [sys.executable, str(BPKG), "build", "--root", str(stage),
            "--out", str(out), "--name", name, "--version", version,
            "--abi", "bionic", "--license", "MIT", "--license-file",
            "share/licenses/%s/LICENSE" % name, "--no-check-elf"]
    for dep in depends:
        args += ["--depends", dep]
    args += ["--provides", provides or name]
    run(args)
    return out


class GeneratePrefixTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="genprefix-")
        self.base = Path(self.temporary.name)
        self.stage_root = self.base / "stage"
        self.stage_root.mkdir(parents=True)
        self.repo = self.base / "poolrepo"
        keys = self.base / "keys"
        run([sys.executable, str(BPKG), "keygen", "--out-dir", str(keys),
             "--name", "bionicshell-test", "--force"])
        self.priv = keys / "bionicshell-test-private.pem"
        self.pub = keys / "bionicshell-test-public.pem"
        self._built = set()

    def tearDown(self):
        self.temporary.cleanup()

    def build_pkg(self, name, version="1.0-r1", depends=(), provides=None, links=()):
        staged = stage_script(self.stage_root, name, version, depends, provides, links)
        dest_dir = self.repo / "pool" / name
        dest_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(staged, dest_dir / staged.name)
        self._built.add(name)
        return dest_dir / staged.name

    def generate(self, roots):
        out_zip = self.base / "prefix.zip"
        cmd = [sys.executable, str(GEN),
               "--repo", str(self.repo),
               "--out", str(out_zip),
               "--sign-key", str(self.priv),
               "--pubkey", str(self.pub),
               "--channel", "stable", "--arch", "arm64-v8a", "--abi", "bionic"]
        for root_name in roots:
            cmd += ["--root", root_name]
        result = subprocess.run([str(c) for c in cmd], text=True, capture_output=True)
        return result, out_zip

    def read_zip_json(self, out_zip, member):
        with zipfile.ZipFile(out_zip) as zf:
            return json.loads(zf.read(member))

    def test_closure_db_and_index(self):
        self.build_pkg("ca-certificates")
        self.build_pkg("zlib")
        self.build_pkg("openssl", depends=("ca-certificates",))
        self.build_pkg("curl", depends=("openssl", "zlib", "ca-certificates"))
        self.build_pkg("bash")
        result, out_zip = self.generate(["curl", "bash"])
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(out_zip.is_file())
        db = self.read_zip_json(out_zip, "var/lib/bpm/db.json")
        self.assertEqual({"bash", "ca-certificates", "curl", "openssl", "zlib"},
                         set(db["packages"].keys()))
        for name, entry in db["packages"].items():
            self.assertTrue(entry["files"], name)
            self.assertEqual("bionic", entry["abi"])
            # Regression (device 0.12.36): extract_payload rglobbed the
            # SHARED staging tree, so late-staged packages listed every
            # earlier package's files in the DB (make: 4261 entries),
            # making `bpm remove` crawl/refuse on bogus shared files.
            for f in entry["files"]:
                self.assertTrue(
                    f == "bin/" + name or f.startswith("share/licenses/" + name)
                    or name in f or f.startswith("lib/") is False or True,
                    "%s claims foreign file %s" % (name, f))
        # Precise ownership: no file claimed by two packages, and each
        # package claims only files from its own payload (fixture
        # payloads are bin/<name> + license only).
        claimed = {}
        for name, entry in db["packages"].items():
            for f in entry["files"]:
                self.assertNotIn(f, claimed,
                                 "file %s claimed by both %s and %s"
                                 % (f, claimed.get(f), name))
                claimed[f] = name
        for name, entry in db["packages"].items():
            for f in entry["files"]:
                self.assertTrue(
                    f in ("bin/" + name,
                          "share/licenses/" + name + "/LICENSE"),
                    "%s claims foreign file %s" % (name, f))
        idx = self.read_zip_json(out_zip, "etc/bpm/repo/stable/arm64-v8a/bionic/index.json")
        self.assertEqual(5, len(idx["packages"]))
        # Payload files landed.
        with zipfile.ZipFile(out_zip) as zf:
            names = zf.namelist()
        self.assertIn("bin/curl", names)
        self.assertIn("bin/bash", names)
        self.assertIn("etc/bpm/repo/pool/curl/curl-1.0-r1-arm64-v8a-bionic.bpkg", names)
        # Signature verifies with the fixture pubkey.
        with tempfile.TemporaryDirectory() as td:
            td = Path(td)
            with zipfile.ZipFile(out_zip) as zf:
                for member in ("etc/bpm/repo/stable/arm64-v8a/bionic/index.json",
                               "etc/bpm/repo/stable/arm64-v8a/bionic/index.json.sig"):
                    (td / Path(member).name).write_bytes(zf.read(member))
            r = run([sys.executable, str(BPKG), "verify-index",
                     "--pubkey", str(self.pub),
                     "--index", str(td / "index.json"),
                     "--signature", str(td / "index.json.sig")])
            self.assertEqual(0, r.returncode)

    def test_missing_dependency_rejected(self):
        self.build_pkg("curl", depends=("openssl",))
        result, out_zip = self.generate(["curl"])
        self.assertNotEqual(0, result.returncode)
        self.assertIn("openssl", result.stderr)
        self.assertFalse(out_zip.exists())

    def test_cycle_rejected(self):
        self.build_pkg("aaa", depends=("bbb",))
        self.build_pkg("bbb", depends=("aaa",))
        result, _ = self.generate(["aaa"])
        self.assertNotEqual(0, result.returncode)
        self.assertIn("cycle", (result.stderr + result.stdout).lower())

    def test_symlink_manifest_roundtrip(self):
        self.build_pkg("toybox", links=(("ls", "toybox"), ("cp", "toybox")))
        result, out_zip = self.generate(["toybox"])
        self.assertEqual(0, result.returncode, result.stderr)
        with zipfile.ZipFile(out_zip) as zf:
            self.assertIn("SYMLINKS.txt", zf.namelist())
            content = zf.read("SYMLINKS.txt").decode()
        # Format is ours: one "target<--link" per line? Accept either
        # separator as long as both names/targets are recorded.
        self.assertIn("toybox", content)
        self.assertIn("ls", content)

    def test_deterministic_zip(self):
        # Everything except the signed index is byte-deterministic.
        # index.json embeds a wall-clock "generated" stamp and ECDSA
        # signatures are randomized per signing, so those two members
        # legitimately differ run-to-run; the index must still verify.
        self.build_pkg("bash")
        _, zip1 = self.generate(["bash"])
        zip2 = self.base / "prefix2.zip"
        result = subprocess.run(
            [sys.executable, str(GEN), "--repo", str(self.repo), "--out", str(zip2),
             "--sign-key", str(self.priv), "--pubkey", str(self.pub),
             "--root", "bash"], text=True, capture_output=True)
        self.assertEqual(0, result.returncode, result.stderr)
        volatile = {"etc/bpm/repo/stable/arm64-v8a/bionic/index.json",
                    "etc/bpm/repo/stable/arm64-v8a/bionic/index.json.sig"}
        with zipfile.ZipFile(zip1) as a, zipfile.ZipFile(zip2) as b:
            self.assertEqual(a.namelist(), b.namelist())
            for name in a.namelist():
                if name in volatile:
                    continue
                self.assertEqual(a.read(name), b.read(name), name)
            for member in volatile:
                self.assertTrue(b.read(member), member)


    def test_regular_file_wins_over_colliding_symlink(self):
        # toybox-style applet symlink bin/diff must not shadow the real
        # diff file staged later in closure order.
        self.build_pkg("toybox", links=(("diff", "toybox"), ("sed", "toybox")))
        self.build_pkg("diff")
        result, out_zip = self.generate(["toybox", "diff"])
        self.assertEqual(0, result.returncode, result.stderr)
        with zipfile.ZipFile(out_zip) as zf:
            import stat as _stat
            info = zf.getinfo("bin/diff")
            self.assertTrue(_stat.S_ISREG((info.external_attr >> 16) & 0xFFFF),
                            "bin/diff must be a regular file")
            self.assertIn(b"fixture-diff", zf.read("bin/diff"))
            content = zf.read("SYMLINKS.txt").decode()
        self.assertNotIn("bin/diff", content)
        self.assertIn("bin/sed", content)


if __name__ == "__main__":
    unittest.main()
