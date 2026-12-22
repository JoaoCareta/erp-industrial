import type { StockCategory, UsedIn } from "./movements";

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
/** As abas do Estoque, na ordem da tela. */
export const stockTabs = (["raw", "subproduct", "product", "part"] as const).map((id) => ({
  id,
  label: categoryLabels[id],
}));
/** O tipo da ficha que usa o material: a do kit de produtos (ADR 0028) diz "Kit". */
export const usedInLabels: Record<UsedIn["kind"], string> = { ...itemLabels, bundle: "Kit" };
/** Título e mensagem vazia da relação mostrada abaixo do saldo de cada categoria. */
export const relationLabels: Record<StockCategory, [string, string]> = {
  raw: ["Usado em", "Nenhuma ficha vigente usa esta matéria-prima."],
  subproduct: ["Usado em", "Nenhuma ficha vigente usa este subproduto."],
  product: ["Subprodutos utilizados", "Nenhum subproduto vinculado a este produto nas fichas vigentes."],
  part: ["Usada em", "Nenhuma ficha vigente usa esta peça."],
};
