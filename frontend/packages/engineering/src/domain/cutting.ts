/**
 * Peças por corte do laser: o corte usa duas placas, então rende o dobro das peças por placa.
 * Fichas antigas guardam `piecesPerCut` diretamente.
 */
export const PLATES_PER_CUT = 2;

export type CutParameters = {
  steps?: string[];
  quantity: number;
  piecesPerPlate?: number | null;
  piecesPerCut?: number | null;
  minutesPerCut?: number | null;
  thicknessMm?: number | null;
};

/**
 * Etapa de corte do roteiro, pela mesma regra do backend (`PieceLine.cuttingStep`): a primeira etapa
 * cujo nome contém "cort" ou "laser", ou a primeira etapa do roteiro.
 */
export function cuttingStep(steps: string[]): string | undefined {
  return steps.find(isCuttingName) ?? steps[0];
}

export function isCuttingName(step: string): boolean {
  return /cort|laser/i.test(step);
}

export function cutCapacity(piece: CutParameters): number | undefined {
  return piece.piecesPerPlate ? PLATES_PER_CUT * piece.piecesPerPlate : (piece.piecesPerCut ?? undefined);
}

/** Minutos por kit na etapa de corte, derivados do rendimento. Outras etapas são informadas à mão. */
export function cuttingMinutesPerKit(piece: CutParameters & { steps: string[] }, step: string): number | undefined {
  const capacity = cutCapacity(piece);
  if (step === cuttingStep(piece.steps) && capacity && piece.minutesPerCut) {
    return (piece.quantity * piece.minutesPerCut) / capacity;
  }
  return undefined;
}
