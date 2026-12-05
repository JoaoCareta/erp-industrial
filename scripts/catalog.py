"""Confere o índice humano contra os arquivos de resolução usados pelo build."""
import json
import re

from modules import ROOT, build_files, lockfiles


def check(root=ROOT):
    gradle = [line for path in lockfiles(root) for line in path.read_text().splitlines()]
    # O settings lista projetos ("platform:kernel"), que o padrão de dependência confundiria com group:artifact.
    build = "\n".join(path.read_text() for path in build_files(root) if path.name != "settings.gradle.kts")
    package = json.loads((root / "frontend/package.json").read_text())
    lock = json.loads((root / "frontend/package-lock.json").read_text())["packages"]
    seen = set()
    for line in (root / "docs/versoes.md").read_text(encoding="utf8").splitlines():
        if " | [API]" not in line:
            continue
        name, version, _, source, *_ = [v.strip() for v in line.strip("|").split("|")]
        seen.add(name)
        if source == "gradle.lockfile":
            valid = any(s.startswith(f"{name}:{version}=") for s in gradle)
        elif source.endswith("package-lock.json"):
            valid = lock["node_modules/" + name]["version"] == version
        else:
            valid = version in (root / source).read_text()
        if not valid:
            raise SystemExit(f"Divergência no catálogo: {name} {version}")
    if not seen:
        raise SystemExit("Catálogo vazio: nenhuma linha com [API] em docs/versoes.md")
    required = set(package["dependencies"]) | set(package["devDependencies"])
    required.update(re.findall(r'"([a-zA-Z][\w.-]+:[\w.-]+)(?::[^"]+)?"', build))
    if required - seen:
        raise SystemExit(f"Faltam dependências no catálogo: {required - seen}")
    return seen


if __name__ == "__main__":
    print(f"Catálogo verificado: {len(check())} componentes.")
