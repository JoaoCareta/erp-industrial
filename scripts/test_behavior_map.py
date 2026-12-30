"""Conferência do mapa de comportamento contra o retrato, o menu e os relatórios de teste."""
import tempfile
import unittest
from pathlib import Path

from behavior_map import check, write

PORTRAIT = """\
route|GET /api/units/{plant}/stock/materials|erp.stock.StockController#materials|auth=RequiresAction:stock.open|unit=STOCK
permission|stock.open
event|erp.stock.application.MaterialPosted
"""
MENU = 'export const menu: Entry[] = [\n  { page: "stock", label: "Estoque", action: "stock.read", managed: "stock.unit" },\n];\n'
STOCK = """\
# Estoque

## Telas e ações

| Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova |
|---|---|---|---|---|
| Estoque › extrato | Abre o menu | `GET /api/units/{plant}/stock/materials` | `stock.open` | `stock.test.tsx › as três abas` |

## Rotas

| Rota | Autorização | O que faz e regras | Prova |
|---|---|---|---|
| `GET  /api/units/{plant}/stock/materials` | `stock.open` | Lista. | `StockTest#lists()`; `stock.spec.ts › inventário` |

## Regras de negócio

| Regra | Erro e mensagem | Prova |
|---|---|---|
| Quantidade positiva | 400 | `StockTest#rejects()` |

## Fatos publicados

| Fato | Quando | Quem consome | Prova |
|---|---|---|---|
| `MaterialPosted(plant, materialId)` | Entrada | `PlantChangeRelay` | `StockTest#lists()` |
"""
ACCESS = """\
# Acesso

## Regras de negócio

| Módulo | Ações | Campos protegidos |
|---|---|---|
| Estoque | `stock.open` Consultar | — |
"""
GRADLE = """\
<testsuite name="erp.stock.StockTest">
  <testcase name="lists()" classname="erp.stock.StockTest"/>
  <testcase name="rejects()" classname="erp.stock.StockTest"/>
</testsuite>
"""
VITEST = """\
<testsuites><testsuite name="tests/stock/stock.test.tsx">
  <testcase classname="tests/stock/stock.test.tsx" name="Estoque &gt; as três abas"/>
</testsuite></testsuites>
"""
PLAYWRIGHT = """\
<testsuites><testsuite name="stock.spec.ts">
  <testcase name="inventário" classname="stock.spec.ts"/>
</testsuite></testsuites>
"""


class BehaviorMapTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.files = {
            "settings.gradle.kts": 'rootProject.name = "erp-industrial"',
            "erp/app/src/test/resources/contract/system-portrait.txt": PORTRAIT,
            "frontend/packages/app/src/menu.ts": MENU,
            "docs/comportamento/estoque.md": STOCK,
            "docs/comportamento/acesso.md": ACCESS,
            "docs/comportamento/README.md": "`GET /api/units/{plant}/stock/materials` **sem prova**",
            "docs/comportamento/telas-producao.md": "| Tela | Prova |\n|---|---|\n| Estoque | **sem prova** |\n",
            "build/test-results/test/TEST-erp.stock.StockTest.xml": GRADLE,
            "reports/ui.xml": VITEST,
            "reports/journeys.xml": PLAYWRIGHT,
        }

    def gaps(self):
        for name, text in self.files.items():
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
        return check(self.root)

    def test_complete_map_passes(self):
        self.assertEqual(self.gaps(), [])

    def test_route_without_a_row_fails(self):
        self.files["erp/app/src/test/resources/contract/system-portrait.txt"] += (
            "route|PUT /api/units/{plant}/stock/materials/{materialId}/receipts/{requestId}|x.C#m|auth=-|unit=-\n")
        self.assertEqual(self.gaps(), [
            "rota PUT /api/units/{plant}/stock/materials/{materialId}/receipts/{requestId}: em nenhum arquivo do mapa"])

    def test_route_in_two_files_fails(self):
        self.files["docs/comportamento/producao.md"] = STOCK.replace("Estoque", "Produção")
        gaps = self.gaps()
        self.assertIn("rota GET /api/units/{plant}/stock/materials: em mais de um arquivo (estoque.md, producao.md)", gaps)
        self.assertIn("fato MaterialPosted: em mais de um arquivo (estoque.md, producao.md)", gaps)

    def test_proof_that_failed_fails(self):
        self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"] = GRADLE.replace(
            '"rejects()" classname="erp.stock.StockTest"/>',
            '"rejects()" classname="erp.stock.StockTest"><failure message="x"/></testcase>')
        self.assertEqual(self.gaps(), ["estoque.md:19: prova não aprovada (falhou): StockTest#rejects()"])

    def test_skipped_proof_fails(self):
        self.files["reports/journeys.xml"] = PLAYWRIGHT.replace('classname="stock.spec.ts"/>', 'classname="stock.spec.ts"><skipped/></testcase>')
        self.assertEqual(self.gaps(), ["estoque.md:13: prova não aprovada (pulada): stock.spec.ts › inventário"])

    def test_proof_skipped_in_one_run_and_passed_in_another_passes(self):
        # O ensaio de upgrade roda o teste com o banco preparado; a suíte inteira o pula depois.
        self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"] = GRADLE.replace(
            '"rejects()" classname="erp.stock.StockTest"/>',
            '"rejects()" classname="erp.stock.StockTest"><skipped/></testcase>')
        self.files["reports/upgrade.xml"] = GRADLE
        self.assertEqual(self.gaps(), [])

    def test_missing_proof_fails(self):
        self.files["docs/comportamento/estoque.md"] = STOCK.replace("`StockTest#rejects()`", "**sem prova**").replace(
            "`stock.test.tsx › as três abas`", "`stock.test.tsx › outra coisa`")
        self.assertEqual(self.gaps(), [
            "estoque.md:7: prova não aprovada (ausente): stock.test.tsx › outra coisa",
            "estoque.md:19: item sem prova: Quantidade positiva",
        ])

    def test_permission_fact_and_page_must_be_mapped(self):
        self.files["erp/app/src/test/resources/contract/system-portrait.txt"] += "permission|stock.write\nevent|OpeningCostChanged\n"
        self.files["frontend/packages/app/src/menu.ts"] = MENU.replace("];", '  { page: "kanban", label: "Kanban" },\n];')
        self.assertEqual(self.gaps(), [
            "fato OpeningCostChanged: em nenhum arquivo do mapa",
            "permissão stock.write: em nenhum arquivo do mapa",
            "página kanban (Kanban): em nenhum arquivo do mapa",
        ])

    def test_write_adds_new_routes_and_facts_to_their_context_and_lists_the_rest(self):
        self.files["erp/app/src/test/resources/contract/system-portrait.txt"] += (
            "route|DELETE /api/units/{plant}/stock/materials/{id}|erp.stock.adapters.web.StockController#remove|auth=-|unit=-\n"
            "route|GET /api/health|org.springframework.Health#get|auth=-|unit=-\n"
            "event|erp.stock.api.MaterialRemoved\n"
            "permission|stock.write\n")
        self.files["docs/comportamento/plataforma.md"] = (
            "# Plataforma\n\n## Rotas\n\n| Rota | Autorização | O que faz e regras | Prova |\n|---|---|---|---|\n")
        # Sem relatório nenhum: o --write só lê o retrato, o menu e o mapa.
        del self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"]
        self.save()
        self.assertEqual(write(self.root), [
            "estoque.md: rota DELETE /api/units/{plant}/stock/materials/{id} (descreva e prove)",
            "plataforma.md: rota GET /api/health (descreva e prove)",
            "estoque.md: fato MaterialRemoved (descreva e prove)",
            "permissão stock.write: em nenhum arquivo do mapa",
        ])
        stock = (self.root / "docs/comportamento/estoque.md").read_text(encoding="utf-8")
        self.assertIn("`StockTest#lists()`; `stock.spec.ts › inventário` |\n"
                      "| `DELETE /api/units/{plant}/stock/materials/{id}` | **a descrever** | **a descrever** | **sem prova** |\n\n"
                      "## Regras de negócio", stock)
        self.assertIn("| `PlantChangeRelay` | `StockTest#lists()` |\n"
                      "| `MaterialRemoved` | **a descrever** | **a descrever** | **sem prova** |\n", stock)
        self.assertTrue((self.root / "docs/comportamento/plataforma.md").read_text(encoding="utf-8").endswith(
            "|---|---|---|---|\n| `GET /api/health` | **a descrever** | **a descrever** | **sem prova** |\n"))
        self.assertEqual(write(self.root), ["permissão stock.write: em nenhum arquivo do mapa"])

    def save(self):
        for name, text in self.files.items():
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8", newline="\n")

    def test_missing_portrait_is_reported(self):
        del self.files["erp/app/src/test/resources/contract/system-portrait.txt"]
        with self.assertRaisesRegex(SystemExit, "system-portrait.txt"):
            self.gaps()

    def test_no_gradle_report_fails(self):
        del self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"]
        with self.assertRaisesRegex(SystemExit, "JUnit"):
            self.gaps()


if __name__ == "__main__":
    unittest.main()
