#!/usr/bin/env python3
"""Host tests for publish_repo.py (signed static repo publisher)."""
import contextlib
import io
import json
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

import publish_repo

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parent


def _seeded_repo(base):
    """Copy bootstrap pool so publish has real packages to index."""
    repo = base / "built"
    src = REPO_ROOT / "app" / "src" / "main" / "assets" / "bootstrap" / "pool"
    for name in ("openssl", "openssl-dev", "zlib", "ca-certificates", "bash", "curl", "jq"):
        if (src / name).is_dir():
            shutil.copytree(src / name, repo / "pool" / name, dirs_exist_ok=True)
    return repo


class PublishRepoTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.base = Path(self.temporary.name)
        self.keys = self.base / "keys"
        subprocess.run(
            ["python3", str(ROOT / "bpkg.py"), "keygen", "--out-dir", str(self.keys),
             "--name", "publish-test", "--force"],
            check=True, capture_output=True, text=True)
        self.priv = self.keys / "publish-test-private.pem"
        self.pub = self.keys / "publish-test-public.pem"

    def tearDown(self):
        self.temporary.cleanup()

    def run_publish(self, *args):
        stdout = io.StringIO()
        stderr = io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = publish_repo.main([str(a) for a in args])
        return code, stdout.getvalue(), stderr.getvalue()

    def test_publish_and_verify_repo(self):
        built = _seeded_repo(self.base)
        out = self.base / "published"
        code, _, error = self.run_publish(
            "--repo", built, "--out", out, "--sign-key", self.priv, "--pubkey", self.pub)
        self.assertEqual(0, code, error)
        index = out / "stable" / "arm64-v8a" / "bionic" / "index.json"
        sig = out / "stable" / "arm64-v8a" / "bionic" / "index.json.sig"
        self.assertTrue(index.is_file())
        self.assertTrue(sig.is_file())
        data = json.loads(index.read_text())
        names = {p["name"] for p in data["packages"]}
        self.assertIn("bash", names)
        self.assertIn("curl", names)
        # Every indexed file must exist under out/pool.
        for entry in data["packages"]:
            self.assertTrue((out / entry["file"]).is_file(), entry["file"])

    def test_tampered_index_fails_verification(self):
        built = _seeded_repo(self.base)
        out = self.base / "published"
        code, _, error = self.run_publish(
            "--repo", built, "--out", out, "--sign-key", self.priv, "--pubkey", self.pub)
        self.assertEqual(0, code, error)
        index = out / "stable" / "arm64-v8a" / "bionic" / "index.json"
        data = json.loads(index.read_text())
        data["generated"] = "1970-01-01T00:00:00Z"
        index.write_text(json.dumps(data))
        # Re-running publish's verify step via bpkg must now fail.
        result = subprocess.run(
            ["python3", str(ROOT / "bpkg.py"), "verify-repo", "--repo", str(out),
             "--pubkey", str(self.pub), "--no-check-elf"],
            capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        combined = result.stdout + result.stderr
        self.assertTrue("error" in combined.lower() or "mismatch" in combined.lower()
                        or "signature" in combined.lower(), combined[-500:])

    def test_publish_via_http_bpm_update(self):
        # End-to-end: publish, serve over HTTP, bpm update+search must succeed.
        built = _seeded_repo(self.base)
        out = self.base / "published"
        code, _, error = self.run_publish(
            "--repo", built, "--out", out, "--sign-key", self.priv, "--pubkey", self.pub)
        self.assertEqual(0, code, error)
        import socket as _socket
        _sock = _socket.socket()
        _sock.bind(("127.0.0.1", 0))
        port = str(_sock.getsockname()[1])
        _sock.close()
        server = subprocess.Popen(
            ["python3", "-m", "http.server", port, "--bind", "127.0.0.1"],
            cwd=str(out), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            import time as _time, urllib.request as _urlreq
            deadline = _time.time() + 15
            up = False
            while _time.time() < deadline:
                try:
                    _urlreq.urlopen("http://127.0.0.1:%s/stable/arm64-v8a/bionic/index.json" % port, timeout=2)
                    up = True
                    break
                except Exception:
                    _time.sleep(0.3)
            self.assertTrue(up, "http.server did not come up on port %s" % port)
            home = self.base / "home"
            env = dict(**{})
            import os
            env = dict(os.environ)
            env.update({
                "HOME": str(home),
                "BPM_HOME": str(home / ".bpm"),
                "BPM_PREFIX": str(home / "usr"),
                "BPM_SHELL": shutil.which("sh") or "/bin/sh",
            })
            # Seed bpm config pointing at the HTTP repo. bip_init reads
            # config from $PREFIX/etc/bpm/config.json (not BPM_HOME), so
            # seed there too or it falls back to the sdcard bundle path.
            config = {
                "format": 1, "default_repo": "bionicshell",
                "repos": [{"name": "bionicshell",
                           "url": "http://127.0.0.1:%s" % port,
                           "channel": "stable", "arch": "arm64-v8a", "abi": "bionic"}],
                "trust_keys": [str(self.pub)],
            }
            for cfg in (home / ".bpm" / "config.json",
                        home / "usr" / "etc" / "bpm" / "config.json"):
                cfg.parent.mkdir(parents=True, exist_ok=True)
                cfg.write_text(json.dumps(config) + "\n")

            def bpm(*args):
                return subprocess.run(["bash", str(ROOT / "bpm.sh")] + list(args),
                                      env=env, text=True, capture_output=True, timeout=120)

            upd = bpm("update")
            self.assertEqual(0, upd.returncode, upd.stdout + upd.stderr)
            search = bpm("search", "bash")
            self.assertEqual(0, search.returncode, search.stdout + search.stderr)
            self.assertIn("bash", search.stdout)
        finally:
            server.terminate()
            try:
                server.wait(timeout=10)
            except Exception:
                server.kill()


if __name__ == "__main__":
    unittest.main()
