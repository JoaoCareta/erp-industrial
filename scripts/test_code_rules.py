"""Regras do SonarCloud que nem o detekt nem o ESLint cobrem, checadas antes do push."""
import ast
import re
import subprocess
from itertools import combinations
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
# Palavras de teto que não dizem o conceito: STAGE_NAME_MAX e STEP_NAME dividem NAME; CODE_MAX e NAME_MAX, só MAX.
LIMIT_WORDS = {"MAX", "MIN", "LIMIT", "SIZE", "LENGTH", "COUNT"}
# python:S7494: dict()/list()/set() sobre um gerador vira compreensão.
BUILDERS = {"dict", "list", "set"}
# kotlin:S6624: versão de dependência mora no gradle/libs.versions.toml.
PINNED = re.compile(r'"[\w.-]+:[\w.-]+:\d[^"]*"')
# Comentário que cala o SonarCloud: a correção mora no código (AGENTS.md, item 8). Montado em partes para não citar a si mesmo.
SILENCED = re.compile(r"\b" + "NO" + r"SONAR\b")
# Nulo no contrato: o OpenAPI 3.0.3 escreve `"nullable": true`; a lista de tipos é do 3.1.
TYPE_LIST = re.compile(r'"type"\s*:\s*\[')
# Arquivos rastreados que o SonarCloud analisa: o código, os scripts e a configuração.
ANALYZED = {".py", ".kt", ".kts", ".java", ".ts", ".tsx", ".js", ".mjs", ".cjs", ".ps1", ".sh", ".sql", ".yml", ".yaml", ".xml"}

# Comentário de cada linguagem. Os textos entre aspas são lidos e descartados, para `"MP-12"` e `"http://x"` não contarem.
TEXT = r'"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\''
SLASHED = re.compile(r'"""[\s\S]*?"""|' + TEXT + r"|`[^`]*`|(/\*[\s\S]*?\*/|//[^\n]*(?:\n[ \t]*//[^\n]*)*)")
HASHED = re.compile(r'("""[\s\S]*?""")|' + TEXT + r"|((?:(?<=\s)|^)#[^\n]*(?:\n[ \t]*#[^\n]*)*)", re.MULTILINE)
SLASH_FILES = {".kt", ".kts", ".java", ".ts", ".tsx", ".js", ".mjs", ".cjs", ".css"}
HASH_FILES = {".py", ".ps1", ".sh", ".yml", ".yaml", ".toml", ".properties"}
# Código de achado, de decisão de plano ou de seção de auditoria: uma letra e um número (o exemplo de cada um está no teste).
# `V9` é migração, e só conta como achado escrito `V09` ou depois de "varredura". ADR, OS e regra do Sonar têm outra forma.
FINDING = re.compile(r"\b(?:RAN|[A-UW-Z])\d{1,2}(?:-\d{1,3})?\b|\bV0\d\b|\bR\d[A-Z]+\d*\b|(?i:varredura)[\s*/#]+V\d|"
                     r"(?i:\bachado|\bdecisão|\bdecisões|\bcomposição,|\bauditoria)[\s*/#]+\d")
# Data de decisão, de pedido ou de validação: a história fica no ADR. "Até 28/12/2026", "medido em 17/12/2026" e "os pedidos com
# data de 05/12/2026" dizem outra coisa. Entre as palavras pode haver a quebra de linha do comentário.
WHO = r"(?:cliente|usuári[oa]|don[oa])"
GAP = r"[\s*/#]+"
DECIDED = re.compile(r"(?i:\b(?:decis(?:ão|ões)|validaç(?:ão|ões)|decidid[oa]s?|aprovad[oa]s?|pedid[oa]s?" + GAP + r"(?:d[aeo]|pel[ao])"
                     + GAP + WHO + "|" + WHO + GAP + r"pediu)\b)"
                     r"[^.;:()]{0,60}?\(?\b(?:[0-3]\d/[01]\d(?:/\d{4})?|\d{4}-\d\d-\d\d)\b")
# Comentário de documentação seguido de linha em branco ou de outro: não descreve nada. No Kotlin, é o `docsSitOnTheirDeclaration`.
LOOSE_DOC = re.compile(r"/\*\*(?:(?!\*/)[\s\S])*\*/[ \t]*\n[ \t]*(?=\n|/\*\*)")
# Teste cita o achado que ele prova; o código de produção explica a regra.
TEST_FILE = re.compile(r"/src/test(?:Fixtures)?/|/tests/|/e2e/|(?:^|/)test_|\.(?:test|spec)\.")


def generator_builders(source):
    return [
        node.lineno
        for node in ast.walk(ast.parse(source))
        if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in BUILDERS
        and len(node.args) == 1 and isinstance(node.args[0], ast.GeneratorExp)
    ]


def pinned_versions(source):
    return [number for number, line in enumerate(source.splitlines(), 1) if PINNED.search(line)]


def silenced(source):
    return [number for number, line in enumerate(source.splitlines(), 1) if SILENCED.search(line)]


def type_lists(contract):
    return [contract.count("\n", 0, found.start()) + 1 for found in TYPE_LIST.finditer(contract)]


def in_comments(pattern, source, suffix):
    """(linha, trecho) de cada ocorrência de [pattern] nos comentários."""
    found = []
    for match in (HASHED if suffix in HASH_FILES else SLASHED).finditer(source):
        for group in range(1, match.re.groups + 1):
            found += [(source.count("\n", 0, match.start(group) + code.start()) + 1, code.group())
                      for code in pattern.finditer(match.group(group) or "")]
    return found


def finding_codes(source, suffix):
    """Os códigos de achado nos comentários: quem lê o código não tem a lista de onde ele veio."""
    return in_comments(FINDING, source, suffix)


def decision_dates(source, suffix):
    """As datas de decisão nos comentários, também a que a quebra de linha separou da palavra."""
    return in_comments(DECIDED, source, suffix)


def loose_docs(source):
    return [source.count("\n", 0, found.start()) + 1 for found in LOOSE_DOC.finditer(source)]


def production_files(root):
    """O código de produção com comentário. A migração fica fora: o Flyway confere o conteúdo da publicada, e nem o comentário
    dela muda."""
    tracked = subprocess.run(["git", "ls-files"], cwd=root, capture_output=True, text=True, check=True).stdout.splitlines()
    return [root / name for name in tracked if Path(name).suffix in SLASH_FILES | HASH_FILES and not TEST_FILE.search(name)
            and (root / name).is_file()]


def mutation_runs_that_stop(source):
    """Comando do Pitest sem `--continue`: o primeiro módulo abaixo do piso deixaria os seguintes sem medida."""
    return [number for number, line in enumerate(source.splitlines(), 1)
            if "gradlew pitest" in line and "--continue" not in line]


def analyzed_files(root):
    tracked = subprocess.run(["git", "ls-files"], cwd=root, capture_output=True, text=True, check=True).stdout.splitlines()
    return [root / name for name in tracked if Path(name).suffix in ANALYZED and (root / name).is_file()]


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


def concept(name):
    return set(name.split("_")) - LIMIT_WORDS


def duplicated_constants(found):
    """O mesmo nome de constante em dois módulos, um valor que repete um teto do kernel (`Caps`, `IN_CHUNK`; abaixo de um
    milhão, só o comprimento com outro nome, como `SUPPLIER_LENGTH` = 160 contra `NAME`), ou o mesmo número com o mesmo
    conceito no nome em dois módulos (`STAGE_NAME_MAX` e `STEP_NAME`, 80): o teto mora num lugar só."""
    modules_by_name = {}
    for module, _, name, _ in found:
        modules_by_name.setdefault(name, set()).add(module)
    repeated = [f"{name} em {', '.join(sorted(modules))}" for name, modules in sorted(modules_by_name.items()) if len(modules) > 1]
    kernel = {number(value): name for module, _, name, value in found if module == KERNEL and number(value)}
    copies = [f"{source}: {name} = {value} repete {kernel[number(value)]}" for module, source, name, value in found
              if module != KERNEL and number(value) in kernel and (number(value) >= 1_000_000 or "LENGTH" in name.split("_"))]
    numeric = [(module, source, name, number(value)) for module, source, name, value in found if number(value)]
    twins = [f"{name_a} ({source_a}) e {name_b} ({source_b}) valem {value_a}"
             for (module_a, source_a, name_a, value_a), (module_b, source_b, name_b, value_b) in combinations(numeric, 2)
             if module_a != module_b and value_a == value_b and concept(name_a) & concept(name_b)]
    return repeated + copies + twins


def hand_caps(root):
    """Mensagem com teto escrito à mão; o valor vem do `Caps` do kernel, que o escreve uma vez."""
    return [f"{source.name}: {match}" for main in main_roots(root) if not main.as_posix().startswith((root / KERNEL).as_posix())
            for source in sorted(main.rglob("*.kt")) for match in HAND_CAP.findall(source.read_text(encoding="utf-8"))]


def missing_in_final_job(local, workflow):
    """Comandos soltos do fim do verify.ps1 que o job final não roda, com os mesmos argumentos. Os test_*.py ficam com o
    laço do job de scripts."""
    tail = local.split("if ($Stage -eq 'Operations') { return }")[1]
    job = workflow.split("\n  verify:\n")[1].split("\n  merged-release:\n")[0]
    commands = re.findall(r"^\s*(python scripts/(?!test_)\S+(?: --\S+)*)\s*$", tail, re.MULTILINE)
    return [command for command in commands if f"- run: {command}\n" not in job]


class Rules(unittest.TestCase):
    def test_rules_catch_the_old_code(self):
        self.assertEqual([1], generator_builders('props = dict(l.split("=", 1) for l in lines if "=" in l)'))
        self.assertEqual([], generator_builders('props = {k: v for k, v in (l.split("=", 1) for l in lines)}'))
        self.assertEqual([1], pinned_versions('    testImplementation("com.tngtech.archunit:archunit:1.4.1")'))
        self.assertEqual([], pinned_versions('    testImplementation(libs.archunit)'))
        self.assertEqual([1], silenced('url = "http://%s/api/ready" % host  # ' + "NO" + "SONAR loopback"))
        self.assertEqual([], silenced('url = urlunsplit(("http", host, "/api/ready", "", ""))'))
        self.assertEqual([1], type_lists('"next": {"type": ["string", "null"]}'))
        self.assertEqual([], type_lists('"next": {"type": "string", "nullable": true}'))
        self.assertEqual([1], mutation_runs_that_stop("      - run: ./gradlew pitest -PmutationThreshold=90"))
        self.assertEqual([], mutation_runs_that_stop("      - run: ./gradlew pitest --continue -PmutationThreshold=90"))

    def test_mutation_measures_every_module(self):
        workflow = (ROOT / ".github/workflows/mutation.yml").read_text(encoding="utf-8")
        self.assertIn("gradlew pitest", workflow)
        self.assertEqual([], mutation_runs_that_stop(workflow))

    def test_the_contract_writes_null_as_nullable(self):
        self.assertEqual([], type_lists((ROOT / "docs/openapi.json").read_text(encoding="utf-8")))

    def test_python_builds_collections_with_comprehensions(self):
        for path in sorted(ROOT.glob("scripts/**/*.py")):
            with self.subTest(path=path.name):
                self.assertEqual([], generator_builders(path.read_text(encoding="utf-8")))

    def test_sonar_is_never_silenced(self):
        for path in analyzed_files(ROOT):
            with self.subTest(path=path.relative_to(ROOT).as_posix()):
                self.assertEqual([], silenced(path.read_text(encoding="utf-8", errors="replace")))

    def test_finding_codes_are_caught_in_comments(self):
        wrong = {
            ".kt": ["/** O lote com a perda (terceiro dia, Q1-11). */", "// A1: a perda", "/**\n * vê (auditoria\n * 2.9)\n */",
                    "/** O limite (N4 e N9). */", "/** Só um (Decisão 5 do plano). */", "/* Varredura V21: o nome */"],
            ".tsx": ["{/* Revalidação R3AN03: travado */}", "// A última ação (V09).", "/** O terceiro (achado 8 do manual). */"],
            ".css": ["/* Revalidação RAN03: o nome */"],
            ".py": ["# P0.4: HTTPS", '"""Entrada (auditoria P3)."""'],
            ".ps1": ["# As baselines são imutáveis (M4)."],
        }
        for suffix, sources in wrong.items():
            for source in sources:
                with self.subTest(source=source):
                    self.assertNotEqual([], finding_codes(source, suffix))
        right = {
            ".kt": ["/** O saldo (ADR 0045), como a V14 o deixou; a OS-0001 e as compras até 30/12/2026. */", 'val code = "A1-46"',
                    "/** O SHA-256 do UTF-8, sem a auditoria. */"],
            ".tsx": ['const url = "http://x/A1-02"', "const T1 = `// R2-07`"],
            ".toml": ['# Plugins (kotlin:S6624)', 'item = "# P0.4"'],
        }
        for suffix, sources in right.items():
            for source in sources:
                with self.subTest(source=source):
                    self.assertEqual([], finding_codes(source, suffix))
        self.assertEqual([(2, "R2-07")], finding_codes("/**\n * tira (R2-07)\n */", ".kt"))

    def test_decision_dates_are_caught_in_comments(self):
        wrong = {
            ".kt": ["/** O extrato (pedido do cliente de 15/12/2026). */", "/** A sobra (ADR 0017; a sobra, decisão de 11/12). */",
                    "/**\n * O que cobre o lote (pedido do\n * cliente, 22/12).\n */", "// Vale um (decisão do\n// usuário em 10/12)"],
            ".tsx": ["{/* Não pisca (validação de 11/12/2026). */}"],
            ".css": ["/* Sem divisória (validação de 11/12/2026). */"],
            ".py": ["# Só o staging (pedido do\n# usuário, 28/12)", "# O cliente pediu em 22/12", "# Decidido em 30/12/2026",
                    "# Aprovado pelo usuário em 28/12", "# Vale um (decisão de 2026-12-30)", "# O pedido do cliente (22/12)"],
        }
        for suffix, sources in wrong.items():
            for source in sources:
                with self.subTest(source=source):
                    self.assertEqual(1, len(decision_dates(source, suffix)))
        right = {
            ".kt": ["/** As fichas gravadas até 28/12/2026. */", "// Medido em 17/12/2026: 40 ms",
                    'val text = "pedido de 15/12/2026"',
                    "/** O pedido do cliente. O dia sai como 05/12/2026. */", "/** A decisão do ADR 0017 (medido em 17/12/2026). */",
                    "/** Os pedidos com data de 05/12/2026 entram na semana. */", "/** O filtro do pedido, de 01/12 a 31/12. */"],
            ".tsx": ["// dd/mm/aaaa, como 05/12/2026"],
        }
        for suffix, sources in right.items():
            for source in sources:
                with self.subTest(source=source):
                    self.assertEqual([], decision_dates(source, suffix))

    def test_comments_leave_the_date_of_the_decision_to_the_adr(self):
        for path in production_files(ROOT):
            with self.subTest(path=path.relative_to(ROOT).as_posix()):
                self.assertEqual([], decision_dates(path.read_text(encoding="utf-8"), path.suffix))

    def test_front_docs_sit_on_their_declaration(self):
        self.assertEqual([1], loose_docs("/** O preço. */\n\nconst price = 1;\n"))
        self.assertEqual([2], loose_docs("\n/**\n * O preço.\n */\n/** A ficha. */\nconst sheet = 1;\n"))
        self.assertEqual([], loose_docs("/** O preço. */\nconst price = 1;\n\n/* Cabeçalho. */\n\n/** A ficha. */\nconst sheet = 1;\n"))
        # O `schema.d.ts` é gerado, com o cabeçalho da ferramenta.
        for path in analyzed_files(ROOT):
            if path.suffix in {".ts", ".tsx"} and path.name != "schema.d.ts":
                with self.subTest(path=path.relative_to(ROOT).as_posix()):
                    self.assertEqual([], loose_docs(path.read_text(encoding="utf-8")))

    def test_comments_explain_the_rule_and_not_the_finding(self):
        for path in production_files(ROOT):
            with self.subTest(path=path.relative_to(ROOT).as_posix()):
                self.assertEqual([], finding_codes(path.read_text(encoding="utf-8"), path.suffix))

    def test_gradle_dependency_versions_live_in_the_catalog(self):
        for path in build_files(ROOT):
            with self.subTest(path=path.name):
                self.assertEqual([], pinned_versions(path.read_text(encoding="utf-8")))

    def test_constant_rules_catch_copies(self):
        found = [("platform/kernel", "Inputs.kt", "KITS", "1_000_000"), ("erp/stock", "Ledger.kt", "MAX", "50"),
                 ("platform/web", "Web.kt", "MAX", "45"), ("erp/sales", "Sale.kt", "KIT_LIMIT", "1_000_000"),
                 ("erp/costs", "Simulation.kt", "HOUR", "60.toBigDecimal()")]
        self.assertEqual(["MAX em erp/stock, platform/web", "Sale.kt: KIT_LIMIT = 1_000_000 repete KITS"], duplicated_constants(found))
        twins = [("erp/costs", "StageRates.kt", "STAGE_NAME_MAX", "80"), ("erp/engineering", "Sheet.kt", "STEP_NAME", "80"),
                 ("erp/engineering", "Catalog.kt", "DIMENSION_MAX", "80"), ("erp/costs", "Simulation.kt", "CODE_MAX", "40"),
                 ("erp/engineering", "Catalog.kt", "NAME_MAX", "40")]
        self.assertEqual(["STAGE_NAME_MAX (StageRates.kt) e STEP_NAME (Sheet.kt) valem 80"], duplicated_constants(twins))
        renamed = [("platform/kernel", "Values.kt", "NAME", "160"), ("erp/purchasing", "Supplier.kt", "SUPPLIER_LENGTH", "160"),
                   ("erp/costs", "Simulation.kt", "SUPPLIERS", "160"), ("platform/access", "Administration.kt", "PASSWORD_MIN", "160")]
        self.assertEqual(["Supplier.kt: SUPPLIER_LENGTH = 160 repete NAME"], duplicated_constants(renamed))
        self.assertEqual(1000000000, number('BigDecimal("1000000000")'))
        self.assertEqual(['"Informe um preço, até R$ 1 bilhão"'], HAND_CAP.findall('ensure(ok) { "Informe um preço, até R$ 1 bilhão" }'))

    def test_constants_have_one_home_and_reuse_the_kernel(self):
        self.assertEqual([], duplicated_constants(constants(ROOT)))

    def test_caps_in_messages_come_from_the_kernel(self):
        self.assertEqual([], hand_caps(ROOT))

    def test_the_final_job_runs_what_the_local_verify_runs(self):
        local = (ROOT / "scripts/verify.ps1").read_text(encoding="utf-8")
        scripts = set(re.findall(r"python (scripts/\w+\.py)", local.split("if ($Stage -eq 'Operations') { return }")[1]))
        workflow = (ROOT / ".github/workflows/verify.yml").read_text(encoding="utf-8")
        self.assertIn("scripts/acceptance.py", scripts)
        self.assertEqual([], sorted(script for script in scripts if f" python {script}" not in workflow))
        self.assertEqual([], missing_in_final_job(local, workflow))
        without_check = workflow.replace("inventory.py --check", "inventory.py")
        self.assertEqual(["python scripts/inventory.py --check"], missing_in_final_job(local, without_check))

    def test_ai_review_without_the_key_warns_on_the_pull_request(self):
        workflow = (ROOT / ".github/workflows/ai-review.yml").read_text(encoding="utf-8")
        self.assertIn("::warning", workflow)
        self.assertIn("gh pr comment", workflow.split("if: env.ANTHROPIC_API_KEY != ''")[0])

    def test_no_build_file_fails(self):
        with tempfile.TemporaryDirectory() as folder, self.assertRaises(SystemExit):
            build_files(Path(folder))


if __name__ == "__main__":
    unittest.main()
