"""Exige pelo menos um caso executado com sucesso nos relatórios JUnit (sem argumento, os do Gradle de todos os módulos)."""
import sys
from xml.etree import ElementTree

from modules import junit_reports


def passed(path):
    return sum(all(case.find(tag) is None for tag in ("skipped", "failure", "error"))
               for case in ElementTree.parse(path).iter("testcase"))


def check(paths):
    count = sum(passed(path) for path in paths)
    if not count:
        raise SystemExit("Nenhum teste aprovado")
    return count


if __name__ == "__main__":
    print(f"{check(sys.argv[1:] or junit_reports())} testes aprovados")
