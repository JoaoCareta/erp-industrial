"""Sumário da documentação oficial (ADR 0030): formato, API sem tópico e anotação do PR."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from documentation import (ROOT, Topic, added_lines, changed_topics, imports, missing, topic_of, topics, touched, unjustified,
                           unknown_classes, unmapped, unproved)

TX = Topic("Spring: transação", "https://docs.spring.io/tx.html", ["org.springframework.transaction"])
AFTER = Topic("Spring: evento após commit", "https://docs.spring.io/event.html", ["org.springframework.transaction.event"])
STATE = Topic("React: useState", "https://react.dev/reference/react/useState", ["react#useState"])
LOCK = Topic("MariaDB: FOR UPDATE", "https://mariadb.com/docs/for-update", ["texto:for update"])
NGINX = Topic("nginx: proxy", "https://nginx.org/en/docs/http/ngx_http_proxy_module.html", ["arquivo:infra/nginx.conf"])
SUMMARY = [TX, AFTER, STATE, LOCK, NGINX]
SERVICE = """\
package erp.stock
import erp.shared.kernel.Money
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionalEventListener as AfterCommit
"""


def setUpModule():
    """O gancho de push exporta GIT_DIR: sem tirá-lo, o Git dos testes agiria no repositório real, e não na pasta temporária."""
    outside = {name: value for name, value in os.environ.items() if not name.startswith("GIT_")}
    unittest.enterModuleContext(mock.patch.dict(os.environ, outside, clear=True))


def repository(folder, files):
    root = Path(folder)
    for name, text in files.items():
        (root / name).parent.mkdir(parents=True, exist_ok=True)
        (root / name).write_text(text, encoding="utf-8")
    for command in (["init", "-q"], ["add", "."],
                    ["-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "commit", "-qm", "base"]):
        subprocess.run(["git", *command], cwd=root, check=True, capture_output=True)
    return root


class Documentation(unittest.TestCase):
    def test_imports_are_read_in_the_three_languages(self):
        self.assertEqual({("Transactional", "org.springframework.transaction.annotation.Transactional"),
                          ("AfterCommit", "org.springframework.transaction.event.TransactionalEventListener")},
                         imports("Stock.kt", SERVICE))
        screen = ('import React, {\n  useState as useLocal,\n  type ReactNode,\n} from "react";\n'
                  'import { useRead } from "@erp/shared/reads/useRead";\nimport * as path from "node:path";\nimport { a } from "./a";\n')
        self.assertEqual({("React", "react#React"), ("useLocal", "react#useState"), ("ReactNode", "react#ReactNode"),
                          ("path", "node:path#path")}, imports("Stock.tsx", screen))
        script = "import json\nimport pymysql\nfrom modules import ROOT\nfrom pypdf import PdfReader\n"
        self.assertEqual({("pymysql", "pymysql"), ("PdfReader", "pypdf.PdfReader")}, imports("x.py", script, {"modules"}))

    def test_the_longest_pattern_wins_and_stops_at_the_name(self):
        self.assertEqual(TX, topic_of("org.springframework.transaction.annotation.Transactional", SUMMARY))
        self.assertEqual(AFTER, topic_of("org.springframework.transaction.event.TransactionPhase", SUMMARY))
        self.assertIsNone(topic_of("react#useStateful", SUMMARY))

    def test_an_api_without_topic_is_reported(self):
        with tempfile.TemporaryDirectory() as folder:
            root = repository(folder, {"a/Stock.kt": SERVICE, "b/New.kt": "import org.new.library.Client\n"})
            self.assertEqual({"org.new.library.Client": "b/New.kt"}, missing(root, SUMMARY))

    def test_a_malformed_or_repeated_line_fails(self):
        good = "- React: useState - <https://react.dev/useState> · `react#useState`\n"
        for text in (good + "- React: useRef - https://react.dev/useRef\n", good + good, "# vazio\n"):
            with self.subTest(text=text), tempfile.TemporaryDirectory() as folder:
                (Path(folder) / "docs").mkdir()
                (Path(folder) / "docs/documentacao.md").write_text(text, encoding="utf-8")
                self.assertRaises(SystemExit, topics, Path(folder))

    def test_only_what_the_new_lines_use_counts(self):
        self.assertEqual({TX.name}, touched("Stock.kt", ["    @Transactional"], SERVICE, SUMMARY))
        self.assertEqual({LOCK.name}, touched("Stock.kt", ['"select id from item FOR UPDATE"'], SERVICE, SUMMARY))
        self.assertEqual({NGINX.name}, touched("infra/nginx.conf", ["gzip on;"], "gzip on;", SUMMARY))
        self.assertEqual(set(), touched("Stock.kt", ["    val total = 1"], SERVICE, SUMMARY))

    def test_the_diff_gives_the_topics_of_the_change(self):
        with tempfile.TemporaryDirectory() as folder:
            root = repository(folder, {"Stock.kt": SERVICE, "docs/a.md": "a\n"})
            (root / "Stock.kt").write_text(SERVICE + "@Transactional\nfun post() = Unit\n", encoding="utf-8")
            (root / "docs/a.md").write_text("for update\n", encoding="utf-8")
            self.assertEqual([TX], changed_topics(root, "HEAD", SUMMARY))
        self.assertEqual({}, added_lines("--- a/x.kt\n+++ /dev/null\n-old\n"))

    def test_the_pr_needs_the_link_and_what_was_confirmed(self):
        note = f"- {TX.name} - <{TX.link}>: "
        section = "## Documentação consultada\r\n\r\n"
        self.assertEqual([], unproved(section + note + "o proxy não vale na chamada interna\r\n", [TX]))
        self.assertEqual([TX], unproved(section + note, [TX]))
        self.assertEqual([TX], unproved(section + f"- {TX.name}: li\n", [TX]))
        self.assertEqual([TX], unproved(note + "fora da seção", [TX]))
        self.assertEqual([TX], unproved(section + "\n## Checklist\n" + note + "em outra seção", [TX]))

    def test_an_adr_needs_an_official_link_and_what_the_page_says(self):
        section, link = "## Justificativa na documentação\n\n", f"[Transação]({TX.link})"
        cases = {"certo": (section + f"- {link}: o proxy não vale na chamada interna.\n", True),
                 "sem seção": (f"## Decisão\n\n- {link}: o proxy não vale na chamada interna.\n", False),
                 "link sem texto": (section + f"- {link}:\n", False),
                 "texto sem link": (section + "- A documentação confirma.\n", False),
                 "só arquivo nosso": (section + "- [0010](0010-toda-acao-e-atomica.md): a trava vem antes.\n", False),
                 "só o nosso repositório": (section + "- [Fila](https://github.com/JoaoCareta/erp-industrial/pull/1): usa.\n", False),
                 "site fora do sumário": (section + "- [Blog](https://blog.example.com/tx): diz que sim.\n", False),
                 "link em outra seção": (section + f"Regra do cliente.\n\n## Consequências\n\n- {link}: o proxy.\n", False)}
        github = Topic("Ação", "https://github.com/actions/checkout", [])
        for name, (text, valid) in cases.items():
            with self.subTest(name), tempfile.TemporaryDirectory() as folder:
                adr = Path(folder) / "docs/adr"
                adr.mkdir(parents=True)
                (adr / "0001-caso.md").write_text("# 0001: caso\n\n" + text, encoding="utf-8")
                (adr / "README.md").write_text("# Índice\n", encoding="utf-8")
                self.assertEqual([] if valid else ["0001-caso.md"], unjustified(Path(folder), [*SUMMARY, github]))

    def test_no_adr_at_all_fails(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertRaises(SystemExit, unjustified, Path(folder), SUMMARY)

    def test_every_adr_of_the_project_is_justified(self):
        self.assertEqual([], unjustified(ROOT, topics()))

    def test_a_term_with_two_owners_needs_its_row_in_the_context_map(self):
        head = "| Interface | Código | Contexto dono | Observação |\n|---|---|---|---|\n"
        rule = "| Conceito | Quem decide | Quem guarda | Quem consome |\n|---|---|---|---|\n"
        shared, mapped = "| Separação | `Separation` | {} | |\n", "| Separação | Planejamento | Estoque | Produção |\n"
        cases = {"com a linha": (shared.format("Planning / Stock"), mapped, []),
                 "um dono só": (shared.format("Planning"), "", []),
                 "sem a linha": (shared.format("Planning / Stock"), "", ["Separação"]),
                 "donos com vírgula": (shared.format("Planning, Stock"), "", ["Separação"]),
                 "donos com e": (shared.format("Planning e Stock"), "", ["Separação"]),
                 "um dono em cada linha": (shared.format("Planning") + shared.format("Stock"), "", ["Separação"]),
                 "sem quem guarda": (shared.format("Planning / Stock"), "| Separação | Planejamento | | Produção |\n", ["Separação"]),
                 "só a linha de outro termo": (shared.format("Planning / Stock") + shared.format("Stock").replace("Separação", "Reserva"),
                                               mapped.replace("Separação", "Reserva"), ["Separação"]),
                 "um dono só, sem quem consome": (shared.format("Planning"), "| Separação | Planejamento | Estoque | |\n", ["Separação"]),
                 "um dono só, com três colunas": (shared.format("Planning"), "| Separação | Planejamento | Estoque |\n", ["Separação"]),
                 "termo fora do glossário": (shared.format("Planning"), mapped.replace("Separação", "Reserva"), ["Reserva"])}
        for name, (glossary, context_map, expected) in cases.items():
            with self.subTest(name), tempfile.TemporaryDirectory() as folder:
                root = repository(folder, {"docs/glossario.md": head + glossary,
                                           "docs/adr/0050-mapa-de-contextos.md": rule + context_map})
                self.assertEqual(expected, unmapped(root))

    def test_a_glossary_row_out_of_format_fails(self):
        with tempfile.TemporaryDirectory() as folder:
            root = repository(folder, {"docs/glossario.md": "| Separação | Planning / Stock |\n",
                                       "docs/adr/0050-mapa-de-contextos.md": "# Mapa\n"})
            self.assertRaises(SystemExit, unmapped, root)

    def test_a_class_of_the_glossary_must_exist(self):
        glossary = ("| Interface | Código | Contexto dono | Observação |\n|---|---|---|---|\n"
                    "| Venda | `Sale.total`, `sale`, `@Races`, `SaleRow`, `SaleKey`, `Ports.kt`, `BOARD_OPEN` | Sales | `Old` |\n"
                    "| Reserva | `Reservation.of`, `Page<Holding>` | Stock | |\n")
        with tempfile.TemporaryDirectory() as folder:
            root = repository(folder, {
                "docs/glossario.md": glossary,
                "erp/sales/src/Sale.kt": "data class Sale(val total: Int)\n",
                "erp/sales/src/Ports.kt": "// Reservations\n",
                "frontend/packages/sales/src/view.tsx": "export function SaleRow() {}\n",
                "docs/openapi.json": '{\n  "components": {\n    "schemas": {\n      "SaleKey": {\n',
            })
            self.assertEqual(["Holding", "Page", "Reservation"], unknown_classes(root))

    def test_every_class_of_the_glossary_exists(self):
        self.assertEqual([], unknown_classes(ROOT))

    def test_every_shared_term_of_the_project_is_mapped(self):
        self.assertEqual([], unmapped(ROOT))

    def test_the_summary_covers_every_imported_api(self):
        self.assertEqual({}, missing(ROOT, topics()))


if __name__ == "__main__":
    unittest.main()
