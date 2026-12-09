/** Valor da opção "Pronta" no campo Etapa: nenhuma etapa tem nome em branco, porque o servidor apara os nomes. */
export const READY = " ";

/** A etapa em que a peça parou, ou "pronta" (etapa nula, o saldo que a montagem usa). */
export const stockStageLabel = (stage?: string | null): string => stage ?? "pronta";

/** "Chalé · Corte" ou "Chalé · pronta". */
export const partStageLabel = (name: string, stage?: string | null) => name + " · " + stockStageLabel(stage);

/** Opções do campo Etapa: "Pronta" e as etapas dos roteiros vigentes da peça. */
export const stageOptions = (names: readonly string[]) => [
  { value: READY, label: "Pronta" },
  ...names.map((name) => ({ value: name, label: name })),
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
