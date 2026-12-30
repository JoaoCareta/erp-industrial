"""Lista única dos módulos do Gradle, e a ref do git, para os scripts do harness. Nenhuma lista volta vazia: vazio reprova."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INCLUDE = re.compile(r"\binclude\(([^)]*)\)")
KOTLIN_MAIN = "src/main/kotlin"
BUILD_SCRIPT = "*.gradle.kts"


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
    return present([m / KOTLIN_MAIN for m in modules(root) if (m / KOTLIN_MAIN).is_dir()], KOTLIN_MAIN)


def junit_reports(root=ROOT):
    return present([p for m in modules(root) for p in sorted(m.glob("build/test-results/test/TEST-*.xml"))],
                   "relatório JUnit do Gradle")


def build_files(root=ROOT):
    logic = [p for p in (root / "build-logic").rglob(BUILD_SCRIPT) if "build" not in p.relative_to(root).parts[1:]]
    files = [p for folder in (root, *modules(root)) for p in sorted(folder.glob(BUILD_SCRIPT))] + sorted(logic)
    return present(list(dict.fromkeys(files)), BUILD_SCRIPT)


def lockfiles(root=ROOT):
    files = [folder / "gradle.lockfile" for folder in (root, *modules(root), root / "build-logic")]
    return present(list(dict.fromkeys(p for p in files if p.is_file())), "gradle.lockfile")


def git_ref(value):
    """O nome de ref ou commit, também contado a partir de outro (`HEAD~1`), e só ele: "--output=x" viraria opção do git."""
    if not re.fullmatch(r"\w[\w./~^-]*", value, re.ASCII):
        raise SystemExit(f"--base inválido: {value!r}")
    return value
