#!/usr/bin/env python3
import contextlib
import io
import json
import os
import tempfile
import unittest
from pathlib import Path

import bpkg


class BpkgTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.base = Path(self.temporary.name)
        self.root = self.base / "stage"
        (self.root / "bin").mkdir(parents=True)
        (self.root / "share" / "licenses" / "hello").mkdir(parents=True)
        self.write(self.root / "bin" / "hello", "#!/bin/sh\necho hello\n", 0o755)
        self.write(self.root / "share" / "licenses" / "hello" / "LICENSE", "MIT\n")

    def tearDown(self):
        self.temporary.cleanup()

    def write(self, path, text, mode=0o644):
        path.write_text(text, encoding="utf-8")
        os.chmod(path, mode)

    def run_cli(self, *args):
        stdout = io.StringIO()
        stderr = io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = bpkg.main([str(arg) for arg in args])
        return code, stdout.getvalue(), stderr.getvalue()

    def build(self, name="hello", version="1.0", root=None, output=None,
              license_file=None, extra=()):
        root = root or self.root
        output = output or self.base / (name + ".bpkg")
        args = ["build", "--root", root, "--out", output, "--name", name,
                "--version", version, "--license", "MIT"]
        if license_file is not None:
            args += ["--license-file", license_file]
        args += list(extra)
        code, _, error = self.run_cli(*args)
        self.assertEqual(0, code, error)
        return output

    def test_build_and_verify(self):
        package = self.build()
        code, _, error = self.run_cli("verify", package)
        self.assertEqual(0, code, error)
        manifest = bpkg.read_package_manifest(package)
        self.assertEqual("hello", manifest["name"])
        self.assertEqual("bionic", manifest["abi"])
        self.assertEqual(["bin/hello", "share/licenses/hello/LICENSE"],
                         manifest["files"])
        self.assertEqual([], manifest["needed"])

    def test_missing_license_is_rejected(self):
        (self.root / "share" / "licenses" / "hello" / "LICENSE").unlink()
        code, _, error = self.run_cli(
            "build", "--root", self.root, "--out", self.base / "hello.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT")
        self.assertEqual(1, code)
        self.assertIn("license file is required", error)

    def test_payload_hash_mismatch_is_rejected(self):
        package = self.build()
        extracted = self.base / "outer"
        extracted.mkdir()
        bpkg.tar_extract(package, extracted)
        alternate = self.base / "alternate"
        (alternate / "bin").mkdir(parents=True)
        self.write(alternate / "bin" / "hello", "#!/bin/sh\necho changed\n", 0o755)
        bpkg.tar_create(extracted / bpkg.PAYLOAD, alternate)
        changed = self.base / "changed.bpkg"
        bpkg.tar_create(changed, extracted, [bpkg.MANIFEST, bpkg.PAYLOAD])
        code, _, error = self.run_cli("verify", changed)
        self.assertEqual(1, code)
        self.assertIn("sha256 does not match", error)

    def test_unsafe_manifest_path_is_rejected(self):
        manifest = {
            "format": 1,
            "name": "hello",
            "version": "1.0",
            "arch": "arm64-v8a",
            "abi": "bionic",
            "interp": "/system/bin/linker64",
            "rpath": "",
            "min_api": 26,
            "min_glibc": 0,
            "p_align": 16384,
            "sha256": "0" * 64,
            "size": 1,
            "depends": [],
            "provides": ["hello"],
            "conflicts": [],
            "license": "MIT",
            "license_file": "../LICENSE",
            "files": ["../LICENSE"],
        }
        with self.assertRaises(bpkg.BpkgError):
            bpkg.validate_manifest(manifest)

    def test_index_and_signature(self):
        repo = self.base / "repo"
        (repo / "pool").mkdir(parents=True)
        hello = self.build(output=repo / "pool" / "hello.bpkg")
        world_root = self.base / "world"
        (world_root / "bin").mkdir(parents=True)
        (world_root / "share" / "licenses" / "world").mkdir(parents=True)
        self.write(world_root / "bin" / "world", "#!/bin/sh\necho world\n", 0o755)
        self.write(world_root / "share" / "licenses" / "world" / "LICENSE", "MIT\n")
        world = self.build(name="world", root=world_root,
                           output=repo / "pool" / "world.bpkg")
        keys = self.base / "keys"
        code, _, error = self.run_cli("keygen", "--out-dir", keys)
        self.assertEqual(0, code, error)
        index = repo / "stable" / "arm64-v8a" / "bionic" / "index.json"
        code, _, error = self.run_cli(
            "index", "--repo", repo, "--out", index,
            "--sign-key", keys / "bionicshell-2026-private.pem")
        self.assertEqual(0, code, error)
        data = json.loads(index.read_text(encoding="utf-8"))
        self.assertEqual(2, len(data["packages"]))
        self.assertEqual(["hello", "world"],
                         [entry["name"] for entry in data["packages"]])
        code, _, error = self.run_cli(
            "verify-index", "--pubkey", keys / "bionicshell-2026-public.pem",
            "--index", index, "--signature", str(index) + ".sig")
        self.assertEqual(0, code, error)
        code, _, error = self.run_cli(
            "verify-repo", "--repo", repo,
            "--pubkey", keys / "bionicshell-2026-public.pem")
        self.assertEqual(0, code, error)
        index.write_text(index.read_text(encoding="utf-8") + " ", encoding="utf-8")
        code, _, error = self.run_cli(
            "verify-index", "--pubkey", keys / "bionicshell-2026-public.pem",
            "--index", index, "--signature", str(index) + ".sig")
        self.assertEqual(1, code)
        self.assertIn("command failed", error)
        self.assertTrue(hello.is_file())
        self.assertTrue(world.is_file())

    def test_unaligned_elf_is_rejected(self):
        elf = self.base / "elf"
        elf.write_bytes(self.fake_elf(4096, with_interp=False))
        os.chmod(elf, 0o755)
        (self.root / "bin" / "bad").write_bytes(elf.read_bytes())
        os.chmod(self.root / "bin" / "bad", 0o755)
        code, _, error = self.run_cli(
            "build", "--root", self.root, "--out", self.base / "bad.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT",
            "--license-file", "share/licenses/hello/LICENSE")
        self.assertEqual(1, code)
        self.assertIn("p_align", error)

    def test_static_elf_is_rejected_by_default(self):
        elf = self.base / "elf"
        elf.write_bytes(self.fake_elf(16384, with_interp=False))
        os.chmod(elf, 0o755)
        (self.root / "bin" / "bad").write_bytes(elf.read_bytes())
        os.chmod(self.root / "bin" / "bad", 0o755)
        code, _, error = self.run_cli(
            "build", "--root", self.root, "--out", self.base / "static.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT",
            "--license-file", "share/licenses/hello/LICENSE")
        self.assertEqual(1, code)
        self.assertIn("static executable", error)

    def test_no_private_key_in_repo_tree(self):
        # Signing private keys must never enter the repo tree (assets,
        # scripts, docs). Scan for real PEM private-key headers only;
        # the words themselves in tests/docs discussing the policy are
        # fine, actual key material is not.
        import re
        repo = Path(__file__).resolve().parents[1]
        header = re.compile(rb"BEGIN [A-Z ]*PRIVATE KEY")
        offenders = []
        for path in repo.rglob("*"):
            if not path.is_file() or ".git" in path.parts:
                continue
            if path.resolve() == Path(__file__).resolve():
                continue
            if path.suffix.lower() not in (".pem", ".key", ".sh", ".py", ".md", ".java", ".json"):
                continue
            try:
                data = path.read_bytes()
            except OSError:
                continue
            if header.search(data):
                offenders.append(str(path.relative_to(repo)))
        self.assertEqual([], offenders)

    def fake_elf(self, align, with_interp, interp=b"", e_type=3):
        # Two phdrs when interp given: LOAD (align) + INTERP (string+NUL at 64+112).
        has_seg = bool(interp)
        phnum = 2 if has_seg else 1
        data = bytearray(64 + 56 * phnum + (len(interp) + 1 if has_seg else 0))
        data[0:4] = b"\x7fELF"
        data[4] = 2
        data[5] = 1
        data[6] = 1
        data[16:18] = e_type.to_bytes(2, "little")
        data[32:40] = (64).to_bytes(8, "little")
        data[54:56] = (56).to_bytes(2, "little")
        data[56:58] = phnum.to_bytes(2, "little")
        data[64:68] = (3 if (with_interp or has_seg) else 1).to_bytes(4, "little")
        data[64 + 48:64 + 56] = align.to_bytes(8, "little")
        if has_seg:
            off = 64 + 112
            data[64 + 56:64 + 60] = (3).to_bytes(4, "little")  # PT_INTERP
            data[64 + 56 + 8:64 + 56 + 16] = off.to_bytes(8, "little")  # p_offset
            data[64 + 56 + 32:64 + 56 + 40] = (len(interp) + 1).to_bytes(8, "little")  # p_filesz
            data[off:off + len(interp)] = interp
        return bytes(data)

    def build_with_bad_elf(self, elf_bytes):
        (self.root / "bin" / "bad").write_bytes(elf_bytes)
        os.chmod(self.root / "bin" / "bad", 0o755)
        return self.run_cli(
            "build", "--root", self.root, "--out", self.base / "bad.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT",
            "--license-file", "share/licenses/hello/LICENSE")

    def test_check_elf_rejects_glibc_interp_for_bionic(self):
        code, _, error = self.build_with_bad_elf(
            self.fake_elf(16384, True, b"/lib/ld-linux-aarch64.so.1"))
        self.assertEqual(1, code)
        self.assertIn("interp", error)

    def test_check_elf_rejects_et_exec(self):
        code, _, error = self.build_with_bad_elf(
            self.fake_elf(16384, True, b"/system/bin/linker64", e_type=2))
        self.assertEqual(1, code)
        self.assertIn("ET_EXEC", error)

    def test_check_elf_accepts_bionic_pie(self):
        elf = self.base / "elf"
        elf.write_bytes(self.fake_elf(16384, True, b"/system/bin/linker64"))
        os.chmod(elf, 0o755)
        (self.root / "bin" / "good").write_bytes(elf.read_bytes())
        os.chmod(self.root / "bin" / "good", 0o755)
        code, _, error = self.run_cli(
            "build", "--root", self.root, "--out", self.base / "good.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT",
            "--license-file", "share/licenses/hello/LICENSE")
        self.assertEqual(0, code, error)

    def test_check_elf_skips_shared(self):
        elf = self.base / "elf"
        elf.write_bytes(self.fake_elf(16384, True, b"/lib/ld-linux-aarch64.so.1", e_type=2))
        os.chmod(elf, 0o755)
        (self.root / "bin" / "libbad.so").write_bytes(elf.read_bytes())
        os.chmod(self.root / "bin" / "libbad.so", 0o755)
        code, _, error = self.run_cli(
            "build", "--root", self.root, "--out", self.base / "shared.bpkg",
            "--name", "hello", "--version", "1.0", "--license", "MIT",
            "--license-file", "share/licenses/hello/LICENSE")
        self.assertEqual(0, code, error)


if __name__ == "__main__":
    unittest.main()
