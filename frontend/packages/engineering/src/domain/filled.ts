import type { Catalog, Item } from "./catalog";
import type { EditablePart } from "./part";
import { isPiece, type EditableSheet, type RouteStep } from "./sheet";
import type { EditableSubproduct } from "./subproduct";

/** O que o rascunho salvo já traz preenchido, por bloco da ficha: o título do bloco e os nomes dele. */
export type Filled = { label: string; names: string }[];

const names = (items: Item[], ids: string[]) =>
  ids.flatMap((id) => items.find((i) => i.id === id)?.value.name ?? []).join(", ");
const route = (steps: RouteStep[]) => steps.map((step) => step.name).join(", ");
const blocks = (filled: Record<string, string>): Filled =>
  Object.entries(filled).flatMap(([label, text]) => (text ? { label, names: text } : []));

export const filledSubproduct = ({ lines, steps }: EditableSubproduct, all: Catalog): Filled =>
  blocks({
    "Matérias-primas": names(
      all.material,
      lines.map((l) => l.materialId),
    ),
    Etapas: route(steps),
  });

export const filledPart = ({ lines, route: { steps } }: EditablePart, all: Catalog): Filled =>
  blocks({
    Insumos: names(
      all.material,
      lines.map((l) => l.materialId),
    ),
    Etapas: route(steps),
  });

export const filledProduct = ({ lines, productSteps }: EditableSheet, all: Catalog): Filled =>
  blocks({
    Peças: names(
      all.part,
      lines.flatMap(({ item }) => (isPiece(item) ? item.partId : [])),
    ),
    "Itens diretos": names(
      all.material,
      lines.flatMap(({ item }) => (isPiece(item) ? [] : item.materialId)),
    ),
    "Etapas do produto": route(productSteps),
  });
