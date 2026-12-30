"""Inventário dos testes aprovados (docs/qa/modularizacao/testes.txt): uma linha `<suíte>|<Classe>#<método>` por teste.

A suíte não depende de qual execução gerou o XML, para o inventário valer em qualquer estágio:
- testes do Gradle, pela tag da classe, como o filtro -PtestSuite: unit, architecture, portrait; sem essas, integration
  (vale também para as cópias em reports/portrait e do ensaio de upgrade);
- Vitest (reports/ui.xml): ui; Playwright de Operações (reports/operations.xml): operations; demais Playwright: e2e.
Um teste pulado numa execução e aprovado em outra conta como aprovado, como no mapa de comportamento.
"""
import argparse
import json
import re
import sys
from pathlib import Path

from behavior_map import junit_cases, report_files
from modules import ROOT, modules

INVENTORY = Path("docs/qa/modularizacao/testes.txt")
OPENAPI = Path("docs/openapi.json")
COMMANDS = {"post", "put", "patch", "delete"}
# O teste de concorrência leva @Tag("concurrency") e, logo abaixo, @Races("PUT /api/...").
RACED = re.compile(r'@Tag\("concurrency"\)\s+@Races\(([^)]*)\)')
ROUTE = re.compile(r'"([A-Z]+ /[^"]+)"')
TAG = re.compile(r'@Tag\("(\w+)"\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:\w+\s+)*class\s+(\w+)')
GRADLE_SUITES = {"unit", "architecture", "portrait"}
# Os que só rodam com a variável de ambiente ao lado e ficam pulados na CI: a troca de banco e a medição de um ano de ordens.
ON_DEMAND = {
    "integration|erp.CutoverTest#appliesTheBaselinesUpToTheViews": "ERP_CUTOVER=schema",
    "integration|erp.CutoverTest#completesTheBaselines": "ERP_CUTOVER=triggers",
    "integration|erp.CutoverTest#levelsTheSourceWithTheLastVersionBeforeTheReset": "ERP_CUTOVER=recent",
    "integration|erp.ReadsStayFlatTest#aYearOfOrdersIsMeasured": "ERP_YEAR_VOLUME=measure",
    "integration|erp.RecentUpgradeTest#recordsTheRecentInstallation": "ERP_RECENT_UPGRADE=install",
}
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


def command_routes(root):
    """As rotas de comando do contrato, `MÉTODO /caminho` como no openapi.json."""
    paths = json.loads((root / OPENAPI).read_text(encoding="utf-8"))["paths"]
    return {f"{method.upper()} {path}" for path, operations in paths.items() for method in operations if method in COMMANDS}


def raced_routes(root):
    """As rotas do `@Races(...)` logo abaixo do `@Tag("concurrency")` de cada teste."""
    return {route for module in modules(root) for source in (module / "src/test/kotlin").rglob("*.kt")
            for routes in RACED.findall(source.read_text(encoding="utf-8")) for route in ROUTE.findall(routes)}


def unraced(root):
    """Toda rota de comando tem um teste de concorrência (ADR 0010)."""
    return sorted(command_routes(root) - raced_routes(root))


def body_fields(contract, schema, key="properties"):
    """Os campos do corpo, com `$ref` e `allOf` resolvidos; com `required`, só os obrigatórios."""
    if "$ref" in schema:
        return body_fields(contract, contract["components"]["schemas"][schema["$ref"].rsplit("/", 1)[-1]], key)
    return set(schema.get(key, {})).union(*(body_fields(contract, part, key) for part in schema.get("allOf", [])))


def unrevised(root):
    """Todo `PUT` de edição leva no corpo a `revision` que a tela mostrava (editsCarryTheRevision, ADR 0043). Edição é o do
    caminho que também tem `DELETE`, ou o que leva `active`, do cadastro que se desativa em vez de excluir; o que termina na
    chave do próprio comando (`{requestId}`) é um lançamento, que não se edita. O `PATCH` com campo obrigatório manda o
    formulário, e não só o que mudou: segue a mesma regra."""
    contract = json.loads((root / OPENAPI).read_text(encoding="utf-8"))
    bodies = {(method, path): operations[method].get("requestBody", {}).get("content", {})
              .get("application/json", {}).get("schema", {})
              for path, operations in contract["paths"].items() if not path.endswith("/{requestId}")
              for method in ("put", "patch") if method in operations}

    def edits(method, path, body):
        if method == "patch":
            return body_fields(contract, body, "required")
        return "delete" in contract["paths"][path] or "active" in body_fields(contract, body)

    return sorted(f"{method.upper()} {path}" for (method, path), body in bodies.items()
                  if "revision" not in body_fields(contract, body) and edits(method, path, body))


def check(root):
    """Os problemas da execução atual contra o inventário: todo teste está nele e passou, e só o [ON_DEMAND] fica pulado."""
    path = root / INVENTORY
    if not path.is_file():
        raise SystemExit(f"Inventário de testes ausente: {INVENTORY}. Gere-o com --write depois dos quatro estágios.")
    expected = set(path.read_text(encoding="utf-8").splitlines()) - {""}
    found = results(root)
    problems = [f"{found.get(line, 'ausente')}: {line}"
                for line in sorted(expected) if found.get(line) != "aprovada"]
    outside = sorted(set(found) - expected - ON_DEMAND.keys())
    return problems + [f"{'fora do inventário' if found[line] == 'aprovada' else found[line]}: {line}" for line in outside]


def updated(root):
    """O inventário com a execução atual, para o `verify.ps1 -Stage Portraits -Update` depois de qualquer estágio: entra o
    teste aprovado agora e sai o que a classe ou a spec, rodando, não tem mais. A classe que não rodou fica como estava."""
    path = root / INVENTORY
    known = set(path.read_text(encoding="utf-8").splitlines()) - {""} if path.is_file() else set()
    found = results(root)
    ran = {line.split("#", 1)[0] for line in found}
    kept = {line for line in known if line in found or line.split("#", 1)[0] not in ran}
    return sorted(kept | {line for line, outcome in found.items() if outcome == "aprovada"})


def save(lines):
    (ROOT / INVENTORY).parent.mkdir(parents=True, exist_ok=True)
    (ROOT / INVENTORY).write_text("".join(f"{line}\n" for line in lines), encoding="utf-8")
    print(f"{len(lines)} testes gravados em {INVENTORY}")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--write", action="store_true")
    action.add_argument("--update", action="store_true")
    action.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.write:
        save(sorted(line for line, outcome in results(ROOT).items() if outcome == "aprovada"))
        return
    if args.update:
        save(updated(ROOT))
        return
    problems = check(ROOT)
    for problem in problems:
        print(problem)
    if problems:
        sys.exit(f"{len(problems)} testes fora do inventário ou não aprovados nesta execução. O teste novo entra em {INVENTORY}, "
                 "em ordem alfabética, à mão ou com `python scripts/inventory.py --update` depois de rodá-lo; o pulado volta a rodar.")
    print("Inventário de testes completo")


if __name__ == "__main__":
    main()
