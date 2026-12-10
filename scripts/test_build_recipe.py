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

    def test_missing_recipe_is_rejected(self):
        with self.assertRaises(build_recipe.RecipeError):
            self.run_recipe(self.base / "missing.sh", "--repo", self.base / "repo")


if __name__ == "__main__":
    unittest.main()
