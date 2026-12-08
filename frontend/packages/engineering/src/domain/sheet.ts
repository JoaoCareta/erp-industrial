import type { components } from "@erp/shared/api/schema";
import { decimalFromNumber, JsonDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { Item } from "./catalog";
import type { CutParameters } from "./cutting";

/** Placas por corte nas fichas antigas, que guardavam peças por corte. */
const PLATES_PER_CUT = 2;

export type Piece = {
  partId: string;
  quantity: number;
  steps: string[];
  stageMinutes?: Record<string, number>;
  thicknessMm?: number;
  piecesPerPlate?: number;
  piecesPerCut?: number;
  minutesPerCut?: number;
};
export type Output = { materialId: string; unitId: string } | null;
/** Linha de material como o contrato a publica: quantidade em número JSON. */
export type PublishedMaterial = { materialId: string; quantity: number; unitId: string };
export type PublishedSheet = { pieces: Piece[]; materials: PublishedMaterial[]; output?: Output };
/** A ficha publicada de uma peça, congelada na versão do produto que a usa pela ficha dela (composição, 4.2). */
export type FrozenPart = { version: number; snapshot: { part: Item; sheet: components["schemas"]["PartSheet"] } };
export type Snapshot = {
  version: number;
  sheet: PublishedSheet;
  parts: Item[];
  materials: { material: Item; unit: Item }[];
  product: Item;
  output?: { materialCode: string; materialName: string; unitCode: string } | null;
  /** Ausente no formato antigo, em que o roteiro e o corte estão na linha da peça. */
  partSheets?: FrozenPart[];
};

/** No editor a quantidade de material é texto decimal: `0.1` não passa por ponto flutuante até o servidor. */
export type MaterialLine = { materialId: string; quantity: string; unitId: string };
export type SheetLine = { key: number; item: Piece | MaterialLine };
/** Composição, 6.4: o editor não tem destino da produção; a ficha antiga com destino continua lida pela publicação. */
export type EditableSheet = { lines: SheetLine[] };
type SheetRequest = {
  pieces: Piece[];
  materials: { materialId: string; quantity: JsonDecimal; unitId: string }[];
};

export const standardSteps = ["corte", "lixamento", "pintura", "montagem"];
/** Limite de caracteres do nome da etapa, o mesmo do servidor. */
export const STEP_NAME_MAX = 80;

/**
 * Etapas oferecidas no roteiro, na ordem das listas: o servidor casa etapa e setor sem diferenciar maiúsculas, então
 * "Pintura" do setor e "pintura" padrão são a mesma escolha e fica a primeira grafia.
 */
export function stepChoices(...lists: string[][]): string[] {
  const seen = new Set<string>();
  return lists.flat().filter((step) => {
    const key = step.toLocaleLowerCase("pt-BR");
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}
export const blankPiece = (): Piece => ({ partId: "", quantity: 1, steps: [] });
export const blankMaterial = (): MaterialLine => ({ materialId: "", quantity: "1", unitId: "" });
export const firstSheet = (): EditableSheet => ({ lines: [{ key: 1, item: blankPiece() }] });
export const isPiece = (item: Piece | MaterialLine): item is Piece => "partId" in item;
/** A linha do formato antigo traz o roteiro; a sem roteiro segue a ficha publicada da peça (composição, 4.1). */
export const isRouted = (piece: Piece) => piece.steps.length > 0;
/** A linha antiga que perde todas as etapas passa a seguir a ficha da peça: fica só a peça e a quantidade por kit. */
export const lineRoute = (piece: Piece): Piece =>
  isRouted(piece) ? piece : { partId: piece.partId, quantity: piece.quantity, steps: [] };

/** A ficha da peça congelada na versão [view] para a linha [piece], se ela segue a ficha da peça. */
export const frozenPart = (view: Snapshot, piece: Piece) =>
  view.partSheets?.find((frozen) => frozen.snapshot.part.id === piece.partId);

/** O roteiro e o corte da peça na versão: os da ficha da peça congelada nela ou, no formato antigo, os da linha. */
export function pieceRoute(view: Snapshot, piece: Piece): CutParameters & { steps: string[] } {
  const sheet = frozenPart(view, piece)?.snapshot.sheet;
  if (!sheet) return piece;
  const { steps, thicknessMm, piecesPerPlate, minutesPerCut } = sheet;
  return { quantity: piece.quantity, steps, thicknessMm, piecesPerPlate, minutesPerCut };
}

/** O editor mantém a ordem de inclusão entre tipos de item. A API agrupa as linhas por tipo. */
export function editPublishedSheet(sheet: PublishedSheet): EditableSheet {
  const pieces = structuredClone(sheet.pieces).map((piece) => {
    // Fichas antigas guardam peças por corte; o editor trabalha com peças por placa (duas placas por corte).
    if (!piece.piecesPerPlate && piece.piecesPerCut && piece.piecesPerCut % PLATES_PER_CUT === 0)
      piece.piecesPerPlate = piece.piecesPerCut / PLATES_PER_CUT;
    delete piece.piecesPerCut;
    return piece;
  });
  const materials = sheet.materials.map((m) => ({ ...m, quantity: decimalFromNumber(m.quantity) }));
  return { lines: [...pieces, ...materials].map((item, index) => ({ key: index + 1, item })) };
}

export function toSheet(editor: EditableSheet): SheetRequest {
  const sheet: SheetRequest = { pieces: [], materials: [] };
  for (const { item } of editor.lines) {
    if (isPiece(item)) {
      sheet.pieces.push(item);
      continue;
    }
    const quantity = parsePositiveDecimal(item.quantity);
    if (quantity === null)
      throw new Error("Informe a quantidade de material com até 12 dígitos inteiros e 6 casas decimais.");
    sheet.materials.push({ ...item, quantity: new JsonDecimal(quantity) });
  }
  return sheet;
}

/** Troca a lista de etapas e descarta minutos de etapas que saíram do roteiro. */
export function withSteps(piece: Piece, steps: string[]): Piece {
  const retained = Object.entries(piece.stageMinutes ?? {}).filter(([name]) => steps.includes(name));
  return { ...piece, steps, stageMinutes: Object.fromEntries(retained) };
}
