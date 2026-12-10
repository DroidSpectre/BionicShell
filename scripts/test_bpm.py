#!/usr/bin/env python3
"""Host tests for the bpm shell client."""

import json
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BPM = ROOT / "bpm.sh"
SOURCE_REPO = Path("/tmp/opencode/bionic-repo")
PUBKEY = Path("/tmp/opencode/bionic-repo-keys/bionicshell-2026-public.pem")


class BpmTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="bpm-test-")
        self.home = Path(self.temporary.name)
        self.bpm_home = self.home / ".bpm"
        self.prefix = self.home / "usr"
        self.env = dict(os.environ)
        self.env.update({
            "HOME": str(self.home),
            "BPM_HOME": str(self.bpm_home),
            "BPM_PREFIX": str(self.prefix),
            "BPM_SHELL": shutil.which("sh") or "/bin/sh",
        })

    def tearDown(self):
        self.temporary.cleanup()

    def run_bpm(self, *args, check=True):
        result = subprocess.run(
            ["bash", str(BPM)] + list(args),
            env=self.env, text=True, capture_output=True,
        )
        if check and result.returncode != 0:
            self.fail("bpm %s failed (%d): %s\n%s" % (
                " ".join(args), result.returncode, result.stdout, result.stderr))
        return result

    def configure(self, repo_url):
        self.run_bpm("version")
        config = {
            "format": 1,
            "default_repo": "bionicshell",
            "repos": [{
                "name": "bionicshell",
                "url": repo_url,
                "channel": "stable",
                "arch": "arm64-v8a",
                "abi": "bionic",
            }],
            "trust_keys": [str(PUBKEY)],
        }
        (self.bpm_home / "config.json").write_text(json.dumps(config) + "\n")
        self.env.setdefault("BIONICSHELL_NATIVE", "")

    def test_version_and_help(self):
        result = self.run_bpm("version")
        self.assertEqual(result.stdout.strip(), "bpm 0.1.0")
        result = self.run_bpm("help")
        self.assertIn("usage: bpm", result.stdout)

    def test_doctor_reports_environment(self):
        self.configure("file://" + str(SOURCE_REPO))
        result = self.run_bpm("doctor")
        output = result.stdout + result.stderr
        for expected in (
                "bpm doctor",
                "prefix: " + str(self.prefix),
                "BIONICSHELL_NATIVE:",
                "native-dir:",
                "launcher:",
                "bionic wrapper:",
                "external jq:",
                "configured repo: file://",
                "default repo:"):
            self.assertIn(expected, output)
        self.assertNotIn("Permission denied", output)

    def test_app_data_tool_without_launcher_fails_clearly(self):
        self.configure("file://" + str(SOURCE_REPO))
        tool = self.prefix / "bin" / "jq"
        tool.parent.mkdir(parents=True, exist_ok=True)
        tool.write_text("#!/bin/sh\nexit 0\n")
        tool.chmod(0o755)
        self.env["PATH"] = str(tool.parent) + os.pathsep + self.env["PATH"]
        self.env["BIONICSHELL_NATIVE"] = ""
        self.env["BIONICSHELL_PREFIX"] = ""
        result = self.run_bpm("update", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("launcher unavailable for app-data tool", result.stderr)

    def test_offline_install_fails_clearly(self):
        result = self.run_bpm("install", "bash", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("no cached repository index", result.stderr)

    def test_update_search_info_and_dependency_install(self):
        self.configure("file://" + str(SOURCE_REPO))
        self.run_bpm("update")
        search = self.run_bpm("search", "bash")
        self.assertEqual(search.stdout.split(), ["bash"])
        info = json.loads(self.run_bpm("info", "bash").stdout)
        self.assertEqual(info["name"], "bash")
        self.assertEqual(info["version"], "5.3-r1")

        self.run_bpm("install", "curl")
        installed = self.run_bpm("list").stdout.split()
        self.assertEqual(installed, ["ca-certificates", "curl", "openssl", "zlib"])
        self.run_bpm("verify")
        self.assertTrue((self.prefix / "bin" / "curl").is_file())
        self.assertTrue((self.prefix / "bin" / "openssl").is_file())

        refused = self.run_bpm("remove", "openssl", check=False)
        self.assertNotEqual(refused.returncode, 0)
        self.assertIn("required by curl", refused.stderr)

        self.run_bpm("remove", "curl")
        self.assertEqual(self.run_bpm("list").stdout.split(),
                         ["ca-certificates", "openssl", "zlib"])

    def test_corrupt_cached_package_rejected(self):
        self.configure("file://" + str(SOURCE_REPO))
        self.run_bpm("update")
        (self.bpm_home / "cache" / "bash-5.3-r1.bpkg").write_bytes(b"corrupt")
        result = self.run_bpm("install", "bash", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sha256 mismatch", result.stderr)
        self.assertEqual(self.run_bpm("list").stdout.strip(), "")

    def test_tampered_index_rejected(self):
        repo = self.home / "bad-repo"
        index = repo / "stable" / "arm64-v8a" / "bionic" / "index.json"
        sig = repo / "stable" / "arm64-v8a" / "bionic" / "index.json.sig"
        index.parent.mkdir(parents=True)
        shutil.copyfile(SOURCE_REPO / "stable" / "arm64-v8a" / "bionic" / "index.json", index)
        shutil.copyfile(SOURCE_REPO / "stable" / "arm64-v8a" / "bionic" / "index.json.sig", sig)
        data = json.loads(index.read_text())
        data["generated"] = "1970-01-01T00:00:00Z"
        index.write_text(json.dumps(data))
        self.configure("file://" + str(repo))
        result = self.run_bpm("update", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("signature verification failed", result.stderr)

    def test_libexec_wrapper_preferred(self):
        self.run_bpm("version")
        real_jq = shutil.which("jq")
        if not real_jq:
            self.skipTest("host jq is unavailable")
        libexec = self.prefix / "libexec"
        libexec.mkdir(parents=True, exist_ok=True)
        marker = self.home / "jq-used"
        wrapper = libexec / "jq"
        wrapper.write_text("#!/bin/sh\ntouch '%s'\nexec '%s' \"$@\"\n" % (
            marker, real_jq))
        wrapper.chmod(0o755)
        self.configure("file://" + str(SOURCE_REPO))
        self.run_bpm("update")
        self.assertTrue(marker.exists())

    def test_repo_add_list_remove(self):
        self.run_bpm("version")
        self.run_bpm("repo", "add", "local", "file:///tmp/repo")
        repos = json.loads(self.run_bpm("repo", "list").stdout.splitlines()[-1])
        self.assertEqual(repos["name"], "local")
        self.run_bpm("repo", "remove", "local")
        repos = json.loads(self.run_bpm("repo", "list").stdout.splitlines()[-1])
        self.assertEqual(repos["name"], "bionicshell")

    def test_interrupted_install_recovery(self):
        self.run_bpm("version")
        new_file = self.home / "new-file"
        new_file.write_text("new")
        overwritten = self.home / "overwritten"
        overwritten.write_text("original")
        backup = self.home / "backup"
        backup.write_text("original")
        journal = self.bpm_home / "install.journal"
        journal.write_text(
            "NEW\t%s\t-\nOVERWRITE\t%s\t%s\n" % (new_file, overwritten, backup))
        result = self.run_bpm("version")
        self.assertIn("recovered from interrupted install", result.stdout)
        self.assertFalse(new_file.exists())
        self.assertEqual(overwritten.read_text(), "original")
        self.assertFalse(journal.exists())


if __name__ == "__main__":
    unittest.main()
