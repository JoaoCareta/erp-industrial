"""E9 da modularização: o installDist tem o mesmo conteúdo do jar único da base, só repartido.

Reprova se a união das entradas de `erp-industrial.jar` e `erp-*.jar` (sem `META-INF/MANIFEST.MF`) diferir das
entradas da base, se um arquivo estiver em dois jars, ou se a lista de jars de terceiros mudar. Cada jar Kotlin
traz o próprio índice `META-INF/<módulo>.kotlin_module`: eles saem da comparação e um por jar é exigido.
"""
import argparse
import re
import sys
import zipfile
from collections import defaultdict
from pathlib import Path

from modules import ROOT

MANIFEST = "META-INF/MANIFEST.MF"
KOTLIN_MODULE = re.compile(r"^META-INF/[^/]+\.kotlin_module$")


def ours(name: str) -> bool:
    return name == "erp-industrial.jar" or name.startswith("erp-")


def check(base: set[str], base_libs: set[str], jars: dict[str, list[str]], accept: frozenset[str] = frozenset()) -> list[str]:
    """`jars` mapeia o nome de cada jar da pasta lib às suas entradas; `accept`, entradas novas já revisadas."""
    problems = []
    libs = {name for name in jars if not ours(name)}
    problems += [f"biblioteca nova: {name}" for name in sorted(libs - base_libs)]
    problems += [f"biblioteca ausente: {name}" for name in sorted(base_libs - libs)]
    owners = defaultdict(list)
    for name, entries in jars.items():
        if not ours(name):
            continue
        indexes = [e for e in entries if KOTLIN_MODULE.match(e)]
        if len(indexes) != 1:
            problems.append(f"{name}: {len(indexes)} índices kotlin_module")
        for entry in entries:
            if entry != MANIFEST and not KOTLIN_MODULE.match(entry):
                owners[entry].append(name)
    problems += [f"{entry} em {', '.join(sorted(names))}" for entry, names in sorted(owners.items())
                 if not entry.endswith("/") and len(names) > 1]
    expected = {e for e in base if not KOTLIN_MODULE.match(e)} | accept
    problems += [f"entrada nova: {e}" for e in sorted(owners.keys() - expected)]
    problems += [f"entrada ausente: {e}" for e in sorted(expected - owners.keys())]
    return problems


def inside_repository(text: str) -> Path:
    """Caminho da linha de comando, aceito só dentro do repositório: a base e o installDist moram nele."""
    path = (ROOT / text).resolve()
    if not path.is_relative_to(ROOT):
        raise argparse.ArgumentTypeError(f"fora do repositório: {text}")
    return path


def read_lines(path: Path) -> set[str]:
    return {line for line in path.read_text(encoding="utf-8").splitlines() if line}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", type=inside_repository, required=True)
    parser.add_argument("--base-libs", type=inside_repository, required=True)
    parser.add_argument("--accept", action="append", default=[], help="entrada nova já revisada (repetível)")
    parser.add_argument("install", type=inside_repository)
    args = parser.parse_args()
    jars = {}
    for jar in sorted((args.install / "lib").glob("*.jar")):
        with zipfile.ZipFile(jar) as archive:
            jars[jar.name] = archive.namelist()
    problems = check(read_lines(args.base), read_lines(args.base_libs), jars, frozenset(args.accept))
    for problem in problems:
        print(problem)
    mine = sum(1 for name in jars if ours(name))
    print(f"{mine} jars do ERP, {len(jars) - mine} de terceiros, {len(problems)} divergências")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
