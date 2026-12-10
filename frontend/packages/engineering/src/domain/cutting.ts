/**
 * Peças por corte do laser: o corte usa duas placas, então rende o dobro das peças por placa.
 * Fichas antigas guardam `piecesPerCut` diretamente.
 */
export const PLATES_PER_CUT = 2;

type NamedStep = { name: string; cutting?: boolean };

export type CutParameters = {
  steps?: NamedStep[];
  quantity: number;
  piecesPerPlate?: number | null;
  piecesPerCut?: number | null;
  minutesPerCut?: number | null;
  thicknessMm?: number | null;
};

/**
 * Etapa de corte do roteiro, pela mesma regra do backend (`cuttingStep`): a primeira marcada pelo setor de corte a laser;
 * sem marca, a primeira cujo nome contém "cort" ou "laser", ou a primeira etapa do roteiro.
 */
export function cuttingStep(steps: NamedStep[]): string | undefined {
  return (steps.find((step) => step.cutting) ?? steps.find((step) => isCuttingName(step.name)) ?? steps[0])?.name;
}

export function isCuttingName(step: string): boolean {
  return /cort|laser/i.test(step);
}

export function cutCapacity(piece: CutParameters): number | undefined {
  return piece.piecesPerPlate ? PLATES_PER_CUT * piece.piecesPerPlate : (piece.piecesPerCut ?? undefined);
}

/** Minutos por kit calculados na etapa de corte pelo rendimento; somam-se aos parâmetros de tempo da etapa. */
export function cuttingMinutesPerKit(piece: CutParameters & { steps: NamedStep[] }, step: string): number | undefined {
  const capacity = cutCapacity(piece);
  if (step === cuttingStep(piece.steps) && capacity && piece.minutesPerCut) {
    return (piece.quantity * piece.minutesPerCut) / capacity;
  }
  return undefined;
}
