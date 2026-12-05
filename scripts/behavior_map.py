"""Confere o mapa de comportamento (docs/comportamento) contra o retrato do sistema, o menu e os testes.

Cada rota, permissão, fato e página do menu tem um lugar só no mapa:
- rota: coluna Rota de `## Rotas`;
- fato: coluna Fato de `## Fatos publicados` (comparado pelo nome simples da classe);
- permissão: colunas Ações ou Campos protegidos (o catálogo de permissões);
- página: coluna Tela de `## Telas e ações`, pelo rótulo do menu.ts antes de " › " ou " (".
Toda linha de tabela com coluna Prova cita ao menos uma prova, e cada prova passou nos XML JUnit de
reports/ (Vitest e Playwright) e build/test-results/test de cada módulo (Gradle) da execução atual.
"""
import argparse
import re
import sys
from collections import defaultdict
from pathlib import Path
from xml.etree import ElementTree

from modules import ROOT, junit_reports

SECTIONS = ("## Telas e ações", "## Rotas", "## Regras de negócio", "## Fatos publicados")
OUTSIDE = {"README.md", "telas-producao.md"}
CODE = re.compile(r"`([^`]+)`")
# `*` é a rota de erro do Spring (`* /error`), que aceita todo método.
ROUTE = re.compile(r"(GET|POST|PUT|PATCH|DELETE|\*) (/\S+)")
JUNIT = re.compile(r"([\w$.]+)#(\w+)\(\)")
SCREEN = re.compile(r"(\S+\.(?:spec|test)\.tsx?) › (.+)")


def simple(name):
    return re.split(r"[.$]", name.split("(")[0])[-1]


def rows(path):
    """Linhas das tabelas das seções do formato: (número da linha, seção, {coluna: célula})."""
    section, header = None, None
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if line.startswith("## "):
            section = line.strip()
        if not line.startswith("|"):
            header = None
            continue
        cells = [cell.strip() for cell in re.split(r"(?<!\\)\|", line.strip().strip("|"))]
        if header is None:
            header = cells
        elif not set(line) <= set("|-: ") and section in SECTIONS:
            yield number, section, dict(zip(header, cells, strict=False))


def portrait(path):
    if not path.exists():
        raise SystemExit(f"Retrato do sistema ausente: {path}. Gere-o com o SystemPortraitTest (Tarefa 0.2).")
    items = defaultdict(set)
    for line in path.read_text(encoding="utf-8").splitlines():
        kind, _, rest = line.partition("|")
        value = rest.split("|")[0].strip()
        if kind == "route":
            items["rota"].add(" ".join(value.split()))
        elif kind == "permission":
            items["permissão"].add(value)
        elif kind == "event":
            items["fato"].add(simple(value))
    return items


def report_files(root):
    """XML JUnit da execução: reports/ (Vitest, Playwright, retratos e ensaio de upgrade) e o Gradle de cada módulo."""
    return sorted((root / "reports").rglob("*.xml")) + junit_reports(root)


def junit_cases(xml):
    """(classe ou arquivo, nome, resultado) dos casos de um relatório JUnit."""
    for case in ElementTree.parse(xml).iter("testcase"):
        yield case.get("classname", ""), case.get("name", ""), case_outcome(case)


def case_outcome(case):
    if case.find("failure") is not None or case.find("error") is not None:
        return "falhou"
    if case.find("skipped") is not None:
        return "pulada"
    return "aprovada"


def test_cases(root):
    """(classe ou arquivo, nome, resultado) de todos os casos dos relatórios JUnit."""
    return [case for xml in report_files(root) for case in junit_cases(xml)]


def outcome(proof, cases):
    if junit := JUNIT.fullmatch(proof):
        found = [result for owner, name, result in cases
                 if simple(owner) == simple(junit[1]) and name.split("(")[0] == junit[2]]
    else:
        file, title = SCREEN.fullmatch(proof).groups()
        # Vitest junta describe e teste com " > ", o Playwright com " › "; %s, %o… vêm do it.each.
        title = re.compile(r"(?:.* (?:›|>) )?" + re.sub(r"%[sdifjo]", ".+", re.escape(title)))
        found = [result for owner, name, result in cases
                 if owner.replace("\\", "/").rsplit("/", 1)[-1] == file and title.fullmatch(name)]
    if not found:
        return "ausente"
    # Pulada só conta quando nenhuma execução aprovou: o ensaio de upgrade roda o que a suíte inteira pula.
    if "falhou" in found:
        return "falhou"
    return "aprovada" if "aprovada" in found else "pulada"


def places(section, row, pages):
    """Onde a linha do mapa põe cada rota, fato, permissão e página."""
    routes = [" ".join(code.split()).split("?")[0] for code in CODE.findall(row.get("Rota", ""))]
    label = re.split(r" › | \(", row.get("Tela", ""))[0].strip()
    return {
        "rota": [key for key in routes if ROUTE.fullmatch(key)] if section == "## Rotas" else [],
        "fato": [simple(code) for code in CODE.findall(row.get("Fato", ""))[:1]] if section == "## Fatos publicados" else [],
        "permissão": CODE.findall(row.get("Ações", "") + row.get("Campos protegidos", "")),
        "página": [pages[label]] if section == "## Telas e ações" and label in pages else [],
    }


def proof_gaps(path, number, row, cases):
    """Lacunas da coluna Prova: nenhuma prova citada, ou prova que não passou nesta execução."""
    if "Prova" not in row:
        return []
    proofs = [code for code in CODE.findall(row["Prova"]) if JUNIT.fullmatch(code) or SCREEN.fullmatch(code)]
    if not proofs:
        return [f"{path.name}:{number}: item sem prova: {next(iter(row.values())).replace('`', '')}"]
    results = ((proof, outcome(proof, cases)) for proof in proofs)
    return [f"{path.name}:{number}: prova não aprovada ({result}): {proof}" for proof, result in results if result != "aprovada"]


def coverage_gaps(expected, found):
    """Cada item do retrato e do menu aparece em exatamente um arquivo do mapa."""
    gaps = []
    for kind, keys in expected.items():
        for key in keys:
            files = sorted(found[kind][key])
            if len(files) != 1:
                where = f"em mais de um arquivo ({', '.join(files)})" if files else "em nenhum arquivo do mapa"
                gaps.append(f"{kind} {key}: {where}")
    return sorted(gaps)


def check(root=ROOT):
    root = Path(root)
    expected = portrait(root / "erp/app/src/test/resources/contract/system-portrait.txt")
    menu = (root / "frontend/packages/app/src/menu.ts").read_text(encoding="utf-8")
    pages = {label: f"{page} ({label})" for page, label in re.findall(r'page:\s*"(\w+)",\s*label:\s*"([^"]+)"', menu)}
    expected["página"] = set(pages.values())
    cases = test_cases(root)
    found, gaps = defaultdict(lambda: defaultdict(set)), []
    for path in sorted((root / "docs/comportamento").glob("*.md")):
        if path.name in OUTSIDE:
            continue
        for number, section, row in rows(path):
            for kind, keys in places(section, row, pages).items():
                for key in keys:
                    found[kind][key].add(path.name)
            gaps += proof_gaps(path, number, row, cases)
    return coverage_gaps(expected, found) + gaps


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    gaps = check()
    for gap in gaps:
        print(gap)
    if gaps:
        sys.exit(f"{len(gaps)} lacunas no mapa de comportamento")
    print("Mapa de comportamento completo")


if __name__ == "__main__":
    main()
