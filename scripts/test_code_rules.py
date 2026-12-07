"""Regras do SonarCloud que nem o detekt nem o ESLint cobrem, checadas antes do push."""
import ast
import re
import tempfile
import unittest
from pathlib import Path

from modules import build_files, main_roots

ROOT = Path(__file__).resolve().parent.parent
KERNEL = "platform/kernel"
# Constante do Kotlin (const ou val em maiúsculas) com valor numérico, BigDecimal("...") ou texto.
CONSTANT = re.compile(r'^\s*(?:(?:private|internal)\s+)?(?:const\s+)?val\s+([A-Z][A-Z0-9_]*)\s*(?::\s*[\w.?]+)?\s*=\s*(.+)$',
                      re.MULTILINE)
NUMBER = re.compile(r'^(?:BigDecimal\("(\d+)"\)|(\d[\d_]*)L?)$')
# Teto escrito à mão numa mensagem: "R$ 1 bilhão", "até 100 mil".
HAND_CAP = re.compile(r'"[^"\n]*(?:R\$\s*)?\d+\s*(?:mil|milhão|milhões|bilhão|bilhões)\b[^"\n]*"')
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


def constants(root):
    """(módulo, arquivo, nome, valor) de cada constante do código de produção."""
    found = []
    for main in main_roots(root):
        module = main.parent.parent.parent.relative_to(root).as_posix()
        for source in sorted(main.rglob("*.kt")):
            found += [(module, source.name, name, value.strip())
                      for name, value in CONSTANT.findall(source.read_text(encoding="utf-8"))]
    return found


def number(value):
    match = NUMBER.match(value)
    return int((match.group(1) or match.group(2)).replace("_", "")) if match else None


def duplicated_constants(found):
    """O mesmo nome de constante em dois módulos, ou um valor que repete um teto do kernel (`Caps`, `IN_CHUNK`)."""
    modules_by_name = {}
    for module, _, name, _ in found:
        modules_by_name.setdefault(name, set()).add(module)
    repeated = [f"{name} em {', '.join(sorted(modules))}" for name, modules in sorted(modules_by_name.items()) if len(modules) > 1]
    kernel = {number(value): name for module, _, name, value in found if module == KERNEL and number(value) and number(value) >= 1_000_000}
    copies = [f"{source}: {name} = {value} repete {kernel[number(value)]}" for module, source, name, value in found
              if module != KERNEL and number(value) in kernel]
    return repeated + copies


def hand_caps(root):
    """Mensagem com teto escrito à mão; o valor vem do `Caps` do kernel, que o escreve uma vez."""
    return [f"{source.name}: {match}" for main in main_roots(root) if not main.as_posix().startswith((root / KERNEL).as_posix())
            for source in sorted(main.rglob("*.kt")) for match in HAND_CAP.findall(source.read_text(encoding="utf-8"))]


def unexpected(rule, violations, root=ROOT):
    """Como o KnownDeviations do Kotlin: o que a regra acusou fora de harness/known-deviations.txt, mais a linha corrigida."""
    path = root / "harness/known-deviations.txt"
    lines = path.read_text(encoding="utf-8").splitlines() if path.is_file() else []
    known = {line.split("|", 1)[1] for line in lines if line.startswith(f"{rule}|")}
    return [v for v in violations if v not in known] + [f"corrigido, tire da lista: {rule}|{k}" for k in sorted(known - set(violations))]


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

    def test_constant_rules_catch_copies(self):
        found = [("platform/kernel", "Inputs.kt", "KITS", "1_000_000"), ("erp/stock", "Ledger.kt", "MAX", "50"),
                 ("platform/web", "Web.kt", "MAX", "45"), ("erp/sales", "Sale.kt", "KIT_LIMIT", "1_000_000"),
                 ("erp/costs", "Simulation.kt", "HOUR", "60.toBigDecimal()")]
        self.assertEqual(["MAX em erp/stock, platform/web", "Sale.kt: KIT_LIMIT = 1_000_000 repete KITS"], duplicated_constants(found))
        self.assertEqual(1000000000, number('BigDecimal("1000000000")'))
        self.assertEqual(['"Informe um preço, até R$ 1 bilhão"'], HAND_CAP.findall('ensure(ok) { "Informe um preço, até R$ 1 bilhão" }'))

    def test_constants_have_one_home_and_reuse_the_kernel(self):
        self.assertEqual([], unexpected("constantsHaveOneHome", duplicated_constants(constants(ROOT))))

    def test_caps_in_messages_come_from_the_kernel(self):
        self.assertEqual([], unexpected("capsComeFromTheKernel", hand_caps(ROOT)))

    def test_known_deviations_only_shrink(self):
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / "harness").mkdir()
            (Path(folder) / "harness/known-deviations.txt").write_text("r|antigo\nr|corrigido\n", encoding="utf-8")
            self.assertEqual(["novo", "corrigido, tire da lista: r|corrigido"], unexpected("r", ["antigo", "novo"], Path(folder)))

    def test_no_build_file_fails(self):
        with tempfile.TemporaryDirectory() as folder, self.assertRaises(SystemExit):
            build_files(Path(folder))


if __name__ == "__main__":
    unittest.main()
