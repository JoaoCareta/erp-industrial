import type { StockCategory, UsedIn } from "./movements";

export const categoryLabels: Record<StockCategory, string> = {
  raw: "Matéria-prima",
  intermediateProduct: "Produtos intermediários",
  product: "Produtos",
  part: "Peças",
};
export const itemLabels: Record<StockCategory, string> = {
  raw: "Material",
  intermediateProduct: "Produto intermediário",
  product: "Produto",
  part: "Peça",
};
/** As abas do Estoque, na ordem da tela. */
export const stockTabs = (["raw", "intermediateProduct", "product", "part"] as const).map((id) => ({
  id,
  label: categoryLabels[id],
}));
/** O tipo da ficha que usa o material: a do kit de produtos (ADR 0028) diz "Kit". */
export const usedInLabels: Record<UsedIn["kind"], string> = { ...itemLabels, bundle: "Kit" };
/** Título e mensagem vazia da relação mostrada abaixo do saldo de cada categoria. */
export const relationLabels: Record<StockCategory, [string, string]> = {
  raw: ["Usado em", "Nenhuma ficha vigente usa esta matéria-prima."],
  intermediateProduct: ["Usado em", "Nenhuma ficha vigente usa este produto intermediário."],
  product: [
    "Produtos intermediários utilizados",
    "Nenhum produto intermediário vinculado a este produto nas fichas vigentes.",
  ],
  part: ["Usada em", "Nenhuma ficha vigente usa esta peça."],
};
