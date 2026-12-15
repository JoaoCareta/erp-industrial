import { INT_MAX } from "@erp/shared/commands/intent";
import { timeName } from "@erp/shared/domain/parameters";
import { cutCapacity, cuttingStep, isCuttingName, type CutParameters } from "./cutting";
import type { RouteStep } from "./sheet";

export type CyclePiece = Omit<CutParameters, "steps"> & { name: string; steps?: RouteStep[] };
/** A carga de uma peça num tempo por ciclo: o parâmetro [time] do setor ou, sem nome, o bloco do corte a laser. */
export type CycleRow = {
  piece: CyclePiece;
  time: string | undefined;
  perCycle: number | undefined;
  minutesPerCycle: number | undefined;
  required: bigint;
  cycles: bigint | null;
  minutes: number | null;
};
/** Uma etapa com tempo por ciclo: as cargas e o total dela, nulo enquanto falta o tempo de alguma peça. */
export type CycleStage = { step: string; rows: CycleRow[]; minutes: number | null };

/** A etapa do bloco do laser na peça sem roteiro, do formato mais antigo. */
const CUTTING = "Corte";

/** Cada peça roda os próprios ciclos completos, inclusive o último, parcialmente ocupado. */
function cycleRow(piece: CyclePiece, kits: number, time: string | undefined, cycle: [number?, number?]): CycleRow {
  const [perCycle, minutesPerCycle] = cycle;
  const required = BigInt(piece.quantity) * BigInt(kits);
  const capacity = BigInt(perCycle || 0);
  const cycles = capacity > 0n ? (required + capacity - 1n) / capacity : null;
  const minutes = cycles !== null && minutesPerCycle ? Number(cycles) * minutesPerCycle : null;
  return { piece, time, perCycle, minutesPerCycle, required, cycles, minutes };
}

/**
 * A peça tem a linha do bloco do laser com algum campo dele preenchido. Sem nenhum, ela entra pendente quando a etapa de corte
 * não tem tempo nenhum: o total não pode parecer completo sem ela.
 */
const usesCutBlock = (piece: CyclePiece) =>
  !piece.steps ||
  piece.steps.some((step) => isCuttingName(step.name) && !step.parameters?.some((p) => p.kind === "time")) ||
  [piece.minutesPerCut, piece.piecesPerPlate, piece.piecesPerCut].some((value) => value != null);

/** As cargas da peça, cada uma com a etapa: o bloco do laser e cada Tempo com "a cada". O Tempo por peça não tem ciclo. */
function pieceLoads(piece: CyclePiece, kits: number): [step: string, row: CycleRow][] {
  const steps = piece.steps ?? [];
  const timed = steps.flatMap((step) =>
    (step.parameters ?? [])
      .filter((p) => p.kind === "time" && (p.every ?? 1) > 1)
      .map((p): [string, CycleRow] => [
        step.name,
        cycleRow(piece, kits, timeName(p.name), [p.every ?? undefined, p.minutes ?? undefined]),
      ]),
  );
  if (!usesCutBlock(piece)) return timed;
  const block = cycleRow(piece, kits, undefined, [cutCapacity(piece), piece.minutesPerCut ?? undefined]);
  return [[cuttingStep(steps) ?? CUTTING, block], ...timed];
}

/**
 * O planejamento por ciclo de [kits] kits, uma entrada por etapa, na ordem em que aparecem; o servidor casa etapas sem
 * diferenciar maiúsculas. Os totais não se somam: cada etapa roda nas máquinas dela.
 */
export function cycleStages(pieces: CyclePiece[], kits: number): CycleStage[] {
  const stages = new Map<string, { step: string; rows: CycleRow[] }>();
  for (const [step, row] of pieces.flatMap((piece) => pieceLoads(piece, kits))) {
    const key = step.toLocaleLowerCase("pt-BR");
    const stage = stages.get(key) ?? { step, rows: [] };
    stage.rows.push(row);
    stages.set(key, stage);
  }
  return [...stages.values()].map((stage) => ({ ...stage, minutes: totalMinutes(stage.rows) }));
}

function totalMinutes(rows: CycleRow[]): number | null {
  return rows.every((r) => r.minutes !== null) ? rows.reduce((sum, r) => sum + (r.minutes ?? 0), 0) : null;
}

export function validLot(text: string): number | null {
  const kits = Number(text);
  return Number.isSafeInteger(kits) && kits > 0 && kits <= INT_MAX ? kits : null;
}
