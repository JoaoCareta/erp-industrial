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

/** Os minutos do Tempo para uma peça (ou kit, ou unidade): 120 min a cada 474 são 120 ÷ 474; sem o "a cada", os digitados. */
export const minutesEach = (time: Pick<components["schemas"]["StepParameter"], "minutes" | "every">) =>
  (time.minutes ?? 0) / (time.every ?? 1);

/**
 * O nome do parâmetro de Tempo sem a unidade que o cadastro do setor escreveu no fim ("Tempo (min por peça)" e
 * "Secagem (minutos)" viram "Tempo" e "Secagem"): a tela acrescenta a unidade certa uma vez só, por peça, por unidade ou por
 * kit, conforme a ficha. Outro parêntese ("Secagem (forno)") fica.
 */
export function timeName(name: string): string {
  const trimmed = name.trimEnd();
  const open = trimmed.lastIndexOf("(");
  if (open <= 0 || !trimmed.endsWith(")")) return name;
  const unit = trimmed
    .slice(open + 1, -1)
    .trim()
    .toLowerCase();
  return unit.startsWith("min") ? trimmed.slice(0, open).trimEnd() : name;
}
