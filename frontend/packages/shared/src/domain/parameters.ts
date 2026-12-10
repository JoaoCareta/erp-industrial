import type { components } from "../api/schema";

/** Parâmetro cadastrado no setor: o tipo e o nome do campo que o cartão da etapa desse setor mostra. */
export type SectorParameter = components["schemas"]["SectorParameter"];
export type ParameterKind = SectorParameter["kind"];

/** Rótulo de cada tipo de parâmetro, na ordem em que o cadastro do setor os oferece. */
export const parameterKinds: Record<ParameterKind, string> = {
  info: "Informativo",
  number: "Número",
  time: "Tempo",
  material: "Material",
};
