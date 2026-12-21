"""Check the V1 Village work order printed by Chromium after publication of V2."""
import sys
from pathlib import Path

from pypdf import PdfReader


def compact(value: str) -> str:
    # Embedded font spacing can split a word across text runs (e.g. "V erde").
    return "".join(value.split())


def check_order_pdf(path: Path, order_number: str) -> None:
    pages = PdfReader(path).pages
    assert len(pages) >= 2, "The fixture must exercise a routing table continued onto another page"
    heading = compact(f"{order_number} · Vila Natalina 1 -Vermelha (Montagem Interna) · Ficha técnica V1")
    texts = []
    for number, page in enumerate(pages, 1):
        width, height = float(page.mediabox.width), float(page.mediabox.height)
        assert abs(width - 595) < 2 and abs(height - 842) < 2, f"Page {number} is not A4: {width} × {height}"
        text = compact(page.extract_text())
        # A tabela do roteiro começa onde a fonte do sistema a deixa: a página só com o cabeçalho da OS não a tem.
        if compact("Peça Por unidade No lote Roteiro Assinatura") in text:
            assert heading in text, f"Missing order or V1 heading on page {number}"
        else:
            assert compact(f"{order_number}") in text and compact("Ficha técnica V1") in text, (
                f"Missing order number or V1 on page {number}"
            )
        texts.append(text)
    assert any(compact("Peça Por unidade No lote Roteiro Assinatura") in text for text in texts), "No routing table printed"

    all_text = "\n".join(texts)
    for line in (
        "150 unidades",
        "Placa MDF 2,5mm UF Branca · 30 PL no lote",
        "Placa MDF 2,5mm UF Vermelha · 19,5 PL no lote",
        "Placa MDF 2,5mm UF Verde · 3 PL no lote",
        "Caixa 29x18x11 · 150 CX no lote",
    ):
        assert all_text.count(compact(line)) == 1, f"Expected one printed occurrence of {line!r}"
    for line in ("Roteiro exclusivo V2", "Ficha técnica V2", "Imprimir OS", "Liberar OS"):
        assert compact(line) not in all_text, f"Unexpected printed text: {line}"

    cut = "Corte Laser → Limpeza → Emb. Parcial"
    parts = [
        ("Casinha Branca", 2, cut), ("Casinha Vermelha", 2, cut),
        ("Moinho Branco", 1, cut), ("Moinho Vermelho", 1, cut),
        ("Igreja Branca", 1, cut), ("Igreja Vermelha", 1, cut),
        ("Chalé A Branca", 1, cut), ("Chalé A Vermelha", 1, cut),
        ("Chalé B Branca", 1, cut), ("Chalé B Vermelha", 1, cut),
        ("Arvore Verde", 2, cut), ("[MONTAGEM FINAL]", 1, "Checklist → Embalagem Final → Etiquetagem"),
    ]
    previous = -1
    for name, per_kit, route in parts:
        row = compact(f"{name} {per_kit} {150 * per_kit} {route}")
        assert all_text.count(row) == 1, f"Missing, split or repeated printed row for {name}"
        position = all_text.index(row)
        assert position > previous, f"Unexpected routing order for {name}"
        previous = position


if __name__ == "__main__":
    check_order_pdf(Path(sys.argv[1]), sys.argv[2])
