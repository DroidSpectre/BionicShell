#!/usr/bin/env python3
"""Host tests for the bpm shell client."""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BPM = ROOT / "bpm.sh"
BPKG = ROOT / "bpkg.py"

# Hermetic fixture: generated once per test-run in a temp dir (no /tmp/opencode dependency).
_FIXTURE = None


def _run(cmd, cwd=None):
    result = subprocess.run(cmd, cwd=str(cwd) if cwd else None,
                            text=True, capture_output=True)
    if result.returncode != 0:
        raise AssertionError("fixture command failed (%d): %s\n%s\n%s" % (
            result.returncode, " ".join(map(str, cmd)), result.stdout, result.stderr))
    return result


def _stage_script(root, name, version, script_name, depends=(), abi="bionic"):
    """Stage a tiny script-only payload (no ELF) for fixture packages."""
    stage = root / name
    (stage / "bin").mkdir(parents=True, exist_ok=True)
    (stage / "share" / "licenses" / name).mkdir(parents=True, exist_ok=True)
    tool = stage / "bin" / script_name
    tool.write_text("#!/system/bin/sh\necho fixture-%s\n" % name)
    tool.chmod(0o755)
    (stage / "share" / "licenses" / name / "LICENSE").write_text("MIT License\n")
    args = [sys.executable, str(BPKG), "build", "--root", str(stage),
            "--out", str(root / "pool-out" / name / ("%s-%s-arm64-v8a-%s.bpkg" % (name, version, abi))),
            "--name", name, "--version", version, "--abi", abi,
            "--license", "MIT", "--license-file",
            "share/licenses/%s/LICENSE" % name, "--no-check-elf"]
    for dep in depends:
        args += ["--depends", dep]
    args += ["--provides", name]
    _run(args)


def build_fixture_repo(base):
    """Build a signed repo with bash/curl dependency chain mirroring test assertions.

    Returns (repo_dir, pubkey_path). Layout: <repo>/pool/<name>/*.bpkg +
    <repo>/stable/arm64-v8a/bionic/index.json{,.sig}.
    """
    repo = base / "repo"
    pool = repo / "pool"
    stage_root = base / "stage"
    stage_root.mkdir(parents=True, exist_ok=True)
    _stage_script(stage_root, "ca-certificates", "2026-11-05-r1", "ca-certificates")
    _stage_script(stage_root, "zlib", "1.3.1-r1", "zlib-flavor")
    _stage_script(stage_root, "openssl", "3.5.9-r1", "openssl", depends=())
    _stage_script(stage_root, "curl", "8.23.0-r1", "curl",
                  depends=("openssl", "zlib", "ca-certificates"))
    _stage_script(stage_root, "bash", "5.3-r1", "bash", depends=())
    _stage_script(stage_root, "glibc-fixture", "1.0-r1", "glibc-fixture", abi="glibc")
    # many-files fixture: >128KB of paths (device cmake repro).
    # manyfiles: stage extra payload files BEFORE the bpkg build
    # so the manifest lists them (ordering matters).
    mf_stage = stage_root / "manyfiles"
    (mf_stage / "bin").mkdir(parents=True, exist_ok=True)
    (mf_stage / "share" / "licenses" / "manyfiles").mkdir(parents=True, exist_ok=True)
    mf_tool = mf_stage / "bin" / "manyfiles"
    mf_tool.write_text("#!/system/bin/sh\necho fixture-manyfiles\n")
    mf_tool.chmod(0o755)
    (mf_stage / "share" / "licenses" / "manyfiles" / "LICENSE").write_text("MIT License\n")
    for i in range(3300):
        d = mf_stage / "share" / "manyfiles"
        d.mkdir(parents=True, exist_ok=True)
        (d / ("file-%04d-with-a-fairly-long-name.rst" % i)).write_text("x")
    _run([sys.executable, str(BPKG), "build", "--root", str(mf_stage),
          "--out", str(stage_root / "pool-out" / "manyfiles" / "manyfiles-1.0-r1-arm64-v8a-bionic.bpkg"),
          "--name", "manyfiles", "--version", "1.0-r1", "--abi", "bionic",
          "--license", "MIT", "--license-file",
          "share/licenses/manyfiles/LICENSE", "--no-check-elf",
          "--provides", "manyfiles"])
    for name in ("ca-certificates", "zlib", "openssl", "curl", "bash", "glibc-fixture", "manyfiles"):
        src = base / "stage" / "pool-out" / name
        # _stage_script wrote under stage_root/pool-out; move into repo pool layout
        built = list((stage_root / "pool-out" / name).glob("*.bpkg"))
        assert len(built) == 1, built
        dest_dir = pool / name
        dest_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(built[0], dest_dir / built[0].name)
    keys = base / "keys"
    _run([sys.executable, str(BPKG), "keygen", "--out-dir", str(keys),
          "--name", "bionicshell-test", "--force"])
    priv = keys / "bionicshell-test-private.pem"
    pub = keys / "bionicshell-test-public.pem"
    _run([sys.executable, str(BPKG), "index", "--repo", str(repo),
          "--channel", "stable", "--arch", "arm64-v8a", "--abi", "bionic",
          "--sign-key", str(priv), "--no-check-elf"])
    _run([sys.executable, str(BPKG), "index", "--repo", str(repo),
          "--channel", "stable", "--arch", "arm64-v8a", "--abi", "glibc",
          "--sign-key", str(priv), "--no-check-elf"])
    return repo, pub


class BpmTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        global _FIXTURE
        if _FIXTURE is None:
            tmp = tempfile.mkdtemp(prefix="bpm-fixture-")
            repo, pub = build_fixture_repo(Path(tmp))
            _FIXTURE = (Path(tmp), repo, pub)
        cls.fixture_base, cls.source_repo, cls.pubkey = _FIXTURE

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

    def configure(self, repo_url, abi="bionic"):
        self.run_bpm("version")
        config = {
            "format": 1,
            "default_repo": "bionicshell",
            "repos": [{
                "name": "bionicshell",
                "url": repo_url,
                "channel": "stable",
                "arch": "arm64-v8a",
                "abi": abi,
            }],
            "trust_keys": [str(self.pubkey)],
        }
        config_path = self.prefix / "etc" / "bpm" / "config.json"
        config_path.parent.mkdir(parents=True, exist_ok=True)
        config_path.write_text(json.dumps(config) + "\n")
        self.env.setdefault("BIONICSHELL_NATIVE", "")

    def test_preseeded_db_survives_init(self):
        # Prebuilt prefix ships var/lib/bpm/db.json under $PREFIX.
        # bip_init must preserve it (never clobber with an empty DB).
        db_path = self.prefix / "var" / "lib" / "bpm" / "db.json"
        db_path.parent.mkdir(parents=True, exist_ok=True)
        seeded = {"format": 1, "packages": {"bash": {"version": "5.3-r1", "abi": "bionic",
                    "arch": "arm64-v8a", "sha256": "0" * 64, "payload_sha256": "1" * 64,
                    "license": "GPL-3.0-or-later", "installed_at": "1970-01-01T00:00:00Z",
                    "files": ["bin/bash"], "depends": [], "provides": ["bash"],
                    "conflicts": []}}}
        db_path.write_text(json.dumps(seeded))
        lst = self.run_bpm("list")
        self.assertEqual(lst.stdout.split(), ["bash"])
        self.assertEqual(json.loads(db_path.read_text()), seeded)

    def test_literal_template_config_expanded(self):
        # Seeded prefixes ship literal $HOME/$PREFIX templates in
        # config.json; bip_init must expand them (device bug: cp on
        # literal '$HOME/...' path failed with Bad '$HOME/...').
        db_path = self.prefix / "var" / "lib" / "bpm" / "db.json"
        db_path.parent.mkdir(parents=True, exist_ok=True)
        db_path.write_text(json.dumps({"format": 1, "packages": {}}))
        config_path = self.prefix / "etc" / "bpm" / "config.json"
        config_path.parent.mkdir(parents=True, exist_ok=True)
        # Point templates at the real fixture repo via HOME-relative layout:
        # $HOME is self.home, repo lives at self.source_repo; instead seed
        # with literal tokens + symlink the fixture repo into place.
        link_target = self.home / "usr" / "etc" / "bpm" / "repo"
        import os as _os
        link_target.parent.mkdir(parents=True, exist_ok=True)
        if not link_target.exists():
            link_target.symlink_to(self.source_repo)
        config_path.write_text(json.dumps({
            "format": 1, "default_repo": "bionicshell",
            "repos": [{"name": "bionicshell",
                       "url": "file://$HOME/usr/etc/bpm/repo",
                       "channel": "stable", "arch": "arm64-v8a", "abi": "bionic"}],
            "trust_keys": [str(self.pubkey)]}))
        upd = self.run_bpm("update")
        self.assertEqual(upd.returncode, 0, upd.stdout + upd.stderr)
        rewritten = json.loads(config_path.read_text())
        url = rewritten["repos"][0]["url"]
        self.assertNotIn("$HOME", url)
        self.assertTrue(url.startswith("file://" + str(self.home)), url)
        search = self.run_bpm("search", "bash")
        self.assertIn("bash", search.stdout)

    def test_ca_bundle_exported_by_init(self):
        bundle = self.prefix / "etc" / "ssl" / "certs" / "ca-certificates.crt"
        bundle.parent.mkdir(parents=True, exist_ok=True)
        bundle.write_text("test-bundle")
        # Invoke bpm via a helper that echoes env after init.
        helper = self.home / "envprobe.sh"
        helper.write_text("#!/bin/sh\n. \"$1\"\necho \"SSL_CERT_FILE=$SSL_CERT_FILE\"\necho \"CURL_CA_BUNDLE=$CURL_CA_BUNDLE\"\n")
        # bip_init runs at bpm.sh source time only for real commands;
        # use doctor (runs after init) + env probe through bpm itself:
        out = self.run_bpm("doctor")
        # doctor does not print CA vars; probe by sourcing bpm.sh functions:
        probe = (
            "BPM_HOME=%s BPM_PREFIX=%s HOME=%s bash -c "
            "'source scripts/bpm.sh >/dev/null 2>&1; echo SSLCERT=${SSL_CERT_FILE:-unset}; echo CACURL=${CURL_CA_BUNDLE:-unset}'"
            % (self.bpm_home, self.prefix, self.home))
        import subprocess as _sp
        r = _sp.run(probe, shell=True, cwd=str(Path(__file__).resolve().parents[1]),
                    capture_output=True, text=True, env=self.env)
        self.assertIn("SSLCERT=" + str(bundle), r.stdout + r.stderr)
        self.assertIn("CACURL=" + str(bundle), r.stdout + r.stderr)

    def test_version_and_help(self):
        result = self.run_bpm("version")
        self.assertEqual(result.stdout.strip(), "bpm 0.1.0")
        result = self.run_bpm("help")
        self.assertIn("usage: bpm", result.stdout)

    def test_doctor_reports_environment(self):
        self.configure("file://" + str(self.source_repo))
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
        self.configure("file://" + str(self.source_repo))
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
        self.configure("file://" + str(self.source_repo))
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
        self.configure("file://" + str(self.source_repo))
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
        shutil.copyfile(self.source_repo / "stable" / "arm64-v8a" / "bionic" / "index.json", index)
        shutil.copyfile(self.source_repo / "stable" / "arm64-v8a" / "bionic" / "index.json.sig", sig)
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
        self.configure("file://" + str(self.source_repo))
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

    def test_glibc_package_rejected_on_bionic_repo(self):
        # The index for the bionic lane must not contain the glibc package;
        # even if fetched by name, install must refuse the ABI mismatch.
        self.configure("file://" + str(self.source_repo), abi="bionic")
        self.run_bpm("update")
        search = self.run_bpm("search", "glibc-fixture", check=False)
        self.assertNotIn("glibc-fixture", search.stdout)
        result = self.run_bpm("install", "glibc-fixture", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not found", result.stderr)

    def test_glibc_package_installs_on_glibc_repo(self):
        self.configure("file://" + str(self.source_repo), abi="glibc")
        self.run_bpm("update")
        self.run_bpm("install", "glibc-fixture")
        self.assertTrue((self.prefix / "bin" / "glibc-fixture").is_file())
        self.assertEqual(self.run_bpm("list").stdout.split(), ["glibc-fixture"])
        self.run_bpm("verify")

    def test_bionic_package_rejected_on_glibc_repo(self):
        self.configure("file://" + str(self.source_repo), abi="glibc")
        self.run_bpm("update")
        result = self.run_bpm("install", "bash", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not found", result.stderr)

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


    def _collision_repo(self):
        """Signed repo with colliding pkgs: alpha and beta both ship bin/shared."""
        base = self.home / "collision"
        repo = base / "repo"
        keys = base / "keys"
        _run([sys.executable, str(BPKG), "keygen", "--out-dir", str(keys),
              "--name", "collision-test", "--force"])
        for pkg_name in ("alpha", "beta"):
            stage = base / ("stage-" + pkg_name)
            (stage / "bin").mkdir(parents=True, exist_ok=True)
            (stage / "share" / "licenses" / pkg_name).mkdir(parents=True, exist_ok=True)
            tool = stage / "bin" / "shared"
            tool.write_text("#!/system/bin/sh\necho from-%s\n" % pkg_name)
            tool.chmod(0o755)
            (stage / "share" / "licenses" / pkg_name / "LICENSE").write_text("MIT\n")
            out = base / "pool-out" / pkg_name / ("%s-1.0-r1-arm64-v8a-bionic.bpkg" % pkg_name)
            _run([sys.executable, str(BPKG), "build", "--root", str(stage),
                  "--out", str(out), "--name", pkg_name, "--version", "1.0-r1",
                  "--abi", "bionic", "--license", "MIT",
                  "--license-file", "share/licenses/%s/LICENSE" % pkg_name,
                  "--no-check-elf", "--provides", pkg_name])
            dest = repo / "pool" / pkg_name
            dest.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(out, dest / out.name)
        _run([sys.executable, str(BPKG), "index", "--repo", str(repo),
              "--channel", "stable", "--arch", "arm64-v8a", "--abi", "bionic",
              "--sign-key", str(keys / "collision-test-private.pem"), "--no-check-elf"])
        return repo, keys / "collision-test-public.pem"

    def test_file_conflict_hard_fails(self):
        repo, pub = self._collision_repo()
        self.env["BPM_PUBKEY"] = str(pub)
        self.configure("file://" + str(repo))
        self.run_bpm("update")
        self.run_bpm("install", "alpha")
        result = self.run_bpm("install", "beta", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("file conflict", result.stderr)
        self.assertIn("bin/shared", result.stderr)
        # alpha must remain intact and beta uninstalled
        self.assertEqual(self.run_bpm("list").stdout.split(), ["alpha"])
        self.assertIn("from-alpha", (self.prefix / "bin" / "shared").read_text())

    def test_remove_refuses_shared_file(self):
        # Seed DB claiming a shared file owned by two pkgs; removing one
        # must not delete the file the other still lists.
        db_path = self.prefix / "var" / "lib" / "bpm" / "db.json"
        db_path.parent.mkdir(parents=True, exist_ok=True)
        shared = self.prefix / "bin" / "shared"
        shared.parent.mkdir(parents=True, exist_ok=True)
        shared.write_text("keep-me")
        db = {"format": 1, "packages": {
            "alpha": {"version": "1.0-r1", "abi": "bionic", "arch": "arm64-v8a",
                      "sha256": "0" * 64, "payload_sha256": "1" * 64, "license": "MIT",
                      "installed_at": "1970-01-01T00:00:00Z",
                      "files": ["bin/shared"], "depends": [], "provides": ["alpha"],
                      "conflicts": []},
            "beta": {"version": "1.0-r1", "abi": "bionic", "arch": "arm64-v8a",
                     "sha256": "0" * 64, "payload_sha256": "1" * 64, "license": "MIT",
                     "installed_at": "1970-01-01T00:00:00Z",
                     "files": ["bin/shared"], "depends": [], "provides": ["beta"],
                     "conflicts": []}}}
        db_path.write_text(json.dumps(db))
        result = self.run_bpm("remove", "alpha", check=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("shared", result.stderr)
        self.assertTrue(shared.is_file())

    def test_verify_and_remove_handle_spaced_filenames(self):
        # Regression (device 0.12.36 fn-verify FAIL): cmake ships
        # help docs with spaces ("Visual Studio 10 2010.rst").
        # Word-splitting loops turned each into bogus sub-paths,
        # so verify reported phantom missing files and remove
        # never deleted the real ones.
        db_path = self.prefix / "var" / "lib" / "bpm" / "db.json"
        db_path.parent.mkdir(parents=True, exist_ok=True)
        spaced_rel = "share/doc/Visual Studio 10 2010.rst"
        spaced = self.prefix / spaced_rel
        spaced.parent.mkdir(parents=True, exist_ok=True)
        spaced.write_text("doc")
        plain = self.prefix / "bin" / "spacedtool"
        plain.parent.mkdir(parents=True, exist_ok=True)
        plain.write_text("tool")
        db = {"format": 1, "packages": {
            "spaced": {"version": "1.0-r1", "abi": "bionic", "arch": "arm64-v8a",
                       "sha256": "0" * 64, "payload_sha256": "1" * 64, "license": "MIT",
                       "installed_at": "1970-01-01T00:00:00Z",
                       "files": [spaced_rel, "bin/spacedtool"], "depends": [],
                       "provides": ["spaced"], "conflicts": []}}}
        db_path.write_text(json.dumps(db))
        ver = self.run_bpm("verify")
        self.assertEqual(0, ver.returncode, ver.stdout + ver.stderr)
        self.assertIn("verify ok", ver.stdout)
        rem = self.run_bpm("remove", "spaced")
        self.assertEqual(0, rem.returncode, rem.stdout + rem.stderr)
        self.assertFalse(spaced.exists())
        self.assertFalse(plain.exists())
        self.assertNotIn("spaced", self.run_bpm("list").stdout.split())

    def test_install_many_files_package(self):
        # Regression (device 0.12.38, cmake reinstall):
        # --argjson files argv exceeded the 128KB single-arg kernel
        # limit (MAX_ARG_STRLEN) -> "Argument list too long",
        # journal rollback left the package uninstalled.
        self.configure("file://" + str(self.source_repo))
        self.env["BPM_PUBKEY"] = str(self.pubkey)
        self.run_bpm("update")
        result = self.run_bpm("install", "manyfiles")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("installed manyfiles", result.stdout)
        db_path = self.prefix / "var" / "lib" / "bpm" / "db.json"
        db = json.loads(db_path.read_text())
        files = db["packages"]["manyfiles"]["files"]
        self.assertGreater(len(files), 3000)
        big = self.prefix / "share" / "manyfiles" / "file-3299-with-a-fairly-long-name.rst"
        self.assertTrue(big.is_file())
        ver = self.run_bpm("verify")
        self.assertEqual(0, ver.returncode, ver.stdout + ver.stderr)
        rem = self.run_bpm("remove", "manyfiles")
        self.assertEqual(0, rem.returncode, rem.stdout + rem.stderr)
        self.assertFalse(big.exists())

    def test_clean_removes_cache(self):
        self.run_bpm("version")
        cache = self.bpm_home / "cache"
        cache.mkdir(parents=True, exist_ok=True)
        junk = cache / "junk-1.0-r1.bpkg"
        junk.write_bytes(b"junk")
        result = self.run_bpm("clean")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertFalse(junk.exists())
        self.assertTrue(cache.is_dir())


if __name__ == "__main__":
    unittest.main()
