import { counted } from "@erp/shared/domain/plural";
import { stageName } from "@erp/shared/navigation/routes";

/** Valor da opção "Pronta" no campo Etapa: nenhuma etapa tem nome em branco, porque o servidor apara os nomes. */
export const READY = " ";

/** O nome na tela da etapa em que a peça parou, ou "pronta" (etapa nula, o saldo que a montagem usa). */
export const stockStageLabel = (stage?: string | null): string => (stage == null ? "pronta" : stageName(stage));

/** "Chalé · Corte" ou "Chalé · pronta". */
export const partStageLabel = (name: string, stage?: string | null) => name + " · " + stockStageLabel(stage);

/** Opções do campo Etapa: "Pronta" e as etapas dos roteiros vigentes da peça. */
export const stageOptions = (names: readonly string[]) => [
  { value: READY, label: "Pronta" },
  ...names.map((name) => ({ value: name, label: stageName(name) })),
];

/** A etapa enviada ao servidor: nula na pronta (ou sem escolha). */
export const stageOf = (value?: string): string | null => (value === undefined || value === READY ? null : value);

/** O livre da peça na etapa; a etapa sem saldo tem zero livre. */
export function freeAt(
  part: { free: number; stages: { stage: string; free: number }[] },
  stage: string | null,
): number {
  if (stage === null) return part.free;
  return part.stages.find((row) => row.stage === stage)?.free ?? 0;
}

/** O físico da peça na etapa, que o ajuste do estoque confere; a etapa sem saldo tem zero. */
export function physicalAt(
  part: { physical: number; stages: { stage: string; physical: number }[] },
  stage: string | null,
): number {
  if (stage === null) return part.physical;
  return part.stages.find((row) => row.stage === stage)?.physical ?? 0;
}

/** As etapas que se contam: as dos roteiros vigentes e as que saíram deles com peças paradas. */
export const countedStages = (part: { stageNames: string[]; stages: { stage: string }[] }): string[] => [
  ...new Set([...part.stageNames, ...part.stages.map((row) => row.stage)]),
];

/**
 * Por que parte das livres não vai para as OS: a reserva automática só oferece as que vieram de lançamentos,
 * excedentes e sobras de OS encerradas e ainda não foram dadas a uma OS (ADR 0017). As concluídas
 * no lote de uma OS aberta não são livres: ficam reservadas para ela até o encerramento. A separação do
 * Planejamento usa todas as livres. Vazio quando todas vão.
 */
export function offeredText(free: number, offered: number): string {
  if (offered >= free) return "";
  return (
    "A reserva automática oferece às OS " +
    offered +
    " de " +
    counted(free, "livre", "livres") +
    ": só as que vieram de inventário, ajuste, excedente ou sobra de OS encerrada e ainda não foram dadas a uma OS. As " +
    "concluídas no lote de uma OS aberta não estão entre as livres: ficam reservadas para ela até o encerramento. A " +
    "separação do Planejamento usa todas as livres."
  );
}
