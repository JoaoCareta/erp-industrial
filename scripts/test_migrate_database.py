"""Checks for representations that change between the two database drivers."""
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import TestCase, main
from uuid import UUID

from argparse import ArgumentTypeError
from unittest.mock import Mock, patch
from migrate_database import BOOTSTRAP, column_value, configured_host, endpoint_host, endpoint_name, endpoint_port, require_empty_stock_target, signature


def migration_versions(directory):
    scripts = Path(__file__).resolve().parents[1] / "src/main/resources/db" / directory
    return sorted(int(path.name.split("__")[0][1:]) for path in scripts.glob("V*.sql"))


class TransferTest(TestCase):
    def test_transfer_accepts_each_released_core_schema_and_its_repeat(self):
        versions = migration_versions("migration")
        for length in range(versions.index(5) + 1, len(versions) + 1):
            with self.subTest(version=versions[length - 1]):
                cursor = Mock()
                cursor.fetchall.return_value = [(str(v), 1) for v in versions[:length]]
                cursor.fetchone.return_value = None
                require_empty_stock_target(cursor)
                require_empty_stock_target(cursor)

    def test_transfer_rejects_each_demo_migration_on_top_of_the_current_core_schema(self):
        core = migration_versions("migration")
        for demo in migration_versions("demo"):
            with self.subTest(demo=demo):
                cursor = Mock()
                cursor.fetchall.return_value = [(str(v), 1) for v in [*core, demo]]
                cursor.fetchone.return_value = None
                with self.assertRaisesRegex(ValueError, "Unsupported Flyway history"):
                    require_empty_stock_target(cursor)

    def test_transfer_refuses_to_replace_a_factory_calendar_after_cutover(self):
        cursor = Mock()
        cursor.fetchall.return_value = [(str(v), 1) for v in migration_versions("migration")]
        cursor.fetchone.side_effect = lambda: (1,) if "from plant_calendar " in cursor.execute.call_args.args[0] else None
        with self.assertRaisesRegex(ValueError, "already contains plant calendars"):
            require_empty_stock_target(cursor)

    def test_transfer_preserves_commercial_channel_settings(self):
        cursor = Mock()
        cursor.fetchall.return_value = [(str(v), 1) for v in migration_versions("migration")]
        cursor.fetchone.side_effect = lambda: (1,) if "from sales_channel " in cursor.execute.call_args.args[0] else None
        with self.assertRaisesRegex(ValueError, "already contains sales channels"):
            require_empty_stock_target(cursor)

    def test_transfer_preserves_post_cutover_data_and_access_decisions(self):
        core = migration_versions("migration")
        for version, query, message in (
            (49, "from item_photo ", "already contains item photos"),
            (50, "from item where is_subproduct", "already contains subproduct classifications"),
            (51, "from user_policy ", "already contains directory changes"),
            (53, "from publication where actor_issuer", "already contains publication author identities"),
        ):
            with self.subTest(version=version):
                cursor = Mock()
                cursor.fetchall.return_value = [(str(v), 1) for v in core if v <= version]
                cursor.fetchone.side_effect = lambda query=query, cursor=cursor: (1,) if query in cursor.execute.call_args.args[0] else None
                with self.assertRaisesRegex(ValueError, message):
                    require_empty_stock_target(cursor)

    def test_transfer_rejects_incomplete_demo_unknown_and_failed_target_histories(self):
        for tail in ([("9", 1)], [("3", 1)], [("999", 1)], [("7", 0)], [("7", 1), ("7", 1)]):
            with self.subTest(tail=tail):
                cursor = Mock()
                cursor.fetchall.return_value = [("1", 1), ("2", 1), ("5", 1), *tail]
                cursor.fetchone.return_value = None
                with self.assertRaisesRegex(ValueError, "Unsupported Flyway history"):
                    require_empty_stock_target(cursor)

    def test_transfer_refuses_a_recorded_operational_decision_without_a_current_grant(self):
        cursor = Mock()
        cursor.fetchall.return_value = [(v, 1) for v in "1 2 5 7 9 10 12 13 15 17 19 21 23 25 27 29".split()]
        cursor.fetchone.side_effect = lambda: (1,) if "from operational_decision " in cursor.execute.call_args.args[0] else None
        with self.assertRaisesRegex(ValueError, "already contains operational decisions"):
            require_empty_stock_target(cursor)

    def test_transfer_rejects_a_target_with_orders_even_before_inventory(self):
        cursor = Mock()
        cursor.fetchall.return_value = [(v, 1) for v in ("1", "2", "5", "7", "9", "10", "12", "13", "15")]
        cursor.fetchone.side_effect = [None, (1,)]
        with self.assertRaisesRegex(ValueError, "already contains production orders"):
            require_empty_stock_target(cursor)
        cursor.fetchone.side_effect = [None, None]
        require_empty_stock_target(cursor)

    def test_transfer_preserves_operational_stock_on_a_migrated_target(self):
        cursor = Mock()
        cursor.fetchall.return_value = [(v, 1) for v in ("1", "2", "5", "7")]
        cursor.fetchone.return_value = (1,)
        with self.assertRaisesRegex(ValueError, "already contains stock"):
            require_empty_stock_target(cursor)
        cursor.fetchone.return_value = None
        require_empty_stock_target(cursor)
        cursor.fetchall.return_value = [(v, 1) for v in ("1", "2", "5")]
        cursor.reset_mock()
        require_empty_stock_target(cursor)
        cursor.fetchone.assert_not_called()

    @patch.dict("os.environ", {"ERP_TARGET_HOST": "maria.internal"})
    def test_cli_cannot_redirect_credentials_to_another_host(self):
        self.assertEqual(configured_host("target", "maria.internal"), "maria.internal")
        with self.assertRaises(ValueError):
            configured_host("target", "other.internal")

    def test_connection_arguments_allow_only_one_endpoint(self):
        for host in ("db.example.test", "127.0.0.1", "::1"):
            self.assertEqual(endpoint_host(host), host)
        for validator, value in ((endpoint_host, "db,other"), (endpoint_name, "erp?mode=test"),
                                 (endpoint_port, "65536"), (endpoint_port, "0")):
            with self.assertRaises(ArgumentTypeError):
                validator(value)

    def test_postgres_and_mariadb_driver_values_compare_exactly(self):
        instant = datetime(2026, 11, 26, 12, 0, 1, 9)
        offset = timezone(timedelta(hours=-3))
        uid = UUID("ffffffff-eeee-dddd-cccc-000000000001")
        pg = (uid, True, instant.replace(hour=9, tzinfo=offset), None, '{"q": 0.50000000000000001}')
        maria = (str(uid), 1, instant, None, '{"q": 0.50000000000000001}')
        self.assertEqual(tuple(map(column_value, pg)), tuple(map(column_value, maria)))

    def test_reconciliation_detects_duplicates_nulls_and_changes(self):
        rows = [("ação", None), ("ação", ""), ("ação", None)]
        self.assertEqual(signature(rows), signature(reversed(rows)))
        self.assertNotEqual(signature(rows), signature(rows[:2]))
        self.assertNotEqual(signature(rows), signature([("ação", "")] * 3))

    def test_pristine_roles_exclude_the_removed_permission(self):
        self.assertNotIn(("admin", "account.suspend"), BOOTSTRAP["role_action"])
        self.assertIn(("leader", "Líder"), BOOTSTRAP["job_role"])


if __name__ == "__main__":
    main()
