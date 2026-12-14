#!/usr/bin/env python3
import contextlib
import io
import tempfile
import unittest
from pathlib import Path

import bpkg
import build_recipe


class BuildRecipeTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.base = Path(self.temporary.name)
        self.recipe = Path(__file__).resolve().parents[1] / "packages" / "_smoke" / "recipe.sh"

    def tearDown(self):
        self.temporary.cleanup()

    def run_recipe(self, *args):
        stdout = io.StringIO()
        stderr = io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = build_recipe.main([str(arg) for arg in args])
        return code, stdout.getvalue(), stderr.getvalue()

    def test_smoke_recipe_builds_package(self):
        repo = self.base / "repo"
        code, _, error = self.run_recipe(self.recipe, "--repo", repo)
        self.assertEqual(0, code, error)
        package = repo / "pool" / "bionicshell-smoke" / (
            "bionicshell-smoke-1.0-arm64-v8a-bionic.bpkg")
        manifest = bpkg.verify_package(package)
        self.assertEqual("bionicshell-smoke", manifest["name"])
        self.assertEqual(["bin/bionicshell-smoke",
                          "share/licenses/bionicshell-smoke/LICENSE"],
                         manifest["files"])

    def _repo_with_bootstrap(self):
        """Copy bootstrap pool .bpkg deps so recipes can extract them (curl pattern)."""
        import shutil as _shutil
        src_root = Path(__file__).resolve().parents[1]
        repo = self.base / "repo"
        for name in ("openssl", "openssl-dev", "zlib", "ca-certificates"):
            src_pool = src_root / "app" / "src" / "main" / "assets" / "bootstrap" / "pool" / name
            if not src_pool.is_dir():
                src_pool = src_root / "repo" / "pool" / name
            if src_pool.is_dir():
                _shutil.copytree(src_pool, repo / "pool" / name, dirs_exist_ok=True)
        return repo

    def test_git_recipe_builds_package(self):
        repo = self._repo_with_bootstrap()
        recipe = Path(__file__).resolve().parents[1] / "packages" / "git" / "recipe.sh"
        code, _, error = self.run_recipe(recipe, "--repo", repo)
        self.assertEqual(0, code, error)
        package = repo / "pool" / "git" / "git-2.56.1-r1-arm64-v8a-bionic.bpkg"
        self.assertTrue(package.is_file(), "expected %s" % package)
        manifest = bpkg.verify_package(package)
        self.assertEqual("git", manifest["name"])
        self.assertEqual("bionic", manifest["abi"])
        self.assertIn("share/licenses/git/COPYING", manifest["files"])
        self.assertIn("bin/git", manifest["files"])

    def test_openssh_recipe_builds_package(self):
        repo = self._repo_with_bootstrap()
        recipe = Path(__file__).resolve().parents[1] / "packages" / "openssh" / "recipe.sh"
        code, _, error = self.run_recipe(recipe, "--repo", repo)
        self.assertEqual(0, code, error)
        package = repo / "pool" / "openssh" / "openssh-10.6p2-r1-arm64-v8a-bionic.bpkg"
        self.assertTrue(package.is_file(), "expected %s" % package)
        manifest = bpkg.verify_package(package)
        self.assertEqual("openssh", manifest["name"])
        self.assertEqual("bionic", manifest["abi"])
        self.assertIn("share/licenses/openssh/LICENSE", manifest["files"])
        self.assertIn("bin/ssh", manifest["files"])

    def test_missing_recipe_is_rejected(self):
        with self.assertRaises(build_recipe.RecipeError):
            self.run_recipe(self.base / "missing.sh", "--repo", self.base / "repo")


if __name__ == "__main__":
    unittest.main()
