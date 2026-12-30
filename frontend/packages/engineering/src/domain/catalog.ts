import type { components } from "@erp/shared/api/schema";

export const kindLabels = {
  category: "Família do material",
  unit: "Unidade",
  material: "Material (matéria-prima ou produto intermediário)",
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
  isIntermediateProduct?: boolean;
  /** Kit de produtos (ADR 0028): o produto montado com outros produtos acabados. */
  isBundle?: boolean;
};
/** As grandezas de uma unidade de medida, a mesma lista onde quer que ela se cadastre. */
export const dimensions = ["contagem", "massa", "comprimento", "área", "volume"];
/** A grandeza da lista escrita com outra caixa ("Massa") é a mesma; a de fora dela fica como foi gravada. */
export const knownDimension = (typed: string) => dimensions.find((d) => d === typed.toLowerCase()) ?? typed;

/** Foto escolhida no cadastro; `dataUrl` nula remove a foto salva. */
export type PhotoChange = { dataUrl: string | null };
/** O que o formulário envia: a edição leva a `revision` que a tela mostrava, e o servidor recusa a que já mudou. */
export type ItemSubmission = ItemValue & { photo?: PhotoChange; revision?: number };
export type Item = { id: string; kind: Kind; value: ItemValue; revision?: number };
export type Catalog = Record<Kind, Item[]>;

export const blankValue = (): ItemValue => ({ code: "", name: "", active: true, dimension: "" });
export const emptyCatalog = (): Catalog => ({ category: [], unit: [], material: [], product: [], part: [] });

/**
 * Tipos do formulário: matéria-prima e produto intermediário são o mesmo cadastro de material, separados pela classificação; o kit é um
 * produto marcado (ADR 0028).
 */
export const formLabels = {
  category: "Família do material",
  unit: "Unidade",
  material: "Matéria-prima",
  intermediateProduct: "Produto intermediário",
  product: "Produto",
  bundle: "Kit",
  part: "Peça",
};
export type FormKind = keyof typeof formLabels;
export const formKinds = Object.keys(formLabels) as FormKind[];
const stored: Partial<Record<FormKind, Kind>> = { intermediateProduct: "material", bundle: "product" };
export const storedKind = (kind: FormKind): Kind => stored[kind] ?? (kind as Kind);

/** Itens do tipo escolhido; um material sem classificação gravada conta como matéria-prima, e um produto sem marca, como produto. */
export function itemsOf(catalog: Catalog, kind: FormKind): Item[] {
  const items = catalog[storedKind(kind)];
  if (kind === "material") return items.filter((i) => !i.value.isIntermediateProduct);
  if (kind === "intermediateProduct") return items.filter((i) => i.value.isIntermediateProduct);
  if (kind === "product") return items.filter((i) => !i.value.isBundle);
  if (kind === "bundle") return items.filter((i) => i.value.isBundle);
  return items;
}

/**
 * A classificação vem do tipo: o material manda se é produto intermediário, e o kit, a marca; o produto não a manda, e o servidor mantém a
 * gravada.
 */
export function withClassification(kind: FormKind, value: ItemValue): ItemValue {
  if (storedKind(kind) === "material") return { ...value, isIntermediateProduct: kind === "intermediateProduct" };
  const plain = Object.fromEntries(
    Object.entries(value).filter(([key]) => key !== "isIntermediateProduct" && key !== "isBundle"),
  ) as ItemValue;
  return kind === "bundle" ? { ...plain, isBundle: true } : plain;
}

export function matches(item: Item, query: string): boolean {
  return (item.value.code + " " + item.value.name).toLocaleLowerCase().includes(query.toLocaleLowerCase());
}

export type ContractItem = components["schemas"]["Item"];
