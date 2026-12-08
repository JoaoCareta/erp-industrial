import type { components } from "@erp/shared/api/schema";

export const kindLabels = {
  category: "Família do material",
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

/** Tipos do formulário: matéria-prima e subproduto são o mesmo cadastro de material, separados pela classificação. */
export const formLabels = {
  category: "Família do material",
  unit: "Unidade",
  material: "Matéria-prima",
  subproduct: "Subproduto",
  product: "Produto",
  part: "Peça",
};
export type FormKind = keyof typeof formLabels;
export const formKinds = Object.keys(formLabels) as FormKind[];
export const storedKind = (kind: FormKind): Kind => (kind === "subproduct" ? "material" : kind);

/** Itens do tipo escolhido; um material sem classificação gravada conta como matéria-prima. */
export function itemsOf(catalog: Catalog, kind: FormKind): Item[] {
  const items = catalog[storedKind(kind)];
  if (kind === "material") return items.filter((i) => !i.value.isSubproduct);
  if (kind === "subproduct") return items.filter((i) => i.value.isSubproduct);
  return items;
}

/** A classificação vem do tipo: só materiais a enviam. */
export function withClassification(kind: FormKind, value: ItemValue): ItemValue {
  if (storedKind(kind) === "material") return { ...value, isSubproduct: kind === "subproduct" };
  return Object.fromEntries(Object.entries(value).filter(([key]) => key !== "isSubproduct")) as ItemValue;
}

export function matches(item: Item, query: string): boolean {
  return (item.value.code + " " + item.value.name).toLocaleLowerCase().includes(query.toLocaleLowerCase());
}

export type ContractItem = components["schemas"]["Item"];
