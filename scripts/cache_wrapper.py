"""Usa a cadeia de confiança do sistema para obter a distribuição verificada do wrapper."""
import hashlib
import os
from pathlib import Path
import re
import shutil
import tempfile
import urllib.request

props = {}
for line in Path("gradle/wrapper/gradle-wrapper.properties").read_text().splitlines():
    key, found, value = line.partition("=")
    if found:
        props[key] = value
# Só baixa do servidor oficial do Gradle: o endereço é montado aqui; do arquivo vem só o nome da distribuição.
DISTRIBUTIONS = "https://services.gradle.org/distributions/"
archive = props["distributionUrl"].replace("\\:", ":").removeprefix(DISTRIBUTIONS)
if not re.fullmatch(r"gradle-[0-9][0-9A-Za-z.-]*-(bin|all)\.zip", archive):
    raise ValueError("distributionUrl fora de " + DISTRIBUTIONS)
url = DISTRIBUTIONS + archive
number = int.from_bytes(hashlib.md5(url.encode(), usedforsecurity=False).digest(), "big")
key = ""
while number:
    number, digit = divmod(number, 36)
    key = "0123456789abcdefghijklmnopqrstuvwxyz"[digit] + key
root = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
folder = root / props["distributionPath"] / archive.removesuffix(".zip") / key
folder.mkdir(parents=True, exist_ok=True)
with tempfile.NamedTemporaryFile(dir=folder, delete=False) as out:
    temp = Path(out.name)
try:
    with urllib.request.urlopen(url, timeout=60) as source, temp.open("wb") as target:
        shutil.copyfileobj(source, target)
    digest = hashlib.sha256()
    with temp.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024*1024), b""):
            digest.update(chunk)
    if digest.hexdigest() != props["distributionSha256Sum"]:
        raise ValueError("SHA-256 da distribuição diverge do wrapper")
    temp.replace(folder / archive)
finally:
    temp.unlink(missing_ok=True)
