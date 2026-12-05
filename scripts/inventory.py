"""Inventário dos testes aprovados (docs/qa/modularizacao/testes.txt): uma linha `<suíte>|<Classe>#<método>` por teste.

A suíte não depende de qual execução gerou o XML, para o inventário valer em qualquer estágio:
- testes do Gradle, pela tag da classe, como o filtro -PtestSuite: unit, architecture, portrait; sem essas, integration
  (vale também para as cópias em reports/portrait e do ensaio de upgrade);
- Vitest (reports/ui.xml): ui; Playwright de Operações (reports/operations.xml): operations; demais Playwright: e2e.
Um teste pulado numa execução e aprovado em outra conta como aprovado, como no mapa de comportamento.
"""
import argparse
import re
import sys
from pathlib import Path

from behavior_map import junit_cases, report_files
from modules import modules

INVENTORY = Path("docs/qa/modularizacao/testes.txt")
TAG = re.compile(r'@Tag\("(\w+)"\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:\w+\s+)*class\s+(\w+)')
GRADLE_SUITES = {"unit", "architecture", "portrait"}
FRONTEND = re.compile(r"\.(?:spec|test)\.tsx?$")


def tags(root):
    """Nome simples da classe de teste → tag do JUnit, lida do código dos testes de cada módulo."""
    return {name: tag for module in modules(root) for source in (module / "src/test/kotlin").rglob("*.kt")
            for tag, name in TAG.findall(source.read_text(encoding="utf-8"))}


def results(root):
    """Linha do inventário → resultado: falhou > aprovada > pulada, somando todas as execuções."""
    by_class, found = tags(root), {}
    for xml in report_files(root):
        for owner, name, outcome in junit_cases(xml):
            if FRONTEND.search(owner):
                suite = {"ui": "ui", "operations": "operations"}.get(xml.stem, "e2e")
                line = f"{suite}|{owner.replace(chr(92), '/')}#{name}"
            else:
                tag = by_class.get(owner.split("$")[0].rsplit(".", 1)[-1])
                line = f"{tag if tag in GRADLE_SUITES else 'integration'}|{owner}#{name.split('(')[0]}"
            found.setdefault(line, set()).add(outcome)
    return {line: next(o for o in ("falhou", "aprovada", "pulada") if o in outcomes) for line, outcomes in found.items()}


def check(root):
    """(problemas, testes novos) da execução atual contra o inventário."""
    path = root / INVENTORY
    if not path.is_file():
        raise SystemExit(f"Inventário de testes ausente: {INVENTORY}. Gere-o com --write depois dos quatro estágios.")
    expected = set(path.read_text(encoding="utf-8").splitlines()) - {""}
    found = results(root)
    problems = [f"{'pulado' if found.get(line) == 'pulada' else found.get(line, 'ausente')}: {line}"
                for line in sorted(expected) if found.get(line) != "aprovada"]
    new = sorted(line for line, outcome in found.items() if outcome == "aprovada" and line not in expected)
    return problems, new


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--write", action="store_true")
    action.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.write:
        lines = sorted(line for line, outcome in results(args.root).items() if outcome == "aprovada")
        (args.root / INVENTORY).parent.mkdir(parents=True, exist_ok=True)
        (args.root / INVENTORY).write_text("".join(f"{line}\n" for line in lines), encoding="utf-8")
        print(f"{len(lines)} testes aprovados gravados em {INVENTORY}")
        return
    problems, new = check(args.root)
    for line in new:
        print(f"Teste novo: {line}")
    for problem in problems:
        print(problem)
    if problems:
        sys.exit(f"{len(problems)} testes do inventário não foram aprovados nesta execução")
    print("Inventário de testes completo")


if __name__ == "__main__":
    main()
