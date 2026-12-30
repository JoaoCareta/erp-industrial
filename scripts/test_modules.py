"""A lista de módulos sai do settings e nenhum script do harness passa com entrada vazia."""
import tempfile
import unittest
from pathlib import Path

import acceptance
import catalog
import check_test_results
from modules import build_files, git_ref, junit_reports, lockfiles, main_roots, modules

PASSED = '<testsuite><testcase name="ok()" classname="erp.X"/></testsuite>'


class ModulesTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def write(self, name, text=""):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def test_base_accepts_a_commit_counted_from_another(self):
        for base in ("HEAD~1", "HEAD^", "origin/master", "b9f80029"):
            self.assertEqual(git_ref(base), base)

    def test_settings_without_include_is_the_root(self):
        self.write("settings.gradle.kts", 'rootProject.name = "erp-industrial"\n// include("velho")\n')
        self.assertEqual(modules(self.root), [self.root])

    def test_includes_become_folders(self):
        self.write("settings.gradle.kts", 'include(":platform:kernel", "erp:stock")\ninclude("erp:app")\n')
        for folder in ("platform/kernel", "erp/stock", "erp/app"):
            (self.root / folder).mkdir(parents=True)
        self.write("erp/stock/src/main/kotlin/erp/stock/A.kt")
        self.write("erp/stock/build/test-results/test/TEST-erp.stock.ATest.xml", PASSED)
        self.write("erp/stock/build.gradle.kts")
        self.write("erp/app/gradle.lockfile")
        self.assertEqual(modules(self.root), [self.root / "platform/kernel", self.root / "erp/stock", self.root / "erp/app"])
        self.assertEqual(main_roots(self.root), [self.root / "erp/stock/src/main/kotlin"])
        self.assertEqual(junit_reports(self.root), [self.root / "erp/stock/build/test-results/test/TEST-erp.stock.ATest.xml"])
        self.assertEqual(build_files(self.root), [self.root / "settings.gradle.kts", self.root / "erp/stock/build.gradle.kts"])
        self.assertEqual(lockfiles(self.root), [self.root / "erp/app/gradle.lockfile"])

    def test_listed_module_without_folder_fails(self):
        self.write("settings.gradle.kts", 'include("erp:stock")\n')
        with self.assertRaisesRegex(SystemExit, "erp/stock"):
            modules(self.root)

    def test_every_list_fails_when_empty(self):
        self.write("settings.gradle.kts")
        for listing in (main_roots, junit_reports, lockfiles):
            with self.subTest(listing=listing.__name__), self.assertRaises(SystemExit):
                listing(self.root)
        with self.assertRaises(SystemExit):
            build_files(self.root / "sem-settings")

    def test_scripts_fail_without_reports(self):
        self.write("settings.gradle.kts")
        with self.assertRaisesRegex(SystemExit, "JUnit"):
            acceptance.reconcile(self.root)
        with self.assertRaisesRegex(SystemExit, "lockfile"):
            catalog.check(self.root)
        with self.assertRaisesRegex(SystemExit, "Nenhum teste aprovado"):
            check_test_results.check([])
        self.write("TEST-skipped.xml", '<testsuite><testcase name="x()"><skipped/></testcase></testsuite>')
        with self.assertRaisesRegex(SystemExit, "Nenhum teste aprovado"):
            check_test_results.check([self.root / "TEST-skipped.xml"])
        self.assertEqual(check_test_results.check([self.root / "TEST-skipped.xml", self.write_passed()]), 1)

    def write_passed(self):
        self.write("TEST-passed.xml", PASSED)
        return self.root / "TEST-passed.xml"


if __name__ == "__main__":
    unittest.main()
