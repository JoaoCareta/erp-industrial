import { stageName } from "@erp/shared/navigation/routes";
import type { Catalog, Item } from "./catalog";
import type { EditablePart } from "./part";
import { isBundled, isPiece, type EditableSheet, type RouteStep } from "./sheet";
import type { EditableIntermediateProduct } from "./intermediateProduct";

/** O que o rascunho salvo já traz preenchido, por bloco da ficha: o título do bloco e os nomes dele. */
export type Filled = { label: string; names: string }[];

const names = (items: Item[], ids: string[]) =>
  ids.flatMap((id) => items.find((i) => i.id === id)?.value.name ?? []).join(", ");
const route = (steps: RouteStep[]) => steps.map((step) => stageName(step.name)).join(", ");
const blocks = (filled: Record<string, string>): Filled =>
  Object.entries(filled).flatMap(([label, text]) => (text ? { label, names: text } : []));

/** A ficha do produto intermediário e a da peça trazem os mesmos dois blocos. */
const filledInputs = (lines: { materialId: string }[], steps: RouteStep[], all: Catalog): Filled =>
  blocks({
    Insumos: names(
      all.material,
      lines.map((l) => l.materialId),
    ),
    Etapas: route(steps),
  });

export const filledIntermediateProduct = ({ lines, steps }: EditableIntermediateProduct, all: Catalog): Filled =>
  filledInputs(lines, steps, all);

export const filledPart = ({ lines, route: { steps } }: EditablePart, all: Catalog): Filled =>
  filledInputs(lines, steps, all);

export const filledProduct = ({ lines, productSteps }: EditableSheet, all: Catalog): Filled =>
  blocks({
    Produtos: names(
      all.product,
      lines.flatMap(({ item }) => (isBundled(item) ? item.productId : [])),
    ),
    Peças: names(
      all.part,
      lines.flatMap(({ item }) => (isPiece(item) ? item.partId : [])),
    ),
    "Itens diretos": names(
      all.material,
      lines.flatMap(({ item }) => (isPiece(item) || isBundled(item) ? [] : item.materialId)),
    ),
    "Etapas do produto": route(productSteps),
  });
