import { INT_MAX } from "@erp/shared/commands/intent";
import { cutCapacity, isCuttingName, type CutParameters } from "./cutting";

export type LaserPiece = CutParameters & { name: string };
export type LaserRow = {
  piece: LaserPiece;
  perCut: number | undefined;
  required: bigint;
  cuts: bigint | null;
  minutes: number | null;
};

/** Peças com corte no roteiro ou com parâmetros de corte preenchidos. */
export function cuttingPieces(pieces: LaserPiece[]): LaserPiece[] {
  return pieces.filter(
    (piece) =>
      !piece.steps ||
      piece.steps.some((step) => isCuttingName(step.name)) ||
      [piece.minutesPerCut, piece.piecesPerPlate, piece.piecesPerCut].some((value) => value != null),
  );
}

/** Cada peça roda seus próprios cortes completos, inclusive o último corte parcialmente ocupado. */
export function laserRows(pieces: LaserPiece[], kits: number): LaserRow[] {
  return cuttingPieces(pieces).map((piece) => {
    const perCut = cutCapacity(piece);
    const required = BigInt(piece.quantity) * BigInt(kits);
    const capacity = BigInt(perCut || 0);
    const cuts = capacity > 0n ? (required + capacity - 1n) / capacity : null;
    const minutes = cuts !== null && piece.minutesPerCut ? Number(cuts) * piece.minutesPerCut : null;
    return { piece, perCut, required, cuts, minutes };
  });
}

export function totalMinutes(rows: LaserRow[]): number | null {
  return rows.every((r) => r.minutes !== null) ? rows.reduce((sum, r) => sum + (r.minutes ?? 0), 0) : null;
}

export function validLot(text: string): number | null {
  const kits = Number(text);
  return Number.isSafeInteger(kits) && kits > 0 && kits <= INT_MAX ? kits : null;
}
