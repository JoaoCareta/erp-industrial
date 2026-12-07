import type { StockCategory, StockItem, StockMaterial } from "./movements";

export const stockCategories: StockCategory[] = ["raw", "subproduct", "product", "part"];
export const categoryLabels: Record<StockCategory, string> = {
  raw: "Matéria-prima",
  subproduct: "Subprodutos",
  product: "Produtos",
  part: "Peças",
};
export const itemLabels: Record<StockCategory, string> = {
  raw: "Material",
  subproduct: "Subproduto",
  product: "Produto",
  part: "Peça",
};
/** Título e mensagem vazia da relação mostrada abaixo do saldo de cada categoria. */
export const relationLabels: Record<StockCategory, [string, string]> = {
  raw: ["Utilizada nos subprodutos", "Nenhuma ficha vigente usa esta matéria-prima para produzir um subproduto."],
  subproduct: [
    "Produtos pai que utilizam este subproduto",
    "Nenhum produto pai utiliza este subproduto na ficha vigente.",
  ],
  product: ["Subprodutos utilizados", "Nenhum subproduto vinculado a este produto nas fichas vigentes."],
  part: ["Usada nos produtos", "Nenhuma ficha vigente usa esta peça."],
};

/** Itens da aba: materiais filtrados pela categoria ou a leitura de produtos (carregando ou com erro). */
export function categoryList(
  tab: StockCategory,
  materials: StockMaterial[] | null,
  read: StockItem[] | "error" | null,
): StockItem[] | "error" | null {
  return tab !== "product" && materials ? materials.filter((item) => item.category === tab) : read;
}

/** Subproduto mostra os produtos pai; matéria-prima, os subprodutos gerados com ela. */
export const relatedItems = (material: StockMaterial) =>
  material.category === "subproduct" ? material.parents : material.subproducts;

/** Aba vizinha pelas setas, Home e End; `undefined` para outras teclas. */
export function nextCategory(current: StockCategory, key: string): StockCategory | undefined {
  const active = stockCategories.indexOf(current);
  const last = stockCategories.length - 1;
  const moves: Record<string, number> = {
    ArrowLeft: (active + last) % stockCategories.length,
    ArrowRight: (active + 1) % stockCategories.length,
    Home: 0,
    End: last,
  };
  return key in moves ? stockCategories[moves[key]] : undefined;
}
