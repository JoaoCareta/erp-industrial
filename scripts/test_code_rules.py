"""Regras do SonarCloud que nem o detekt nem o ESLint cobrem, checadas antes do push."""
import ast
import re
import tempfile
import unittest
from pathlib import Path

from modules import build_files

ROOT = Path(__file__).resolve().parent.parent
# python:S7494: dict()/list()/set() sobre um gerador vira compreensão.
BUILDERS = {"dict", "list", "set"}
# kotlin:S6624: versão de dependência mora no gradle/libs.versions.toml.
PINNED = re.compile(r'"[\w.-]+:[\w.-]+:\d[^"]*"')


def generator_builders(source):
    return [
        node.lineno
        for node in ast.walk(ast.parse(source))
        if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in BUILDERS
        and len(node.args) == 1 and isinstance(node.args[0], ast.GeneratorExp)
    ]


def pinned_versions(source):
    return [number for number, line in enumerate(source.splitlines(), 1) if PINNED.search(line)]


class Rules(unittest.TestCase):
    def test_rules_catch_the_old_code(self):
        self.assertEqual([1], generator_builders('props = dict(l.split("=", 1) for l in lines if "=" in l)'))
        self.assertEqual([], generator_builders('props = {k: v for k, v in (l.split("=", 1) for l in lines)}'))
        self.assertEqual([1], pinned_versions('    testImplementation("com.tngtech.archunit:archunit:1.4.1")'))
        self.assertEqual([], pinned_versions('    testImplementation(libs.archunit)'))

    def test_python_builds_collections_with_comprehensions(self):
        for path in sorted(ROOT.glob("scripts/**/*.py")):
            with self.subTest(path=path.name):
                self.assertEqual([], generator_builders(path.read_text(encoding="utf-8")))

    def test_gradle_dependency_versions_live_in_the_catalog(self):
        for path in build_files(ROOT):
            with self.subTest(path=path.name):
                self.assertEqual([], pinned_versions(path.read_text(encoding="utf-8")))

    def test_no_build_file_fails(self):
        with tempfile.TemporaryDirectory() as folder, self.assertRaises(SystemExit):
            build_files(Path(folder))


if __name__ == "__main__":
    unittest.main()
