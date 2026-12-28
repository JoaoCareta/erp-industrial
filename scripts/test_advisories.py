"""A consulta ao OSV segue todas as páginas, sem chamar a rede."""
import unittest
from unittest.mock import patch

import advisories


class AdvisoriesTest(unittest.TestCase):
    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": "1"} for name in ("a:a", "b:b", "c:c")]

    def test_every_page_of_each_package_is_read(self):
        pages = [
            {"results": [{"vulns": [{"id": "A1"}], "next_page_token": "a2"}, {}, {"vulns": [{"id": "C1"}], "next_page_token": "c2"}]},
            {"results": [{"vulns": [{"id": "A2"}], "next_page_token": "a3"}, {"vulns": [{"id": "C2"}]}]},
            {"results": [{"vulns": [{"id": "A3"}]}]},
        ]
        with patch("advisories.fetch", side_effect=pages) as fetch:
            found = advisories.vulnerabilities(self.queries)
        self.assertEqual([["A1", "A2", "A3"], [], ["C1", "C2"]], found)
        asked = [[(q["package"]["name"], q.get("page_token")) for q in call.args[1]["queries"]] for call in fetch.call_args_list]
        self.assertEqual([[("a:a", None), ("b:b", None), ("c:c", None)], [("a:a", "a2"), ("c:c", "c2")], [("a:a", "a3")]], asked)

    def test_a_short_answer_fails_instead_of_hiding_packages(self):
        with patch("advisories.fetch", return_value={"results": [{}]}), self.assertRaises(RuntimeError):
            advisories.vulnerabilities(self.queries)


if __name__ == "__main__":
    unittest.main()
