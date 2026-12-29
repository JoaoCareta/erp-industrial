import type { components } from "@erp/shared/api/schema";
import {
  decimalFromNumber,
  decimalRefusal,
  JsonDecimal,
  parsePositiveDecimal,
  SHEET_QUANTITY_DIGITS,
  typedDecimal,
} from "@erp/shared/domain/decimal";
import { moneyValue } from "@erp/shared/format/money";
import type { Catalog, Item } from "./catalog";
import { eachText, yieldText } from "./cycle";
import { normalizeSteps, type Piece, type RouteSector, type RouteStep } from "./sheet";
import { requireTypedRoute, typedSteps } from "./typedRoute";

/**
 * Insumo da peça no editor: matéria-prima ou produto intermediário, com a quantidade por peça em texto decimal ou, com [yields], o
 * rendimento: 1 unidade rende [piecesPerUnit] peças e sai de [unitsPerCycle] em [unitsPerCycle] (vazio, 1). [step] vazio é o
 * "Consumido em" padrão.
 */
export type PartLine = {
  key: number;
  materialId: string;
  unitId: string;
  perPiece: string;
  step: string;
  yields: boolean;
  piecesPerUnit?: number;
  unitsPerCycle?: number;
};
/** Ficha da peça no editor: o roteiro de uma peça, como na ficha do produto, e os insumos. */
export type EditablePart = { route: Piece; lines: PartLine[] };
/** Ficha da peça como o contrato a grava. */
export type PublishedPart = components["schemas"]["PartSheet"];
export type PartSnapshot = {
  version: number;
  part: Item;
  sheet: PublishedPart;
  materials: { material: Item; unit: Item }[];
};

const onePiece = (steps: RouteStep[]): Piece => ({ partId: "", quantity: 1, steps });
export const blankPartLine = (key: number): PartLine => ({
  key,
  materialId: "",
  unitId: "",
  perPiece: "1",
  step: "",
  yields: false,
});
export const firstPart = (): EditablePart => ({ route: onePiece([]), lines: [blankPartLine(1)] });

/**
 * A ficha da peça no editor: as etapas em registro, com os minutos antigos como o parâmetro "Tempo da etapa", e os números
 * salvos com mais de duas casas arredondados meio para cima (ADR 0016).
 */
export function editPart(sheet: PublishedPart, sectors: RouteSector[] = []): EditablePart {
  const route = onePiece(typedSteps(normalizeSteps(sheet.steps, sheet.stageMinutes, sectors)));
  const lines = sheet.inputs.map(({ materialId, unitId, perPiece, step, piecesPerUnit, unitsPerCycle }, index) => ({
    key: index + 1,
    materialId,
    unitId,
    perPiece: typeof perPiece === "number" ? typedDecimal(decimalFromNumber(perPiece), SHEET_QUANTITY_DIGITS) : "",
    step: step ?? "",
    yields: typeof piecesPerUnit === "number",
    piecesPerUnit: piecesPerUnit ?? undefined,
    unitsPerCycle: unitsPerCycle ?? undefined,
  }));
  return { route, lines };
}

/** "Consumido em": a etapa escolhida ou, sem escolha, a primeira do roteiro, pela regra do servidor. */
export const consumedAt = (line: { step?: string | null }, steps: { name: string }[]) =>
  line.step || (steps[0]?.name ?? "");

/** A ficha com um insumo novo no fim, consumido em [step] ou, vazio, no "Consumido em" padrão. */
export const withInput = (editor: EditablePart, step = ""): EditablePart => ({
  ...editor,
  lines: [...editor.lines, { ...blankPartLine((editor.lines.at(-1)?.key ?? 0) + 1), step }],
});

/** Quanto do insumo vai na peça, como o cartão da etapa mostra: o rendimento ou a quantidade. */
function amountText(line: PartLine, unit: string): string {
  if (line.yields)
    return line.piecesPerUnit ? yieldText(unit, line.piecesPerUnit, line.unitsPerCycle) : "rendimento a informar";
  return eachText(Number(moneyValue(line.perPiece)), unit, "peça");
}

/** Os insumos consumidos em [step], como o cartão da etapa os mostra. */
export function inputsAt(editor: EditablePart, all: Catalog, step: string): string[] {
  return editor.lines
    .filter((line) => line.materialId && consumedAt(line, editor.route.steps) === step)
    .map((line) => {
      const material = all.material.find((m) => m.id === line.materialId)?.value.name ?? "Material";
      const unit = all.unit.find((u) => u.id === line.unitId)?.value.code ?? "";
      return `${material} · ${amountText(line, unit)}`;
    });
}

/** O pedido do rascunho: o rendimento vai sem quantidade, e o insumo no "Consumido em" padrão vai sem etapa. */
export function toPartSheet(editor: EditablePart) {
  requireTypedRoute(editor.route.steps);
  const inputs = editor.lines.map(({ materialId, unitId, perPiece, step, ...line }, index) => {
    const input = { materialId, unitId, ...(step ? { step } : {}) };
    if (line.yields) {
      const { piecesPerUnit, unitsPerCycle } = line;
      if (!piecesPerUnit)
        throw new Error(`Insumo ${index + 1}: informe quantas peças 1 unidade rende, de 1 a 100.000.`);
      return { ...input, piecesPerUnit, unitsPerCycle };
    }
    const quantity = parsePositiveDecimal(perPiece, SHEET_QUANTITY_DIGITS);
    if (quantity === null)
      throw new Error(
        decimalRefusal(
          perPiece,
          "Insumo " + (index + 1) + ": informe a quantidade por peça com até 12 dígitos inteiros e 4 casas decimais.",
          SHEET_QUANTITY_DIGITS,
        ),
      );
    return { ...input, perPiece: new JsonDecimal(quantity) };
  });
  return { inputs, steps: editor.route.steps };
}

/** Troca o roteiro; o insumo consumido numa etapa que saiu volta ao "Consumido em" padrão. */
export function withPartRoute(editor: EditablePart, route: Piece): EditablePart {
  const lines = editor.lines.map((line) =>
    route.steps.some((s) => s.name === line.step) ? line : { ...line, step: "" },
  );
  return { route, lines };
}
