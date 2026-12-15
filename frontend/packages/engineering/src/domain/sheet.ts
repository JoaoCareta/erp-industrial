import type { components } from "@erp/shared/api/schema";
import {
  decimalFromNumber,
  decimalRefusal,
  JsonDecimal,
  parsePositiveDecimal,
  SHEET_QUANTITY_DIGITS,
  typedDecimal,
  typedNumber,
} from "@erp/shared/domain/decimal";
import { minutesEach } from "@erp/shared/domain/parameters";
import { displayInteger } from "@erp/shared/format/quantity";
import type { Item } from "./catalog";
import { cutCapacity, cuttingStep, type CutParameters } from "./cutting";
import { withSector } from "./sectorFields";
import { requireTypedRoute, typedSteps } from "./typedRoute";

export type RouteStep = components["schemas"]["RouteStep"];
export type StepParameter = components["schemas"]["StepParameter"];
export type RouteSector = components["schemas"]["RouteSector"];
/** Etapa como a ficha a guarda: fichas antigas trazem só o nome. */
export type StoredStep = string | RouteStep;
/** Nome do parâmetro de tempo que recebe os minutos por etapa das fichas antigas (`stageMinutes`). */
const STAGE_TIME = "Tempo da etapa";

/** Placas por corte nas fichas antigas, que guardavam peças por corte. */
const PLATES_PER_CUT = 2;

export type Piece = {
  partId: string;
  quantity: number;
  steps: RouteStep[];
  thicknessMm?: number;
  piecesPerPlate?: number;
  piecesPerCut?: number;
  minutesPerCut?: number;
};
export type Output = { materialId: string; unitId: string } | null;
/** Linha de material como o contrato a publica: quantidade em número JSON. */
export type PublishedMaterial = { materialId: string; quantity: number; unitId: string };
export type PublishedPiece = Omit<Piece, "steps"> & { steps: StoredStep[]; stageMinutes?: Record<string, number> };
export type PublishedSheet = {
  pieces: PublishedPiece[];
  materials: PublishedMaterial[];
  output?: Output;
  productSteps?: StoredStep[];
};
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
export type EditableSheet = { lines: SheetLine[]; productSteps: RouteStep[] };
type SheetRequest = {
  pieces: Piece[];
  materials: { materialId: string; quantity: JsonDecimal; unitId: string }[];
  productSteps: RouteStep[];
};

/** Limite de caracteres do nome da etapa e do parâmetro, o mesmo do servidor. */
export const STEP_NAME_MAX = 80;
/** Limite do servidor para o parâmetro Informativo de uma etapa (`SheetLimits.INFO`). */
export const INFO_MAX = 80;
/** Tetos do servidor para a quantidade por kit da peça e as peças por placa (`SheetLimits`). */
export const PIECES_PER_KIT_MAX = 100_000;
export const PIECES_PER_PLATE_MAX = 100_000;
/** Texto limpo como o servidor exige: sem espaços repetidos nem nas pontas. */
export const cleanText = (text: string) => text.normalize("NFKC").replaceAll(/\s+/g, " ").trim();

/**
 * Etapas oferecidas no roteiro, na ordem das listas: o servidor casa etapa e setor sem diferenciar maiúsculas, então
 * "Pintura" do setor e "pintura" digitada são a mesma escolha e fica a primeira grafia.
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
export const firstSheet = (): EditableSheet => ({ lines: [{ key: 1, item: blankPiece() }], productSteps: [] });
export const isPiece = (item: Piece | MaterialLine): item is Piece => "partId" in item;
export const stepName = (step: StoredStep) => (typeof step === "string" ? step : step.name);
/** Tempo da etapa: a soma dos parâmetros de tempo, cada um dividido pelo "a cada" dele. */
export const stepMinutes = (step: RouteStep) =>
  (step.parameters ?? []).reduce((sum, p) => sum + (p.kind === "time" ? minutesEach(p) : 0), 0);

const sectorKey = (text: string) => text.trim().toLocaleLowerCase("pt-BR");

/**
 * Etapas em registro: o texto antigo vira etapa, os minutos de `stageMinutes` viram o parâmetro de tempo
 * "Tempo da etapa" e, sem setor gravado, o setor é o que casa com o nome da etapa, como o servidor resolve. A marca de
 * corte segue a do setor, que o administrador pode ter mudado depois da ficha gravada.
 */
export function normalizeSteps(
  steps: StoredStep[],
  stageMinutes: Record<string, number> | undefined,
  sectors: RouteSector[],
): RouteStep[] {
  return steps.map((stored) => {
    const step = typeof stored === "string" ? { name: stored } : stored;
    const minutes = stageMinutes?.[step.name];
    const time: StepParameter[] = minutes ? [{ kind: "time", name: STAGE_TIME, minutes }] : [];
    const named = sectors.find((s) => [s.id, s.name].map(sectorKey).includes(sectorKey(step.name)));
    const routed = { name: step.name, parameters: [...(step.parameters ?? []), ...time], cutting: step.cutting };
    return withSector(routed, step.sectorId ?? named?.id ?? null, sectors);
  });
}

/** A linha do formato antigo traz o roteiro; a sem roteiro segue a ficha publicada da peça (composição, 4.1). */
export const isRouted = (piece: { steps: unknown[] }) => piece.steps.length > 0;
/** A linha antiga que perde todas as etapas passa a seguir a ficha da peça: fica só a peça e a quantidade por kit. */
export const lineRoute = (piece: Piece): Piece =>
  isRouted(piece) ? piece : { partId: piece.partId, quantity: piece.quantity, steps: [] };

/** A ficha da peça congelada na versão [view] para a linha [piece], se ela segue a ficha da peça. */
export const frozenPart = (view: Snapshot, piece: { partId: string }) =>
  view.partSheets?.find((frozen) => frozen.snapshot.part.id === piece.partId);

/**
 * O roteiro e o corte da peça na versão: os da ficha da peça congelada nela ou, no formato antigo, os da linha, com as
 * etapas em registro (o texto antigo vira etapa e os minutos antigos, o parâmetro "Tempo da etapa").
 */
export function pieceRoute(view: Snapshot, piece: PublishedPiece): CutParameters & { steps: RouteStep[] } {
  const sheet = frozenPart(view, piece)?.snapshot.sheet;
  if (!sheet) return { ...piece, steps: editRoute(piece, piece.stageMinutes, []) };
  const { thicknessMm, piecesPerPlate, minutesPerCut } = sheet;
  const route = { quantity: piece.quantity, steps: sheet.steps, thicknessMm, piecesPerPlate, minutesPerCut };
  return { ...route, steps: editRoute(route, sheet.stageMinutes, []) };
}

/**
 * As etapas da linha ou da ficha em registro. Com parâmetros de corte, o servidor ignora o minuto antigo da etapa de corte:
 * vale o tempo calculado, e ele não vira parâmetro.
 */
export function editRoute(
  route: Omit<CutParameters, "steps"> & { steps: StoredStep[] },
  stageMinutes: Record<string, number> | undefined,
  sectors: RouteSector[],
): RouteStep[] {
  const named = { ...route, steps: normalizeSteps(route.steps, undefined, []) };
  const cutting = cutCapacity(named) && named.minutesPerCut ? cuttingStep(named.steps) : undefined;
  const minutes = Object.fromEntries(Object.entries(stageMinutes ?? {}).filter(([name]) => name !== cutting));
  return normalizeSteps(route.steps, minutes, sectors);
}

/**
 * O editor mantém a ordem de inclusão entre tipos de item. A API agrupa as linhas por tipo. Os números salvos com mais de
 * duas casas abrem arredondados meio para cima (ADR 0016); a quantidade de material, com mais de quatro (ADR 0018).
 */
export function editPublishedSheet(sheet: PublishedSheet, sectors: RouteSector[]): EditableSheet {
  const pieces = structuredClone(sheet.pieces).map(({ stageMinutes, ...stored }): Piece => {
    const piece = { ...stored, steps: typedSteps(editRoute(stored, stageMinutes, sectors)) };
    if (piece.thicknessMm !== undefined) piece.thicknessMm = typedNumber(piece.thicknessMm);
    if (piece.minutesPerCut !== undefined) piece.minutesPerCut = typedNumber(piece.minutesPerCut);
    // Fichas antigas guardam peças por corte; o editor trabalha com peças por placa (duas placas por corte).
    if (!piece.piecesPerPlate && piece.piecesPerCut && piece.piecesPerCut % PLATES_PER_CUT === 0)
      piece.piecesPerPlate = piece.piecesPerCut / PLATES_PER_CUT;
    delete piece.piecesPerCut;
    return piece;
  });
  const materials = sheet.materials.map((m) => ({
    ...m,
    quantity: typedDecimal(decimalFromNumber(m.quantity), SHEET_QUANTITY_DIGITS),
  }));
  return {
    lines: [...pieces, ...materials].map((item, index) => ({ key: index + 1, item })),
    productSteps: typedSteps(normalizeSteps(sheet.productSteps ?? [], undefined, sectors)),
  };
}

/** O pedido do rascunho; o número digitado com mais de duas casas para aqui, com a recusa do servidor (ADR 0016). */
export function toSheet(editor: EditableSheet): SheetRequest {
  const sheet: SheetRequest = { pieces: [], materials: [], productSteps: editor.productSteps };
  requireTypedRoute({ steps: editor.productSteps });
  for (const { item } of editor.lines) {
    if (isPiece(item)) {
      if (!Number.isSafeInteger(item.quantity) || item.quantity < 1 || item.quantity > PIECES_PER_KIT_MAX)
        throw new Error("Informe a quantidade por kit da peça de 1 a " + displayInteger(PIECES_PER_KIT_MAX) + ".");
      requireTypedRoute(item);
      sheet.pieces.push(item);
      continue;
    }
    const quantity = parsePositiveDecimal(item.quantity, SHEET_QUANTITY_DIGITS);
    if (quantity === null)
      throw new Error(
        decimalRefusal(
          item.quantity,
          "Informe a quantidade de material com até 12 dígitos inteiros e 4 casas decimais.",
          SHEET_QUANTITY_DIGITS,
        ),
      );
    sheet.materials.push({ ...item, quantity: new JsonDecimal(quantity) });
  }
  return sheet;
}

/** O servidor recusa publicar etapa sem setor com a mesma mensagem; aqui ela vem antes de enviar. */
export function requireSectors(editor: EditableSheet) {
  const steps = editor.lines.flatMap(({ item }) => (isPiece(item) ? item.steps : []));
  const missing = [...steps, ...editor.productSteps].find((step) => !step.sectorId);
  if (missing) throw new Error("Escolha o setor da etapa " + missing.name + ".");
}

/**
 * Consumo previsto por kit, como o servidor publica: os materiais do produto e depois os das etapas (peças e
 * produto), somados por material na ordem da primeira aparição. Parâmetro incompleto fica de fora.
 */
export function materialTotals(sheet: PublishedSheet): PublishedMaterial[] {
  const steps = [...sheet.pieces.flatMap((piece) => piece.steps), ...(sheet.productSteps ?? [])];
  const fromSteps = steps.flatMap((step) => (typeof step === "string" ? [] : (step.parameters ?? [])));
  const totals = new Map<string, PublishedMaterial>();
  for (const line of sheet.materials) totals.set(line.materialId, line);
  for (const { kind, materialId, unitId, quantity } of fromSteps) {
    if (kind !== "material" || !materialId || !unitId || !quantity) continue;
    const quantityBefore = totals.get(materialId)?.quantity ?? 0;
    totals.set(materialId, { materialId, unitId, quantity: quantityBefore + quantity });
  }
  return [...totals.values()];
}
