import { INT_MAX } from "@erp/shared/commands/intent";
import { timeName } from "@erp/shared/domain/parameters";
import type { RouteStep, StepParameter } from "./sheet";

/** A peça com o roteiro dela, ou o produto com o dele: [quantity] por kit. */
export type CyclePiece = { name: string; quantity: number; steps: RouteStep[] };
/** A carga de uma peça num Tempo com "a cada": [perCycle] peças saem em [minutesPerCycle] minutos. */
export type CycleRow = {
  piece: CyclePiece;
  time: string;
  perCycle: number;
  minutesPerCycle: number;
  required: bigint;
  cycles: bigint;
  minutes: number;
};
/** Uma etapa com tempo por ciclo: as cargas, o total delas e as peças que passam pela etapa fora desse total. */
export type CycleStage = { step: string; rows: CycleRow[]; minutes: number; outside: string[] };

const key = (step: string) => step.toLocaleLowerCase("pt-BR");

/** A carga do tempo [p]: a peça roda os próprios ciclos completos, inclusive o último, parcialmente ocupado. */
function cycleRow(piece: CyclePiece, kits: number, p: StepParameter): CycleRow[] {
  const { minutes: minutesPerCycle, every: perCycle } = p;
  // O Tempo por peça não tem ciclo.
  if (p.kind !== "time" || !minutesPerCycle || !perCycle || perCycle === 1) return [];
  const required = BigInt(piece.quantity) * BigInt(kits);
  const cycles = (required + BigInt(perCycle) - 1n) / BigInt(perCycle);
  const minutes = Number(cycles) * minutesPerCycle;
  return [{ piece, time: timeName(p.name), perCycle, minutesPerCycle, required, cycles, minutes }];
}

/**
 * O planejamento por ciclo de [kits] kits, uma entrada por etapa, na ordem em que aparecem; o servidor casa etapas sem
 * diferenciar maiúsculas. Os totais não se somam: cada etapa roda nas máquinas dela.
 */
export function cycleStages(pieces: CyclePiece[], kits: number): CycleStage[] {
  const stages = new Map<string, Omit<CycleStage, "outside">>();
  for (const piece of pieces)
    for (const { name: step, parameters = [] } of piece.steps)
      for (const row of parameters.flatMap((p) => cycleRow(piece, kits, p))) {
        const stage = stages.get(key(step)) ?? { step, rows: [], minutes: 0 };
        stage.rows.push(row);
        stage.minutes += row.minutes;
        stages.set(key(step), stage);
      }
  return [...stages].map(([name, stage]) => {
    const through = pieces.filter((piece) => piece.steps.some((step) => key(step.name) === name));
    return { ...stage, outside: through.filter((p) => stage.rows.every((r) => r.piece !== p)).map((p) => p.name) };
  });
}

export function validLot(text: string): number | null {
  const kits = Number(text);
  return Number.isSafeInteger(kits) && kits > 0 && kits <= INT_MAX ? kits : null;
}
