import {
  decimalFromNumber,
  decimalRefusal,
  JsonDecimal,
  parsePositiveDecimal,
  SHEET_QUANTITY_DIGITS,
  typedDecimal,
} from "@erp/shared/domain/decimal";
import type { Item } from "./catalog";
import { normalizeSteps, type RouteSector, type RouteStep, type StoredStep } from "./sheet";
import { requireTypedRoute, typedSteps } from "./typedRoute";

/** Matéria-prima na ficha do subproduto; no editor a quantidade por unidade é texto decimal, como na ficha do produto. */
export type SubproductLine = { key: number; materialId: string; unitId: string; perUnit: string };
/** Ficha do subproduto no editor: as etapas em cartões, com setor e o tempo por unidade nos parâmetros de tempo. */
export type EditableSubproduct = { lines: SubproductLine[]; steps: RouteStep[] };
/** Ficha do subproduto como o contrato a grava: quantidades por unidade em número JSON; a antiga traz minutos por etapa. */
export type PublishedSubproduct = {
  materials: { materialId: string; unitId: string; perUnit: number }[];
  steps: StoredStep[];
  stageMinutes?: Record<string, number>;
};
export type SubproductSnapshot = {
  version: number;
  subproduct: Item;
  sheet: PublishedSubproduct;
  materials: { material: Item; unit: Item }[];
};

export const blankSubproductLine = (key: number): SubproductLine => ({ key, materialId: "", unitId: "", perUnit: "1" });
export const firstSubproduct = (): EditableSubproduct => ({ lines: [blankSubproductLine(1)], steps: [] });

/**
 * A ficha no editor: os minutos antigos por etapa viram o parâmetro "Tempo da etapa", e o setor vem pelo nome; os números
 * salvos com mais de duas casas abrem arredondados meio para cima (ADR 0016).
 */
export function editSubproduct(sheet: PublishedSubproduct, sectors: RouteSector[] = []): EditableSubproduct {
  return {
    lines: sheet.materials.map((m, index) => ({
      ...m,
      key: index + 1,
      perUnit: typedDecimal(decimalFromNumber(m.perUnit), SHEET_QUANTITY_DIGITS),
    })),
    steps: typedSteps(normalizeSteps(sheet.steps, sheet.stageMinutes, sectors)),
  };
}

/** O pedido do rascunho, com quantidades exatas; o tempo de cada etapa vai nos parâmetros dela. */
export function toSubproductSheet(editor: EditableSubproduct) {
  requireTypedRoute({ steps: editor.steps });
  const materials = editor.lines.map(({ materialId, unitId, perUnit }, index) => {
    const quantity = parsePositiveDecimal(perUnit, SHEET_QUANTITY_DIGITS);
    if (quantity === null)
      throw new Error(
        decimalRefusal(
          perUnit,
          "Matéria-prima " +
            (index + 1) +
            ": informe a quantidade por unidade com até 12 dígitos inteiros e 4 casas decimais.",
          SHEET_QUANTITY_DIGITS,
        ),
      );
    return { materialId, unitId, perUnit: new JsonDecimal(quantity) };
  });
  return { materials, steps: editor.steps };
}
