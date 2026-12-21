import type { StockCategory, StockItem, StockMaterial, UsedIn } from "./movements";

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
/** O tipo da ficha que usa o material: a do kit de produtos (ADR 0028) diz "Kit". */
export const usedInLabels: Record<UsedIn["kind"], string> = { ...itemLabels, bundle: "Kit" };
/** Título e mensagem vazia da relação mostrada abaixo do saldo de cada categoria. */
export const relationLabels: Record<StockCategory, [string, string]> = {
  raw: ["Usado em", "Nenhuma ficha vigente usa esta matéria-prima."],
  subproduct: ["Usado em", "Nenhuma ficha vigente usa este subproduto."],
  product: ["Subprodutos utilizados", "Nenhum subproduto vinculado a este produto nas fichas vigentes."],
  part: ["Usada em", "Nenhuma ficha vigente usa esta peça."],
};

/** Itens da aba: materiais filtrados pela categoria ou a leitura de produtos (carregando ou com erro). */
export function categoryList(
  tab: StockCategory,
  materials: StockMaterial[] | null,
  read: StockItem[] | "error" | null,
): StockItem[] | "error" | null {
  return tab !== "product" && materials ? materials.filter((item) => item.category === tab) : read;
}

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
