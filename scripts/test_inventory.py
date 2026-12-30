"""Conferência do inventário de testes contra os relatórios JUnit da execução."""
import json
import re
import tempfile
import unittest
from pathlib import Path

from acceptance import suites
from inventory import ON_DEMAND, ROOT, check, unraced, unrevised, updated

GRADLE = """\
<testsuite name="erp.stock.StockTest">
  <testcase name="lists()" classname="erp.stock.StockTest"/>
  <testcase name="rejects(String)[1]" classname="erp.stock.StockTest"/>
  <testcase name="rejects(String)[2]" classname="erp.stock.StockTest"/>
  <testcase name="saves()" classname="erp.stock.StoreTest"/>
</testsuite>
"""
SOURCE = '@Tag("unit")\n@Suppress("x")\ninternal class StockTest {\n}\n'
PLAYWRIGHT = """\
<testsuites><testsuite name="stock.spec.ts">
  <testcase name="inventário" classname="stock.spec.ts"/>
</testsuite></testsuites>
"""
INVENTORY = """\
e2e|stock.spec.ts#inventário
integration|erp.stock.StoreTest#saves
operations|stock.spec.ts#inventário
unit|erp.stock.StockTest#lists
unit|erp.stock.StockTest#rejects
"""


class TestInventoryTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.files = {
            "settings.gradle.kts": 'rootProject.name = "erp-industrial"',
            "src/test/kotlin/erp/stock/StockTest.kt": SOURCE,
            "build/test-results/test/TEST-erp.stock.StockTest.xml": GRADLE,
            "reports/journeys.xml": PLAYWRIGHT,
            "reports/operations.xml": PLAYWRIGHT,
            "docs/qa/modularizacao/testes.txt": INVENTORY,
        }

    def check(self):
        for name, text in self.files.items():
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
        return check(self.root)

    def test_same_tests_pass(self):
        self.assertEqual(self.check(), [])

    def test_missing_test_fails(self):
        self.files["reports/operations.xml"] = "<testsuites/>"
        self.assertEqual(self.check(), ["ausente: operations|stock.spec.ts#inventário"])

    def test_skipped_test_fails(self):
        self.files["reports/journeys.xml"] = PLAYWRIGHT.replace('classname="stock.spec.ts"/>', 'classname="stock.spec.ts"><skipped/></testcase>')
        self.assertEqual(self.check(), ["pulada: e2e|stock.spec.ts#inventário"])

    def test_without_reports_fails(self):
        del self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"]
        del self.files["reports/journeys.xml"]
        del self.files["reports/operations.xml"]
        with self.assertRaises(SystemExit):
            self.check()

    def test_without_inventory_fails(self):
        del self.files["docs/qa/modularizacao/testes.txt"]
        with self.assertRaisesRegex(SystemExit, "Inventário de testes ausente"):
            self.check()

    def test_new_test_outside_the_inventory_fails(self):
        self.files["reports/ui.xml"] = PLAYWRIGHT.replace("stock.spec.ts", "src/stock.test.tsx")
        self.assertEqual(self.check(), ["fora do inventário: ui|src/stock.test.tsx#inventário"])

    def test_new_skipped_test_fails_unless_it_runs_on_demand(self):
        # Novo e pulado, o teste não estava no inventário nem entre os aprovados, e ninguém o via.
        skipped = '<testcase name="{}()" classname="{}"><skipped/></testcase>'
        on_demand = [line.split("|")[1].split("#") for line in sorted(ON_DEMAND)]
        self.files["build/test-results/test/TEST-erp.NewTest.xml"] = (
            '<testsuite name="erp.NewTest">' + skipped.format("waits", "erp.NewTest")
            + "".join(skipped.format(name, owner) for owner, name in on_demand) + "</testsuite>")
        self.assertEqual(self.check(), ["pulada: integration|erp.NewTest#waits"])

    def test_skipped_in_one_run_and_passed_in_another_passes(self):
        # O ensaio de upgrade copia para reports/ o XML do teste que a suíte inteira pula depois.
        self.files["reports/upgrade-recent.xml"] = GRADLE
        self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"] = GRADLE.replace(
            'classname="erp.stock.StoreTest"/>', 'classname="erp.stock.StoreTest"><skipped/></testcase>')
        self.assertEqual(self.check(), [])

    def test_update_takes_this_run_and_keeps_classes_that_did_not_run(self):
        # Só a StockTest rodou: perdeu o rejects e ganhou o counts. A StoreTest e as specs, que não rodaram, ficam como estavam.
        self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"] = (
            '<testsuite name="erp.stock.StockTest">\n'
            '  <testcase name="lists()" classname="erp.stock.StockTest"/>\n'
            '  <testcase name="counts()" classname="erp.stock.StockTest"/>\n</testsuite>\n')
        del self.files["reports/journeys.xml"]
        del self.files["reports/operations.xml"]
        self.check()
        self.assertEqual(updated(self.root), [
            "e2e|stock.spec.ts#inventário",
            "integration|erp.stock.StoreTest#saves",
            "operations|stock.spec.ts#inventário",
            "unit|erp.stock.StockTest#counts",
            "unit|erp.stock.StockTest#lists",
        ])

    def test_update_keeps_a_test_skipped_in_this_run(self):
        self.files["build/test-results/test/TEST-erp.stock.StockTest.xml"] = GRADLE.replace(
            'name="lists()" classname="erp.stock.StockTest"/>', 'name="lists()" classname="erp.stock.StockTest"><skipped/></testcase>')
        self.check()
        self.assertEqual(updated(self.root), INVENTORY.splitlines())


RACE = '''\
class SaleTest {
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}", "PUT /api/units/{plant}/sales/{id}/cancellation")
    fun twoSalesWithTheSameKey() = Unit

    @Test
    @Races("DELETE /api/units/{plant}/sales/{id}")
    fun notTagged() = Unit
}
'''
OPENAPI = '{"paths": {"/api/units/{plant}/sales/{id}": {"get": {}, "put": {}, "delete": {}}, ' \
          '"/api/units/{plant}/sales/{id}/cancellation": {"put": {}}}}'


class CommandRaceTest(unittest.TestCase):
    def unraced(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            files = {"settings.gradle.kts": 'include(":erp:sales")', "erp/sales/src/test/kotlin/SaleTest.kt": RACE,
                     "docs/openapi.json": OPENAPI}
            for name, text in files.items():
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                (root / name).write_text(text, encoding="utf-8")
            return unraced(root)

    def test_command_without_concurrency_test_fails(self):
        # O DELETE só aparece num teste sem a tag; o GET não é comando.
        self.assertEqual(["DELETE /api/units/{plant}/sales/{id}"], self.unraced())

    def test_every_command_of_the_repository_races(self):
        self.assertEqual([], unraced(ROOT))


def editing(schema):
    return {"put": {"requestBody": {"content": {"application/json": {"schema": schema}}}}, "delete": {}}


class EditRevisionTest(unittest.TestCase):
    """editsCarryTheRevision: a edição de um cadastro leva a revisão que a tela mostrava."""

    def unrevised(self, paths):
        revised = {"properties": {"name": {}, "revision": {}}}
        schemas = {"Name": {"properties": {"name": {}}}, "Revised": revised,
                   "Whole": {"allOf": [{"$ref": "#/components/schemas/Name"}, {"$ref": "#/components/schemas/Revised"}]}}
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "docs").mkdir()
            (root / "docs/openapi.json").write_text(
                json.dumps({"paths": paths, "components": {"schemas": schemas}}), encoding="utf-8")
            return unrevised(root)

    def test_edit_without_revision_fails(self):
        paths = {"/api/teams/{id}": editing({"$ref": "#/components/schemas/Name"}), "/api/tags/{id}": {"put": {}, "delete": {}}}
        self.assertEqual(["PUT /api/tags/{id}", "PUT /api/teams/{id}"], self.unrevised(paths))

    def test_revision_counts_wherever_the_body_declares_it(self):
        inline = {"properties": {"revision": {}}}
        named = [{"$ref": f"#/components/schemas/{name}"} for name in ("Revised", "Whole")]
        paths = {f"/api/{index}/{{id}}": editing(schema) for index, schema in enumerate([inline, *named])}
        self.assertEqual([], self.unrevised(paths))

    def test_entry_by_command_key_and_single_value_are_not_edits(self):
        paths = {"/api/starts/{requestId}": editing({}), "/api/prices/{material}": {"put": {}}}
        self.assertEqual([], self.unrevised(paths))

    def test_deactivated_record_without_delete_is_an_edit(self):
        def put(*fields):
            schema = {"properties": dict.fromkeys(fields, {})}
            return {"put": {"requestBody": {"content": {"application/json": {"schema": schema}}}}}
        paths = {"/api/tools/{id}": put("name", "active"), "/api/molds/{id}": put("name", "active", "revision")}
        self.assertEqual(["PUT /api/tools/{id}"], self.unrevised(paths))

    def test_patch_with_the_whole_form_is_an_edit(self):
        def patch(**body):
            schema = {"properties": {"name": {}, "active": {}}, **body}
            return {"patch": {"requestBody": {"content": {"application/json": {"schema": schema}}}}}
        paths = {"/api/tools/{id}": patch(required=["name", "active"]), "/api/channels/{id}": patch(minProperties=1)}
        self.assertEqual(["PATCH /api/tools/{id}"], self.unrevised(paths))

    def test_every_acceptance_scenario_is_a_test_of_the_repository(self):
        """O cenário renomeado reprova aqui, e não só na verificação final."""
        lines = (ROOT / "docs/qa/modularizacao/testes.txt").read_text(encoding="utf-8").splitlines()
        names = {line.partition("#")[2] for line in lines}
        expected = {re.sub(r"\(\w*\)$", "", name) for _, scenarios in suites.values() for name in scenarios}
        self.assertEqual([], sorted(expected - names))

    def test_every_edit_of_the_repository_carries_the_revision(self):
        self.assertEqual([], unrevised(ROOT))


if __name__ == "__main__":
    unittest.main()
