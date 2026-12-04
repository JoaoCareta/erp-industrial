"""Aplica a política do plano mestre aos relatórios JaCoCo e LCOV."""
import argparse
import json
import re
import subprocess
from collections import defaultdict
from pathlib import Path
from xml.etree import ElementTree as ET

MODULES = {
    "backend/vendas": "src/main/kotlin/erp/sales/",
    "frontend/vendas": "frontend/src/sales/",
    "backend/compras": "src/main/kotlin/erp/purchasing/",
    "frontend/compras": "frontend/src/purchasing/",
    "backend/terceiros": "src/main/kotlin/erp/outsourcing/",
    "frontend/terceiros": "frontend/src/outsourcing/",
    "backend/planejamento": "src/main/kotlin/erp/planning/",
    "frontend/planejamento": "frontend/src/planning/",
    "backend/custos": "src/main/kotlin/erp/costs/",
    "frontend/custos": "frontend/src/costs/",
    "backend/painel": "src/main/kotlin/erp/dashboard/",
    "frontend/painel": "frontend/src/dashboard/",
    "backend/fundacao": "src/main/kotlin/erp/",
    "backend/acesso": "src/main/kotlin/erp/access/",
    "backend/engenharia": "src/main/kotlin/erp/engineering/",
    "backend/estoque": "src/main/kotlin/erp/stock/",
    "backend/producao": "src/main/kotlin/erp/production/",
    "frontend/acesso": "frontend/src/",
    "frontend/engenharia": "frontend/src/engineering/",
    "frontend/estoque": "frontend/src/stock/",
    "frontend/producao": "frontend/src/production/",
}


def observations():
    data = defaultdict(dict)
    report = ET.parse("build/reports/jacoco/test/jacocoTestReport.xml")
    for package in report.findall("package"):
        for source in package.findall("sourcefile"):
            path = "src/main/kotlin/{}/{}".format(package.get("name"), source.get("name"))
            for line in source.findall("line"):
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
    # Só um nome de ref ou commit: um valor como "--output=x" viraria opção do git.
    if not re.fullmatch(r"\w[\w./-]*", base, re.ASCII):
        raise SystemExit(f"--base inválido: {base!r}")
    diff = subprocess.check_output(["git", "diff", "--no-ext-diff", "--no-renames", "-U0",
                                    "--merge-base", base, "--", *MODULES.values()], text=True, encoding="utf8")
    selected = defaultdict(set)
    path = None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            # A deleted file ends at "+++ /dev/null" and contributes no new lines.
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("@@") and path:
            start, count = re.search(r"\+(\d+)(?:,(\d+))? @@", line).groups()
            selected[path].update(range(int(start), int(start) + int(count or 1)))
    untracked = subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard", "--", *MODULES.values()],
                                        text=True, encoding="utf8")
    for path in untracked.splitlines():
        if path.endswith((".kt", ".ts", ".tsx")):
            selected[path].update(range(1, len(Path(path).read_text(encoding="utf8").splitlines()) + 1))
    return selected


def executable(path):
    """Declarations (`.d.ts`) and barrels that only re-export produce no coverage records."""
    if path.endswith(".d.ts"):
        return False
    lines = [text.strip() for text in Path(path).read_text(encoding="utf8").splitlines() if text.strip()]
    return not all(text.startswith("export ") and " from " in text for text in lines)


def module_files(data, root):
    return [p for p in data if max((r for r in MODULES.values() if p.startswith(r)), key=len, default="") == root]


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
    for module, root in MODULES.items():
        files = module_files(data, root)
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
    sources = {p.as_posix() for root, ext in [("src/main/kotlin", "*.kt"), ("frontend/src", "*.ts*")]
               for p in Path(root).rglob(ext)}
    result, errors = evaluate(data, changes(base))
    errors += ["Arquivo sem relatório: " + p for p in sources.difference(data) if executable(p)]
    Path("reports").mkdir(exist_ok=True)
    Path("reports/coverage.json").write_text(json.dumps({"base": base, "modules": result}, indent=2))
    for key, summary in result.items():
        print(key, "linhas", summary["lines"], "branches", summary["branches"])
    if errors:
        raise SystemExit("\n".join(errors))
