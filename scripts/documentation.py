"""Documentação oficial consultada em cada mudança (ADR 0030), a partir de docs/documentacao.md.

Cada linha do sumário é `- Tópico - <link> · `padrão` `padrão``, e o padrão diz onde o tópico aparece no código:
- nome importado, inteiro ou o começo dele: `org.springframework.transaction.annotation`, `react#useState`, `vitest`; vale o
  padrão mais longo que casar;
- `arquivo:<glob>`: qualquer mudança no arquivo;
- `texto:<trecho>`: linha nova com o trecho, sem olhar maiúsculas.
O tópico sem padrão é referência: aparece no código de um jeito que nenhum texto distingue, e a mudança não o cobra.

Sem opção, confere o sumário (toda API externa importada tem tópico), os ADRs (toda decisão tem a justificativa numa
página oficial, de um site do sumário, com o que ela diz) e o glossário (toda classe da coluna do código existe, e todo termo
com mais de um contexto dono tem a linha dele no mapa de contextos, ADR 0050, com quem decide, quem guarda e quem consome, e o
mapa só tem termo do glossário). Com `--base`, lista os tópicos que a mudança usa, no formato que o PR pede. Com `--evidence`, lê a descrição do
PR na entrada padrão e reprova o tópico sem anotação.
"""
import argparse
import ast
import re
import subprocess
import sys
from collections import namedtuple
from fnmatch import fnmatch
from pathlib import Path
from urllib.parse import urlsplit

from modules import ROOT, git_ref

SUMMARY = Path("docs/documentacao.md")
SECTION = "## Documentação consultada"
ADRS = Path("docs/adr")
GLOSSARY = Path("docs/glossario.md")
CONTEXT_MAP = ADRS / "0050-mapa-de-contextos.md"
COLUMNS = 4  # do glossário (termo, código, dono, observação) e do mapa (conceito, quem decide, quem guarda, quem consome)
# Nome de classe entre crases; `@Anotação` fica de fora, e de `Classe.membro` só a classe conta.
CLASS = re.compile(r"(?<![\w.@/\"])[A-Z][A-Za-z0-9]*[a-z]\w*")
DECLARED = re.compile(r"\b(?:class|interface|object|type|typealias|function|const) ([A-Z]\w*)|^      \"(\w+)\": \{", re.MULTILINE)
OWNERS = re.compile(r"[/,;+]|\be\b")
JUSTIFICATION = "## Justificativa na documentação"
CITATION = re.compile(r"^- \[[^\]]+\]\((https://[^)\s]+)\):.*\w", re.MULTILINE)
OURS = "https://github.com/JoaoCareta/"
Topic = namedtuple("Topic", "name link patterns")
KOTLIN = re.compile(r"^import ([\w.`*]+)(?: as (\w+))?", re.MULTILINE)
SCRIPT = re.compile(r"""^import\s([^;"']*)["']([^"']+)["']""", re.MULTILINE)
OWN = ("erp.", "@erp/", ".")
CODE = {".kt", ".ts", ".tsx", ".js", ".mjs", ".py"}
# Texto, saída e arquivo gerado: não usam API.
IGNORED = ("docs/*", "output/*", "graphify-out/*", "*.md", "*.lockfile", "*package-lock.json", "*schema.d.ts",
           "erp/app/src/test/resources/contract/*", "frontend/e2e/portrait/*")


def topic(line):
    """O tópico da linha `- Tópico - <https://...>`, com ` · ` e os padrões entre crases, ou None se ela foge do formato."""
    name, _, rest = line.removeprefix("- ").partition(" - <https://")
    address, closed, patterns = rest.partition(">")
    if not (name and address and closed) or len(address.split()) > 1:
        return None
    if patterns and not (patterns.startswith(" · `") and patterns.endswith("`")):
        return None
    return Topic(name, "https://" + address, re.findall(r"`([^`]+)`", patterns))


def topics(root=ROOT):
    """Os tópicos do sumário; linha de lista fora do formato reprova, para nenhum tópico sumir calado."""
    found = []
    for number, line in enumerate((root / SUMMARY).read_text(encoding="utf-8").splitlines(), 1):
        if not line.startswith("- "):
            continue
        read = topic(line)
        if not read:
            raise SystemExit(f"{SUMMARY.as_posix()}:{number}: use `- Tópico - <https://...>`, com ` · ` e os padrões entre crases")
        found.append(read)
    names = [known.name for known in found]
    if repeated := {name for name in names if names.count(name) > 1}:
        raise SystemExit(f"Tópico repetido no sumário: {', '.join(sorted(repeated))}")
    if not found:
        raise SystemExit("Sumário da documentação vazio")
    return found


def kotlin_names(source):
    for name, alias in KOTLIN.findall(source):
        full = name.replace("`", "")
        yield alias or full.rsplit(".", 1)[-1], full


def script_names(source):
    for text, module in SCRIPT.findall(source):
        clause = text.strip()
        if not clause.endswith("from"):  # `import "./x.css"` não traz nome nenhum.
            continue
        default, _, braces = clause.removesuffix("from").strip().removeprefix("type ").partition("{")
        for item in [default.strip(" ,\n"), *braces.rstrip("} \n").split(",")]:
            name, _, alias = item.strip().removeprefix("type ").replace("* as ", "").partition(" as ")
            if name:
                yield alias.strip() or name, f"{module}#{name}"


def python_names(source):
    for node in ast.walk(ast.parse(source)):
        if isinstance(node, ast.Import):
            yield from ((item.asname or item.name, item.name) for item in node.names)
        elif isinstance(node, ast.ImportFrom) and node.module:
            yield from ((item.asname or item.name, f"{node.module}.{item.name}") for item in node.names)


def imports(path, source, local=frozenset()):
    """(nome usado no arquivo, API) de cada import externo. Do Python, só o que não é da biblioteca padrão nem `local`."""
    if path.endswith(".py"):
        known = sys.stdlib_module_names | local
        return {(used, api) for used, api in python_names(source) if api.split(".")[0] not in known}
    names = kotlin_names(source) if path.endswith(".kt") else script_names(source)
    return {(used, api) for used, api in names if not api.startswith(OWN)}


def covers(pattern, api):
    return api == pattern or (api.startswith(pattern) and api[len(pattern)] in ".#/")


def topic_of(api, summary):
    """O tópico do padrão mais longo que casa com a API, ou None."""
    matches = [(len(p), topic) for topic in summary for p in topic.patterns if covers(p, api)]
    return max(matches, key=lambda match: match[0])[1] if matches else None


def ignored(path):
    return any(fnmatch(path, glob) for glob in IGNORED)


def local_modules(root):
    return frozenset(path.stem for path in (root / "scripts").glob("*.py"))


def missing(root, summary):
    """As APIs externas importadas sem tópico no sumário, com um arquivo que as usa."""
    tracked = subprocess.check_output(["git", "ls-files"], cwd=root, text=True, encoding="utf-8").splitlines()
    local, found = local_modules(root), {}
    for path in tracked:
        if Path(path).suffix in CODE and not ignored(path) and (root / path).is_file():
            for _, api in imports(path, (root / path).read_text(encoding="utf-8"), local):
                if not topic_of(api, summary):
                    found.setdefault(api, path)
    return found


def section_of(text, title):
    """O texto entre o título e o próximo do mesmo nível; vazio quando a seção falta."""
    return text.replace("\r\n", "\n").partition(title)[2].split("\n## ")[0]


def unjustified(root, summary):
    """Os ADRs sem link oficial com texto depois, na seção da justificativa. Oficial é o site que o sumário já cita."""
    files = sorted((root / ADRS).glob("[0-9]*.md"))
    if not files:
        raise SystemExit("Nenhum ADR em docs/adr")
    sites = {urlsplit(topic.link).netloc for topic in summary}
    return [path.name for path in files
            if not any(urlsplit(link).netloc in sites and not link.startswith(OURS)
                       for link in CITATION.findall(section_of(path.read_text(encoding="utf-8"), JUSTIFICATION)))]


def table(path):
    """As linhas de tabela de um documento, cada uma com as células sem os espaços das pontas."""
    return [[cell.strip() for cell in line.strip().removeprefix("|").removesuffix("|").split("|")]
            for line in path.read_text(encoding="utf-8").splitlines() if line.startswith("|")]


def unknown_classes(root):
    """Os nomes de classe da coluna do código do glossário que o back, o front e os schemas do contrato HTTP não têm."""
    tracked = subprocess.check_output(["git", "ls-files", "erp", "platform", "frontend/packages", "docs/openapi.json"],
                                      cwd=root, text=True, encoding="utf-8").splitlines()
    sources = [root / path for path in tracked if path.endswith((".kt", ".ts", ".tsx", ".json")) and (root / path).is_file()]
    known = {path.stem for path in sources}
    for path in sources:
        known.update(name for found in DECLARED.findall(path.read_text(encoding="utf-8")) for name in found)
    return sorted({name for cells in table(root / GLOSSARY)[2:] for code in re.findall(r"`([^`]+)`", cells[1])
                   for name in CLASS.findall(code)} - known)


def unmapped(root):
    """Os termos com mais de um contexto dono sem linha no mapa, e as linhas do mapa incompletas ou de termo fora do glossário."""
    owners = {}
    for cells in table(root / GLOSSARY):
        if len(cells) != COLUMNS:
            raise SystemExit(f"{GLOSSARY.as_posix()}: a linha de '{cells[0]}' precisa de {COLUMNS} colunas")
        owners.setdefault(cells[0], set()).update(owner.strip() for owner in OWNERS.split(cells[2]))
    rows = table(root / CONTEXT_MAP)[2:]  # Sem o cabeçalho e o traço da única tabela do ADR.
    broken = {cells[0] or "(linha sem conceito)" for cells in rows
              if len(cells) != COLUMNS or not all(cells) or cells[0] not in owners}
    shared = {term for term, contexts in owners.items() if len(contexts) > 1}
    return sorted(broken | shared - {cells[0] for cells in rows})


def added_lines(diff):
    """Arquivo → linhas novas do diff sem contexto."""
    found, path = {}, None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("+") and path:
            found.setdefault(path, []).append(line[1:])
    return found


def touched(path, lines, source, summary, local=frozenset()):
    """Os tópicos que as linhas novas de um arquivo usam."""
    text = "\n".join(lines)
    words = set(re.findall(r"\w+", text))
    found = {topic.name for topic in summary for p in topic.patterns
             if p.startswith("arquivo:") and fnmatch(path, p.removeprefix("arquivo:"))
             or p.startswith("texto:") and p.removeprefix("texto:").lower() in text.lower()}
    if Path(path).suffix in CODE:
        used = [api for name, api in imports(path, source, local) if name in words]
        found |= {topic.name for topic in (topic_of(api, summary) for api in used) if topic}
    return found


def changed_topics(root, base, summary):
    diff = subprocess.check_output(["git", "-c", "core.quotepath=off", "diff", "--no-ext-diff", "-M", "-U0", "--merge-base",
                                    git_ref(base)], cwd=root, text=True, encoding="utf-8", errors="replace")
    local, found = local_modules(root), set()
    for path, lines in added_lines(diff).items():
        if not ignored(path) and (root / path).is_file():
            found |= touched(path, lines, (root / path).read_text(encoding="utf-8", errors="replace"), summary, local)
    return [topic for topic in summary if topic.name in found]


def unproved(body, expected):
    """Os tópicos sem linha com o link e o que se confirmou, na seção da descrição do PR."""
    lines = section_of(body, SECTION).splitlines()
    notes = [line.partition(f"<{topic.link}>")[2].strip(" :.-") and topic.name
             for topic in expected for line in lines if topic.name in line and f"<{topic.link}>" in line]
    return [topic for topic in expected if topic.name not in notes]


def listed(found):
    return "\n".join(f"- {topic.name} - <{topic.link}>: " for topic in found)


def main():
    parser = argparse.ArgumentParser(description="Documentação oficial de cada tópico que a mudança usa.")
    parser.add_argument("--base", help="commit ou ref de onde a mudança partiu")
    parser.add_argument("--evidence", action="store_true", help="confere a descrição do PR, lida da entrada padrão")
    options = parser.parse_args()
    if options.evidence and not options.base:
        parser.error("--evidence precisa de --base")
    summary = topics()
    if gaps := missing(ROOT, summary):
        raise SystemExit("API externa sem tópico em docs/documentacao.md:\n" + "\n".join(f"{a} ({p})" for a, p in sorted(gaps.items())))
    if gaps := unjustified(ROOT, summary):
        raise SystemExit(f"ADR sem '{JUSTIFICATION}' com link oficial e o que a página diz:\n" + "\n".join(gaps))
    if gaps := unmapped(ROOT):
        raise SystemExit(f"Termo de mais de um dono sem linha, linha incompleta ou termo fora do glossário em {CONTEXT_MAP.as_posix()}:\n" + "\n".join(gaps))
    if gaps := unknown_classes(ROOT):
        raise SystemExit(f"Classe citada em {GLOSSARY.as_posix()} que não existe no código:\n" + "\n".join(gaps))
    if not options.base:
        print(f"Sumário da documentação conferido: {len(summary)} tópicos, todo ADR com a justificativa, toda classe do glossário no código e todo termo de mais de um dono no mapa.")
        return
    found = changed_topics(ROOT, options.base, summary)
    if options.evidence:
        if gaps := unproved(sys.stdin.read(), found):
            raise SystemExit(f"Falta em '{SECTION}' na descrição do PR, com o que foi confirmado depois do link:\n{listed(gaps)}")
        print(f"Documentação consultada anotada: {len(found)} tópicos.")
    elif found:
        print(f"Consulte antes do push e anote em '{SECTION}' na descrição do PR:\n{listed(found)}")
    else:
        print("A mudança não usa nenhum tópico do sumário.")


if __name__ == "__main__":
    # O terminal do Windows usa cp1252, que não escreve todos os caracteres do sumário.
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stdin.reconfigure(encoding="utf-8")
    main()
