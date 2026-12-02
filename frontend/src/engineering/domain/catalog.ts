import type { components } from "../../shared/api/schema";

export const kindLabels = {
  category: "Categoria",
  unit: "Unidade",
  material: "Material (matéria-prima ou subproduto)",
  product: "Produto",
  part: "Peça",
};
export type Kind = keyof typeof kindLabels;
export const kinds = Object.keys(kindLabels) as Kind[];

export type ItemValue = {
  code: string;
  name: string;
  active: boolean;
  dimension: string;
  categoryId?: string;
  unitId?: string;
  isSubproduct?: boolean;
};
/** Foto escolhida no cadastro; `dataUrl` nula remove a foto salva. */
export type PhotoChange = { dataUrl: string | null };
export type Item = { id: string; kind: Kind; value: ItemValue };
export type Catalog = Record<Kind, Item[]>;

export const blankValue = (): ItemValue => ({ code: "", name: "", active: true, dimension: "" });
export const emptyCatalog = (): Catalog => ({ category: [], unit: [], material: [], product: [], part: [] });

/** Matérias-primas que podem ser destino da produção: ativas e com unidade de referência ativa. */
export function outputMaterials(catalog: Catalog): { item: Item; unitCode: string }[] {
  return catalog.material.flatMap((item) => {
    const unit = catalog.unit.find((u) => u.id === item.value.unitId && u.value.active);
    return item.value.active && unit ? [{ item, unitCode: unit.value.code }] : [];
  });
}

export function matches(item: Item, query: string): boolean {
  return (item.value.code + " " + item.value.name).toLocaleLowerCase().includes(query.toLocaleLowerCase());
}

export type ContractItem = components["schemas"]["Item"];
