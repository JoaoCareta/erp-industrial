"""Confere os artefatos Maven resolvidos contra os avisos publicados no OSV."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import urllib.request

from modules import lockfiles


def fetch(url, body=None):
    payload = json.dumps(body).encode() if body else None
    req = urllib.request.Request(url, data=payload, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=40) as response:
        return json.load(response)


def severity(score):
    for floor, level in ((9, "CRITICAL"), (7, "HIGH"), (4, "MEDIUM")):
        if score >= floor:
            return level
    return "LOW"


def inspect(advisory):
    doc = fetch("https://api.osv.dev/v1/vulns/" + advisory)
    level = doc.get("database_specific", {}).get("severity")
    if not level:
        score = fetch("https://api.deps.dev/v3/advisories/" + advisory).get("cvss3Score")
        if score is None:
            raise ValueError("Severidade pendente de análise: " + advisory)
        level = severity(score)
    return advisory, level


def vulnerabilities(queries):
    """Os identificadores dos avisos de cada consulta, seguindo `next_page_token` até a última página de todas."""
    found = [[] for _ in queries]
    pending = list(enumerate(queries))
    while pending:
        results = fetch("https://api.osv.dev/v1/querybatch", {"queries": [query for _, query in pending]})["results"]
        if len(results) != len(pending):
            raise RuntimeError("Inventário Maven incompleto")
        following = []
        for (index, query), result in zip(pending, results, strict=True):
            found[index].extend(issue["id"] for issue in result.get("vulns", []))
            if result.get("next_page_token"):
                following.append((index, {**query, "page_token": result["next_page_token"]}))
        pending = following
    return found


def main():
    # Os locks dos módulos; o do build-logic (classpath dos plugins do Gradle) fica fora, como antes da divisão.
    coordinates = sorted({s.split("=")[0] for path in lockfiles() if path.parent.name != "build-logic"
                          for s in path.read_text().splitlines() if s and not s.startswith("#") and ":" in s})
    packages = [c.rsplit(":", 1) for c in coordinates]
    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in packages]
    advisories = {}
    for coordinate, issues in zip(coordinates, vulnerabilities(queries), strict=True):
        for issue in issues:
            advisories.setdefault(issue, []).append(coordinate)
    with ThreadPoolExecutor(max_workers=8) as pool:
        levels = dict(pool.map(inspect, advisories))
    Path("reports").mkdir(exist_ok=True)
    report = {i: {"severity": levels[i], "packages": p} for i, p in advisories.items()}
    Path("reports/maven-advisories.json").write_text(json.dumps(report, indent=2))
    critical = [i for i in levels if levels[i] == "CRITICAL"]
    print(f"{len(packages)} dependências Maven consultadas; {len(critical)} avisos críticos.")
    if critical:
        raise SystemExit(", ".join(critical))


if __name__ == "__main__":
    main()
