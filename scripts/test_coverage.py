"""Provas de bloqueio independentes da cobertura efetiva do ERP."""
import unittest
from collections import defaultdict
import subprocess
import tempfile
from pathlib import Path
from unittest import mock
from coverage import CONTEXTS, MODULES, ROOT, changes, evaluate, executable, roots


class CoverageGateTest(unittest.TestCase):
    def test_new_lines_threshold_is_inclusive_even_for_small_changes(self):
        data = {roots[0]+"Example": {1: [1,1,0,0]} for roots in MODULES.values()}
        path = MODULES["frontend/engenharia"][0]+"Example"
        data[path] = {n: [int(n != 10),1,0,0] for n in range(1, 101)}
        selected = defaultdict(set, {path: set(range(1, 11))})
        self.assertEqual(evaluate(data, selected)[1], [])
        data[path][9][0] = 0
        self.assertEqual(evaluate(data, selected)[1], ["frontend/engenharia/alterado linhas: 8/10"])

    def test_single_module_and_diff(self):
        data = {p[0]+"Example": {1: [100,100,100,100], 2: [1,1,1,1]} for p in MODULES.values()}
        target = MODULES["backend/acesso"][0]+"Example"
        selected = defaultdict(set, {target: {2}})
        data[target][2] = [0,1,0,1]
        _, errors = evaluate(data,selected)
        self.assertEqual(len(errors), 2)
        self.assertTrue(all("alterado" in e for e in errors))
        data[target][1] = [100,100,80,100]
        self.assertIn("backend/acesso/total branches: 80/101",evaluate(data,selected)[1])
        del data[target]
        self.assertIn("Relatório ausente: backend/acesso",evaluate(data,selected)[1])

    def test_no_report_fails_every_module(self):
        errors = evaluate({}, None)[1]
        self.assertEqual(errors, ["Relatório ausente: " + module for module in MODULES])

    def test_context_follows_its_modules_once_split(self):
        with mock.patch("coverage.modules", return_value=[ROOT / "erp/app"]):
            self.assertEqual(roots(CONTEXTS["backend/estoque"]), ["erp/app/src/main/kotlin/erp/stock/"])
            self.assertEqual(roots(CONTEXTS["backend/fundacao"]), ["erp/app/src/main/kotlin/"])
        with mock.patch("coverage.modules", return_value=[ROOT / "erp/stock-api", ROOT / "erp/stock"]):
            self.assertEqual(roots(CONTEXTS["backend/estoque"]), ["erp/stock/src/main/kotlin/", "erp/stock-api/src/main/kotlin/"])
            self.assertEqual(roots(CONTEXTS["backend/fundacao"]), ["src/main/kotlin/erp/"])

    def test_deleted_files_add_no_changed_lines(self):
        diff = "\n".join(["diff --git a/old.kt b/old.kt", "--- a/old.kt", "+++ /dev/null", "@@ -1,2 +0,0 @@",
                          "--- a/new.kt", "+++ b/new.kt", "@@ -0,0 +1,2 @@"])
        with mock.patch.object(subprocess, "check_output", side_effect=[diff, ""]):
            self.assertEqual(dict(changes("base")), {"new.kt": {1, 2}})

    def test_base_must_be_a_ref_not_an_option(self):
        with mock.patch.object(subprocess, "check_output") as git:
            for base in ("--output=/tmp/x", "-p", "a b", "origin/master;rm"):
                with self.assertRaises(SystemExit):
                    changes(base)
            git.assert_not_called()

    def test_a_kotlin_file_with_only_abstract_interfaces_needs_no_report(self):
        port = "package a\n\n/** Grava = guarda. */\ninterface Port<T> : Other {\n    val name: String\n    fun find(id: Int): T?\n%s}\n"
        cases = {port % "": False, port % "    fun all(limit: Int = 5): List<T>\n": True, port % "    fun one() { find(1) }\n": True,
                 port % "" + "data class Row(val id: Int)\n": True, port % "" + "object Rows\n": True, "fun a() = 1\n": True}
        for text, expected in cases.items():
            with self.subTest(text), tempfile.TemporaryDirectory() as folder:
                file = Path(folder, "Ports.kt")
                file.write_text(text, encoding="utf8")
                self.assertEqual(executable(str(file)), expected)


if __name__ == "__main__":
    unittest.main()
