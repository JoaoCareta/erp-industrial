"""Recusas do corte do ADR 0011 sem servidor: o destino precisa ser um banco novo com as baselines até as visões."""
import unittest

from cutover import copy, require_fresh_target


class Target:
    """Responde às consultas do require_fresh_target a partir de um estado descrito em dicionários."""

    def __init__(self, tables=None, histories=None, triggers=0, data=(), lock=1):
        self.tables = tables if tables is not None else ["item", "job_role"]
        self.histories = histories if histories is not None else {"flyway_history_platform": 2, "flyway_history_erp": 2}
        self.triggers, self.data, self.lock, self.result = triggers, set(data), lock, []

    def execute(self, sql, args=()):
        if "get_lock" in sql:
            self.result = [(self.lock,)]
        elif "from information_schema.tables" in sql and "BASE TABLE" in sql:
            self.result = [(t,) for t in sorted(self.tables)]
        elif "from information_schema.tables" in sql:
            self.result = [(t,) for t in self.tables + list(self.histories)]
        elif "max(cast(version" in sql:
            self.result = [(self.histories[sql.split("`")[1]],)]
        elif "information_schema.triggers" in sql:
            self.result = [(self.triggers,)]
        elif "select exists" in sql:
            self.result = [(int(sql.split("`")[1] in self.data),)]
        else:
            self.result = []

    def fetchall(self):
        return self.result

    def fetchone(self):
        return self.result[0]


SOURCE = ["item", "job_role"]


class CutoverTest(unittest.TestCase):
    def refuses(self, target, message):
        with self.assertRaises(ValueError) as error:
            require_fresh_target(target, SOURCE)
        self.assertIn(message, str(error.exception))

    def test_accepts_a_new_database_with_only_the_seeded_catalogs(self):
        require_fresh_target(Target(data={"job_role"}), SOURCE)

    def test_refuses_the_legacy_history(self):
        self.refuses(Target(histories={"flyway_schema_history": 1}), "histórico antigo")

    def test_refuses_baselines_short_of_or_past_the_views(self):
        self.refuses(Target(histories={"flyway_history_platform": 2, "flyway_history_erp": 1}), "encontrada V1")
        self.refuses(Target(histories={"flyway_history_platform": 3, "flyway_history_erp": 2}), "encontrada V3")

    def test_refuses_triggers_before_the_load(self):
        self.refuses(Target(triggers=5), "gatilhos")

    def test_refuses_different_tables(self):
        self.refuses(Target(tables=["item"]), "job_role")

    def test_refuses_data_outside_the_catalogs(self):
        self.refuses(Target(data={"item"}), "dados em item")

    def test_refuses_a_second_cut_on_the_same_target(self):
        with self.assertRaises(RuntimeError):
            copy(Target(), Target(lock=0))


if __name__ == "__main__":
    unittest.main()
