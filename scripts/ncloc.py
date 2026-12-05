"""Linhas de código (sem brancos e comentários) de Kotlin e TypeScript, como o ncloc do Sonar."""
import re
import sys
from pathlib import Path

BLOCK = re.compile(r"/\*.*?\*/", re.S)
LINE = re.compile(r"^\s*//")


def ncloc(text: str) -> int:
    text = BLOCK.sub(lambda m: "\n" * m.group().count("\n"), text)
    return sum(1 for line in text.splitlines() if line.strip() and not LINE.match(line))


def count(root: Path, globs: list[str]) -> tuple[int, int]:
    files = sorted({f for g in globs for f in root.glob(g) if "node_modules" not in f.parts})
    return len(files), sum(ncloc(f.read_text(encoding="utf-8")) for f in files)


if __name__ == "__main__":
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    for name, globs in (("kotlin", ["src/main/**/*.kt", "**/src/main/**/*.kt"]),
                        ("typescript", ["frontend/src/**/*.ts", "frontend/src/**/*.tsx", "frontend/*/src/**/*.ts", "frontend/*/src/**/*.tsx"])):
        files, lines = count(root, globs)
        print(f"{name}: {files} arquivos, ncloc {lines}")
