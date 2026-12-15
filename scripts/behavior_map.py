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

ROUTES, FACTS = "## Rotas", "## Fatos publicados"
SECTIONS = ("## Telas e ações", ROUTES, "## Regras de negócio", FACTS)
OUTSIDE = {"README.md", "telas-producao.md"}
CODE = re.compile(r"`([^`]+)`")
# `*` é a rota de erro do Spring (`* /error`), que aceita todo método.
ROUTE = re.compile(r"(GET|POST|PUT|PATCH|DELETE|\*) (/\S+)")
JUNIT = re.compile(r"([\w$.]+)#(\w+)\(\)")
# Pacote do dono (erp.<contexto>.…) → arquivo do mapa; o resto (a base comum, o Spring) é da plataforma.
CONTEXTS = {"access": "acesso.md", "engineering": "engenharia.md", "stock": "estoque.md", "production": "producao.md",
            "purchasing": "compras.md", "planning": "planejamento.md", "outsourcing": "terceiros.md", "costs": "custos.md",
            "sales": "vendas.md", "dashboard": "painel.md", "productivity": "produtividade.md"}
NEW_ROW = "| `{}` | **a descrever** | **a descrever** | **sem prova** |"
NEW_ROWS = {"rota": ROUTES, "fato": FACTS}
PORTRAIT = Path("erp/app/src/test/resources/contract/system-portrait.txt")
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
        "rota": [key for key in routes if ROUTE.fullmatch(key)] if section == ROUTES else [],
        "fato": [simple(code) for code in CODE.findall(row.get("Fato", ""))[:1]] if section == FACTS else [],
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


def mapped(root):
    """O que o retrato e o menu esperam, onde o mapa põe cada item e as linhas de tabela de cada arquivo."""
    expected = portrait(root / PORTRAIT)
    menu = (root / "frontend/packages/app/src/menu.ts").read_text(encoding="utf-8")
    pages = {label: f"{page} ({label})" for page, label in re.findall(r'page:\s*"(\w+)",\s*label:\s*"([^"]+)"', menu)}
    expected["página"] = set(pages.values())
    found, table = defaultdict(lambda: defaultdict(set)), []
    for path in sorted((root / "docs/comportamento").glob("*.md")):
        if path.name in OUTSIDE:
            continue
        for number, section, row in rows(path):
            for kind, keys in places(section, row, pages).items():
                for key in keys:
                    found[kind][key].add(path.name)
            table.append((path, number, row))
    return expected, found, table


def check(root=ROOT):
    root = Path(root)
    cases = test_cases(root)
    expected, found, table = mapped(root)
    return coverage_gaps(expected, found) + [gap for path, number, row in table for gap in proof_gaps(path, number, row, cases)]


def owners(root):
    """Rota e fato do retrato → arquivo do mapa do contexto dono, pelo pacote da classe."""
    files = {}
    for line in (root / PORTRAIT).read_text(encoding="utf-8").splitlines():
        kind, value, *rest = line.split("|") + [""]
        key = {"route": ("rota", " ".join(value.split())), "event": ("fato", simple(value))}.get(kind)
        if key:
            owner = re.match(r"erp\.(\w+)\.", rest[0] if kind == "route" else value)
            files[key] = CONTEXTS.get(owner[1] if owner else "", "plataforma.md")
    return files


def append_row(path, section, row):
    """Põe [row] no fim da primeira tabela de [section]."""
    lines = path.read_text(encoding="utf-8").splitlines()
    end = lines.index(section) + 1
    while not lines[end].startswith("|"):
        end += 1
    while end < len(lines) and lines[end].startswith("|"):
        end += 1
    lines.insert(end, row)
    path.write_text("".join(f"{line}\n" for line in lines), encoding="utf-8", newline="\n")


def write(root=ROOT):
    """Linha nova, para descrever e provar, de cada rota e fato do retrato que o mapa não tem, no arquivo do contexto dono.
    Devolve o que gravou e as lacunas que ficam com quem implementa: permissão, página e item repetido."""
    root = Path(root)
    expected, found, _ = mapped(root)
    files, written = owners(root), []
    for kind, section in NEW_ROWS.items():
        for key in sorted(expected[kind] - found[kind].keys()):
            append_row(root / "docs/comportamento" / files[kind, key], section, NEW_ROW.format(key))
            written.append(f"{files[kind, key]}: {kind} {key} (descreva e prove)")
    return written + coverage_gaps(*mapped(root)[:2])


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write", action="store_true", help="acrescenta a linha de cada rota e fato novo do retrato")
    if parser.parse_args().write:
        for line in write():
            print(line)
        return
    gaps = check()
    for gap in gaps:
        print(gap)
    if gaps:
        sys.exit(f"{len(gaps)} lacunas no mapa de comportamento")
    print("Mapa de comportamento completo")


if __name__ == "__main__":
    main()
