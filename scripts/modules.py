"""Lista única dos módulos do Gradle para os scripts do harness. Nenhuma lista volta vazia: vazio reprova."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INCLUDE = re.compile(r"\binclude\(([^)]*)\)")


def present(found, what):
    if not found:
        raise SystemExit(f"Nenhum {what} encontrado")
    return found


def modules(root=ROOT):
    """Pastas dos projetos do `include(...)` do settings; sem include, a raiz."""
    if not (root / "settings.gradle.kts").is_file():
        raise SystemExit(f"settings.gradle.kts ausente em {root}")
    settings = re.sub(r"//.*", "", (root / "settings.gradle.kts").read_text(encoding="utf-8"))
    folders = [root / name.strip(":").replace(":", "/")
               for args in INCLUDE.findall(settings) for name in re.findall(r'"([^"]+)"', args)]
    if missing := [folder.relative_to(root).as_posix() for folder in folders if not folder.is_dir()]:
        raise SystemExit(f"Módulo sem pasta: {', '.join(missing)}")
    return folders or [root]


def main_roots(root=ROOT):
    return present([m / "src/main/kotlin" for m in modules(root) if (m / "src/main/kotlin").is_dir()], "src/main/kotlin")


def junit_reports(root=ROOT):
    return present([p for m in modules(root) for p in sorted(m.glob("build/test-results/test/TEST-*.xml"))],
                   "relatório JUnit do Gradle")


def build_files(root=ROOT):
    logic = [p for p in (root / "build-logic").rglob("*.gradle.kts") if "build" not in p.relative_to(root).parts[1:]]
    files = [p for folder in (root, *modules(root)) for p in sorted(folder.glob("*.gradle.kts"))] + sorted(logic)
    return present(list(dict.fromkeys(files)), "*.gradle.kts")


def lockfiles(root=ROOT):
    files = [folder / "gradle.lockfile" for folder in (root, *modules(root), root / "build-logic")]
    return present(list(dict.fromkeys(p for p in files if p.is_file())), "gradle.lockfile")
