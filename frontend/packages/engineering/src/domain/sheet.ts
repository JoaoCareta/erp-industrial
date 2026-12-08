import type { components } from "@erp/shared/api/schema";
import { decimalFromNumber, JsonDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { Item } from "./catalog";
import { cutCapacity, cuttingStep } from "./cutting";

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
export type Snapshot = {
  version: number;
  sheet: PublishedSheet;
  parts: Item[];
  materials: { material: Item; unit: Item }[];
  product: Item;
  output?: { materialCode: string; materialName: string; unitCode: string } | null;
};

/** No editor a quantidade de material é texto decimal: `0.1` não passa por ponto flutuante até o servidor. */
export type MaterialLine = { materialId: string; quantity: string; unitId: string };
export type SheetLine = { key: number; item: Piece | MaterialLine };
export type EditableSheet = { lines: SheetLine[]; output?: Output; productSteps: RouteStep[] };
type SheetRequest = {
  pieces: Piece[];
  materials: { materialId: string; quantity: JsonDecimal; unitId: string }[];
  output?: Output;
  productSteps: RouteStep[];
};

export const standardSteps = ["corte", "lixamento", "pintura", "montagem"];
/** Limite de caracteres do nome da etapa e do parâmetro, o mesmo do servidor. */
export const STEP_NAME_MAX = 80;
/** Limites do servidor para os parâmetros de uma etapa (`SheetLimits`). */
export const PARAMETERS_MAX = 20;
export const MINUTES_MAX = 100_000;
export const INFO_MAX = 80;
/** Texto limpo como o servidor exige: sem espaços repetidos nem nas pontas. */
export const cleanText = (text: string) => text.normalize("NFKC").replaceAll(/\s+/g, " ").trim();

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
export const firstSheet = (): EditableSheet => ({ lines: [{ key: 1, item: blankPiece() }], productSteps: [] });
export const isPiece = (item: Piece | MaterialLine): item is Piece => "partId" in item;
export const stepName = (step: StoredStep) => (typeof step === "string" ? step : step.name);

const sectorKey = (text: string) => text.trim().toLocaleLowerCase("pt-BR");

/**
 * Etapas em registro: o texto antigo vira etapa, os minutos de `stageMinutes` viram o parâmetro de tempo
 * "Tempo da etapa" e, sem setor gravado, o setor é o que casa com o nome da etapa, como o servidor resolve.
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
    return {
      name: step.name,
      sectorId: step.sectorId ?? named?.id ?? null,
      parameters: [...(step.parameters ?? []), ...time],
    };
  });
}

/** O editor mantém a ordem de inclusão entre tipos de item. A API agrupa as linhas por tipo. */
export function editPublishedSheet(sheet: PublishedSheet, sectors: RouteSector[]): EditableSheet {
  const pieces = structuredClone(sheet.pieces).map(({ stageMinutes, ...stored }): Piece => {
    // Com parâmetros de corte, o servidor ignora o minuto antigo da etapa de corte: vale o tempo calculado.
    const named = { ...stored, steps: normalizeSteps(stored.steps, undefined, []) };
    const cutting = cutCapacity(named) && named.minutesPerCut ? cuttingStep(named.steps) : undefined;
    const minutes = Object.fromEntries(Object.entries(stageMinutes ?? {}).filter(([name]) => name !== cutting));
    const piece = { ...stored, steps: normalizeSteps(stored.steps, minutes, sectors) };
    // Fichas antigas guardam peças por corte; o editor trabalha com peças por placa (duas placas por corte).
    if (!piece.piecesPerPlate && piece.piecesPerCut && piece.piecesPerCut % PLATES_PER_CUT === 0)
      piece.piecesPerPlate = piece.piecesPerCut / PLATES_PER_CUT;
    delete piece.piecesPerCut;
    return piece;
  });
  const materials = sheet.materials.map((m) => ({ ...m, quantity: decimalFromNumber(m.quantity) }));
  return {
    output: sheet.output,
    lines: [...pieces, ...materials].map((item, index) => ({ key: index + 1, item })),
    productSteps: normalizeSteps(sheet.productSteps ?? [], undefined, sectors),
  };
}

export function toSheet(editor: EditableSheet): SheetRequest {
  const sheet: SheetRequest = { pieces: [], materials: [], output: editor.output, productSteps: editor.productSteps };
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

/** O servidor recusa publicar etapa sem setor com a mesma mensagem; aqui ela vem antes de enviar. */
export function requireSectors(editor: EditableSheet) {
  const steps = editor.lines.flatMap(({ item }) => (isPiece(item) ? item.steps : []));
  const missing = [...steps, ...editor.productSteps].find((step) => !step.sectorId);
  if (missing) throw new Error("Escolha o setor da etapa " + missing.name);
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
