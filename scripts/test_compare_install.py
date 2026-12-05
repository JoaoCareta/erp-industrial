import argparse

from compare_install import check, inside_repository
from modules import ROOT

BASE = {"erp/", "erp/A.class", "erp/B.class", "META-INF/", "META-INF/erp-industrial.kotlin_module"}
LIBS = {"kotlin-stdlib-2.2.jar"}
SPLIT = {
    "erp-industrial.jar": ["META-INF/", "META-INF/MANIFEST.MF", "META-INF/erp-industrial.kotlin_module", "erp/", "erp/A.class"],
    "erp-kernel.jar": ["META-INF/", "META-INF/MANIFEST.MF", "META-INF/erp-kernel.kotlin_module", "erp/", "erp/B.class"],
    "kotlin-stdlib-2.2.jar": ["kotlin/Unit.class"],
}


def with_jar(name, entries):
    return {**SPLIT, name: entries}


assert check(BASE, LIBS, SPLIT) == []
assert check(BASE, LIBS, with_jar("erp-kernel.jar", ["META-INF/erp-kernel.kotlin_module", "erp/"])) == [
    "entrada ausente: erp/B.class"]
assert check(BASE, LIBS, with_jar("erp-kernel.jar", ["META-INF/erp-kernel.kotlin_module", "erp/B.class", "erp/C.class"])) == [
    "entrada nova: erp/C.class"]
assert check(BASE, LIBS, with_jar("erp-kernel.jar", ["META-INF/erp-kernel.kotlin_module", "erp/B.class", "erp/C.class"]),
             frozenset({"erp/C.class"})) == []
assert check(BASE, LIBS, with_jar("erp-kernel.jar", ["META-INF/erp-kernel.kotlin_module", "erp/A.class", "erp/B.class"])) == [
    "erp/A.class em erp-industrial.jar, erp-kernel.jar"]
assert check(BASE, LIBS, with_jar("erp-kernel.jar", ["erp/B.class"])) == ["erp-kernel.jar: 0 índices kotlin_module"]
assert check(BASE, LIBS, with_jar("jackson-2.21.jar", [])) == ["biblioteca nova: jackson-2.21.jar"]
assert check(BASE, LIBS | {"old.jar"}, SPLIT) == ["biblioteca ausente: old.jar"]
assert inside_repository("docs/qa") == ROOT / "docs" / "qa"
try:
    inside_repository("../fora")
    raise AssertionError("caminho fora do repositório aceito")
except argparse.ArgumentTypeError:
    pass
print("compare_install: ok")
