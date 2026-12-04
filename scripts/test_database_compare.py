"""Comparador de bancos do ADR 0011 sem servidor: normalização, assinatura dos dados e diferenças."""
import argparse
from datetime import datetime
from decimal import Decimal
import unittest

from database_compare import differences, is_history, local_path, name, normalize, signature


class DatabaseCompareTest(unittest.TestCase):
    def test_histories_of_every_flyway_module_stay_out(self):
        self.assertTrue(is_history("flyway_schema_history"))
        self.assertTrue(is_history("flyway_history_erp"))
        self.assertFalse(is_history("flyway_extra"))
        self.assertFalse(is_history("item"))

    def test_normalize_drops_the_database_name_and_layout(self):
        self.assertEqual("select `a` from `t`", normalize("select  `a`\n from `producao`.`t`", "producao"))

    def test_signature_ignores_order_but_counts_repeated_rows(self):
        rows = [(1, "a", Decimal("1.50")), (2, "b", None)]
        self.assertEqual(signature(rows), signature(list(reversed(rows))))
        self.assertEqual(3, signature(rows + rows[:1])[0])
        self.assertNotEqual(signature(rows)[1], signature(rows + rows[:1])[1])

    def test_signature_sees_precision_and_bytes(self):
        self.assertNotEqual(signature([(Decimal("1.5"),)]), signature([(Decimal("1.50"),)]))
        self.assertNotEqual(signature([(b"\x00",)]), signature([(b"\x01",)]))
        self.assertEqual(signature([(datetime(2026, 12, 4, 10, 0),)]), signature([(datetime(2026, 12, 4, 10, 0),)]))

    def test_differences_name_the_path_and_the_missing_side(self):
        left = {"item": {"rows": 2, "sha256": "x"}, "only_left": {}}
        right = {"item": {"rows": 3, "sha256": "x"}, "only_right": {}}
        self.assertEqual(["/item/rows: 2 != 3", "/only_left: só no primeiro", "/only_right: só no segundo"],
                         differences(left, right))
        self.assertEqual([], differences(left, left))

    def test_arguments_refuse_injection_and_paths_outside_the_repository(self):
        self.assertEqual("producao_2", name("producao_2"))
        for bad in ["a;b", "x' or '1", "a b", ""]:
            with self.assertRaises(argparse.ArgumentTypeError):
                name(bad)
        self.assertTrue(local_path("build/x.json").is_absolute())
        with self.assertRaises(argparse.ArgumentTypeError):
            local_path("../fora.json")


if __name__ == "__main__":
    unittest.main()
