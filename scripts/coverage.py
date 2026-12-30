"""Aplica a política do plano mestre aos relatórios JaCoCo e LCOV."""
import argparse
import json
import re
import subprocess
from collections import defaultdict
from pathlib import Path
from xml.etree import ElementTree as ET

from modules import ROOT, git_ref, main_roots, modules

# Contexto do backend → (pacote em src/main/kotlin enquanto o código mora no erp:app, pastas dos módulos dele depois
# da divisão). Contexto do front → pacotes em frontend/packages.
CONTEXTS = {
    "backend/vendas": ("erp/sales/", ["erp/sales", "erp/sales-api"]),
    "frontend/vendas": ["sales"],
    "backend/compras": ("erp/purchasing/", ["erp/purchasing", "erp/purchasing-api"]),
    "frontend/compras": ["purchasing"],
    "backend/terceiros": ("erp/outsourcing/", ["erp/outsourcing", "erp/outsourcing-api"]),
    "frontend/terceiros": ["outsourcing"],
    "backend/planejamento": ("erp/planning/", ["erp/planning", "erp/planning-api"]),
    "frontend/planejamento": ["planning"],
    "backend/custos": ("erp/costs/", ["erp/costs", "erp/costs-api"]),
    "frontend/custos": ["costs"],
    "backend/produtividade": ("erp/productivity/", ["erp/productivity", "erp/productivity-api"]),
    "frontend/produtividade": ["productivity"],
    "backend/painel": ("erp/dashboard/", ["erp/dashboard"]),
    "frontend/painel": ["dashboard"],
    "backend/fundacao": ("erp/", ["platform/kernel", "platform/persistence", "platform/web", "erp/app"]),
    "backend/acesso": ("erp/access/", ["platform/access", "platform/access-api"]),
    "backend/fabrica": ("erp/plant/", ["platform/plant", "platform/plant-api"]),
    "backend/engenharia": ("erp/engineering/", ["erp/engineering", "erp/engineering-api"]),
    "backend/estoque": ("erp/stock/", ["erp/stock", "erp/stock-api", "erp/stock-production-api", "erp/stock-planning-api"]),
    "backend/producao": ("erp/production/", ["erp/production", "erp/production-api"]),
    "frontend/acesso": ["access", "app", "shared"],
    "frontend/engenharia": ["engineering"],
    "frontend/estoque": ["stock"],
    "frontend/producao": ["production"],
}


def relative(path):
    return path.relative_to(ROOT).as_posix()


def roots(context):
    """Prefixos dos arquivos do contexto: as pastas que já são módulo do settings ou, antes disso, o pacote no erp:app
    (ou na raiz, sem erp:app)."""
    if isinstance(context, list):
        return [f"frontend/packages/{name}/src/" for name in context]
    package, folders = context
    present = {relative(m) for m in modules()}
    home = "erp/app/" if "erp/app" in present else ""
    return [f"{f}/src/main/kotlin/" for f in folders if f in present] or [f"{home}src/main/kotlin/{package}"]


MODULES = {name: roots(context) for name, context in CONTEXTS.items()}
ROOTS = [root for prefixes in MODULES.values() for root in prefixes]


def source(mains, package, name):
    """Caminho do arquivo do relatório JaCoCo: o main_root de algum módulo que tem `package/name`."""
    paths = [r / package / name for r in mains]
    return relative(next((p for p in paths if p.is_file()), paths[0]))


def observations():
    data = defaultdict(dict)
    report = ET.parse("erp/app/build/reports/jacoco/test/jacocoTestReport.xml")
    mains = main_roots()
    for package in report.findall("package"):
        for sourcefile in package.findall("sourcefile"):
            path = source(mains, package.get("name"), sourcefile.get("name"))
            for line in sourcefile.findall("line"):
                cb, mb = int(line.get("cb")), int(line.get("mb"))
                data[path][int(line.get("nr"))] = [int(int(line.get("ci")) > 0), 1, cb, cb + mb]
    for record in Path("frontend/coverage/lcov.info").read_text().splitlines():
        tag, _, value = record.partition(":")
        if tag == "SF":
            path = "frontend/" + value.replace(chr(92), "/")
        elif tag in ("DA", "BRDA"):
            parts = value.split(",")
            entry = data[path].setdefault(int(parts[0]), [0, 0, 0, 0])
            if tag == "DA":
                entry[:2] = [int(int(parts[1]) > 0), 1]
            else:
                entry[2] += int(parts[3] != "-" and int(parts[3]) > 0)
                entry[3] += 1
    return data


def changes(base):
    if not base:
        return None
    diff = subprocess.check_output(["git", "diff", "--no-ext-diff", "--no-renames", "-U0",
                                    "--merge-base", git_ref(base), "--", *ROOTS], text=True, encoding="utf8")
    selected = defaultdict(set)
    path = None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            # A deleted file ends at "+++ /dev/null" and contributes no new lines.
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("@@") and path:
            start, count = re.search(r"\+(\d+)(?:,(\d+))? @@", line).groups()
            selected[path].update(range(int(start), int(start) + int(count or 1)))
    untracked = subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard", "--", *ROOTS],
                                        text=True, encoding="utf8")
    for path in untracked.splitlines():
        if path.endswith((".kt", ".ts", ".tsx")):
            selected[path].update(range(1, len(Path(path).read_text(encoding="utf8").splitlines()) + 1))
    return selected


def executable(path):
    """Declarations (`.d.ts`), barrels that only re-export and Kotlin files with only abstract interfaces produce no coverage records."""
    if path.endswith(".d.ts"):
        return False
    text = Path(path).read_text(encoding="utf8")
    if path.endswith(".kt"):
        code = re.sub(r"/\*.*?\*/|//[^\n]*|\binterface\s[^{\n]*\{", "", text, flags=re.DOTALL)
        return re.search(r"[={]|\b(?:class|object)\b", code) is not None
    lines = [text.strip() for text in text.splitlines() if text.strip()]
    return not all(text.startswith("export ") and " from " in text for text in lines)


def module_files(data, prefixes):
    return [p for p in data if max((r for r in ROOTS if p.startswith(r)), key=len, default="") in prefixes]


def scope_metrics(data, files, changed):
    """Soma linhas e branches dos arquivos; com [changed], só as linhas alteradas de cada arquivo."""
    metrics = [0, 0, 0, 0]
    missing = []
    for path in files:
        for line, counters in data[path].items():
            if changed is not None and line not in changed[path]:
                continue
            metrics = [a+b for a, b in zip(metrics, counters, strict=True)]
            if counters[0] < counters[1] or counters[2] < counters[3]:
                missing.append(f"{path}:{line}")
    return metrics, missing


def evaluate(data, selected):
    result = {}
    errors = []
    for module, prefixes in MODULES.items():
        files = module_files(data, prefixes)
        if not files:
            errors.append("Relatório ausente: " + module)
        for scope in ["total", "alterado"]:
            metrics, missing = scope_metrics(data, files, selected if scope == "alterado" else None)
            key = module + "/" + scope
            result[key] = {"lines": metrics[:2], "branches": metrics[2:], "gaps": missing}
            for name, hit, total in [("linhas", *metrics[:2]), ("branches", *metrics[2:])]:
                if hit * 100 < total * 90:
                    errors.append(f"{key} {name}: {hit}/{total}")
    return result, errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base")
    base = parser.parse_args().base
    data = observations()
    sources = {relative(p) for folder, ext in [*((r, "*.kt") for r in main_roots()), (ROOT / "frontend/packages", "*.ts*")]
               for p in folder.rglob(ext)}
    result, errors = evaluate(data, changes(base))
    errors += ["Arquivo sem relatório: " + p for p in sources.difference(data) if executable(p)]
    Path("reports").mkdir(exist_ok=True)
    Path("reports/coverage.json").write_text(json.dumps({"base": base, "modules": result}, indent=2))
    for key, summary in result.items():
        print(key, "linhas", summary["lines"], "branches", summary["branches"])
    if errors:
        raise SystemExit("\n".join(errors))
