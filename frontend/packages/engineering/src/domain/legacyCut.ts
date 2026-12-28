import { typedNumber } from "@erp/shared/domain/decimal";
import { itemAt } from "@erp/shared/domain/itemAt";
import type { PublishedPart } from "./part";
import { isRouted, stepName, type RouteStep, type Snapshot, type StepParameter, type StoredStep } from "./sheet";

/** Duas placas eram cortadas juntas em cada ciclo do laser. */
const PLATES_PER_CUT = 2;

/**
 * O corte a laser que o sistema tinha fixo, como as versões publicadas até 15/12/2026 o guardam (ADR 0023). O servidor
 * devolve a versão com o corpo gravado (ADR 0004), então a tela a traduz na leitura para os campos do cliente, com a mesma
 * tabela do `LegacyCut` do servidor. Só este arquivo conhece os campos antigos.
 */
type LegacyCut = {
  thicknessMm?: number | null;
  piecesPerPlate?: number | null;
  piecesPerCut?: number | null;
  minutesPerCut?: number | null;
};
type LegacyRoute = LegacyCut & { steps: StoredStep[]; stageMinutes?: Record<string, number> };
type LegacyInput = PublishedPart["inputs"][number] & { plate?: boolean };

const isMarked = (step: StoredStep) => typeof step !== "string" && "cutting" in step && step.cutting === true;

/** A etapa que levava o corte: a marcada pelo setor; sem marca, a primeira que cita corte ou laser, ou a primeira. */
const cuttingStep = (steps: StoredStep[]) =>
  stepName(steps.find(isMarked) ?? steps.find((step) => /cort|laser/i.test(stepName(step))) ?? itemAt(steps, 0));

const numbers = (values: [name: string, value: number | null | undefined][]): StepParameter[] =>
  values.flatMap(([name, value]) => (value ? [{ kind: "number", name, value }] : []));

/** O ciclo em unidades da ficha: 98 peças a 2 por kit são 49 kits; se não dividem, os minutos é que se multiplicam. */
const cycleOf = (minutes: number, pieces: number, quantity: number) =>
  pieces % quantity === 0
    ? { minutes, every: pieces / quantity }
    : { minutes: typedNumber(minutes * quantity), every: pieces };

/** O roteiro da linha antiga com [to] peças por kit no lugar de [from]: cada ciclo continua com as mesmas peças. */
export const withKitQuantity = (steps: RouteStep[], from: number, to: number): RouteStep[] =>
  steps.map((step) => ({
    ...step,
    parameters: step.parameters?.map((p) =>
      p.minutes && p.every && from && to ? { ...p, ...cycleOf(p.minutes, p.every * from, to) } : p,
    ),
  }));

const nameKey = (parameter: StepParameter) => parameter.name.toLocaleLowerCase("pt-BR");

/** A etapa com os parâmetros do bloco depois dos dela; o nome que o cliente já usa fica com ele. */
function withBlock(stored: StoredStep, block: StepParameter[]): RouteStep {
  const step = typeof stored === "string" ? { name: stored } : stored;
  const own = step.parameters ?? [];
  const taken = new Set(own.map(nameKey));
  const added = block.map((p) => (taken.has(nameKey(p)) ? { ...p, name: p.name + " (laser)" } : p));
  return { ...step, parameters: [...own, ...added] };
}

/** O roteiro com o corte nos parâmetros da etapa dele; a unidade da ficha leva [quantity] peças (1 na ficha da peça). */
function currentRoute<T extends LegacyRoute>(route: T, quantity: number) {
  const { thicknessMm, piecesPerPlate, piecesPerCut, minutesPerCut, ...kept } = route;
  const pieces = piecesPerPlate ? piecesPerPlate * PLATES_PER_CUT : piecesPerCut;
  const cycle: StepParameter | undefined =
    minutesPerCut && pieces
      ? { kind: "time", name: "Tempo de corte", ...cycleOf(minutesPerCut, pieces, quantity) }
      : undefined;
  // Só os minutos ou só as peças nunca fizeram conta: ficam guardados como número.
  const loose = numbers([
    ["Minutos por corte", minutesPerCut],
    ["Peças por placa", piecesPerPlate],
    ["Peças por corte", piecesPerPlate ? null : piecesPerCut],
  ]);
  const block = [...(cycle ? [cycle] : loose), ...numbers([["Espessura (mm)", thicknessMm]])];
  if (!isRouted(route) || !block.length) return kept;
  const cutting = cuttingStep(route.steps);
  const steps = route.steps.map((step) => (stepName(step) === cutting ? withBlock(step, block) : step));
  if (!cycle || !route.stageMinutes) return { ...kept, steps };
  // Com o bloco completo, o minuto antigo da etapa de corte já ficava fora da conta.
  const minutes = Object.entries(route.stageMinutes).filter(([name]) => name !== cutting);
  return { ...kept, steps, stageMinutes: Object.fromEntries(minutes) };
}

/** A ficha da peça gravada, pelos campos do cliente: a placa do corte vira o insumo que rende, de 2 em 2 placas. */
export function currentPart(sheet: PublishedPart & LegacyCut): PublishedPart {
  const inputs = sheet.inputs.map(({ plate, ...input }: LegacyInput) =>
    plate
      ? {
          ...input,
          piecesPerUnit: sheet.piecesPerPlate,
          unitsPerCycle: PLATES_PER_CUT,
          step: input.step ?? cuttingStep(sheet.steps),
        }
      : input,
  );
  return { ...currentRoute(sheet, 1), inputs } as PublishedPart;
}

/** A versão do produto, com as linhas do formato antigo e as fichas das peças congeladas pelos campos do cliente. */
export const currentProduct = (view: Snapshot): Snapshot => ({
  ...view,
  sheet: { ...view.sheet, pieces: view.sheet.pieces.map((piece) => currentRoute(piece, piece.quantity)) },
  partSheets: view.partSheets?.map(({ version, snapshot }) => ({
    version,
    snapshot: { ...snapshot, sheet: currentPart(snapshot.sheet) },
  })),
});
