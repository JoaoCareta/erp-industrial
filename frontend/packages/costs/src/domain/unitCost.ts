import type { components } from "@erp/shared/api/schema";

/** Custo por unidade calculado da ficha de um item, como o servidor o devolve; valor nulo é indeterminado. */
export type ItemCostReading = components["schemas"]["ItemCostReading"];
export type ItemCost = components["schemas"]["ItemCost"];
export type MissingCost = components["schemas"]["MissingCost"];

const gaps = {
  price: (name: string) => "o preço de " + name,
  unit: (name: string) => "o preço de " + name + " na unidade da ficha",
  rate: (name: string) => "o R$/hora de " + name,
  sheet: (name: string) => "a ficha publicada de " + name,
} as const;
// O padrão do ListFormat é a conjunção longa: "a, b e c".
const list = new Intl.ListFormat("pt-BR");

/** O que falta para calcular, na ordem do servidor: "Custo indeterminado: falta o preço de Primer e o R$/hora de Pintura." */
export const missingText = (missing: readonly MissingCost[]) =>
  missing.length ? "Custo indeterminado: falta " + list.format(missing.map((m) => gaps[m.gap](m.name))) + "." : "";
