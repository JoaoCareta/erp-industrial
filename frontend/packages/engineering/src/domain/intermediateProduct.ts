import type { components } from "@erp/shared/api/schema";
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

/**
 * Insumo na ficha do produto intermediário, matéria-prima ou outro produto intermediário: no editor a quantidade por unidade é texto decimal,
 * como na ficha do produto, ou, com [yields], o rendimento: 1 unidade dele rende [unitsYielded] unidades do produto intermediário.
 * [step] é a etapa que o consome ("Consumido em", dia na fábrica, A2-25); vazia, a primeira.
 */
export type IntermediateProductLine = {
  key: number;
  materialId: string;
  unitId: string;
  perUnit: string;
  step: string;
  yields: boolean;
  unitsYielded?: number;
};
/** Ficha do produto intermediário no editor: as etapas em cartões, com setor e o tempo por unidade nos parâmetros de tempo. */
export type EditableIntermediateProduct = { lines: IntermediateProductLine[]; steps: RouteStep[] };
/** Ficha do produto intermediário como o contrato a grava: quantidades por unidade em número JSON; a antiga traz minutos por etapa. */
export type PublishedIntermediateProduct = {
  materials: components["schemas"]["IntermediateProductMaterial"][];
  steps: StoredStep[];
  stageMinutes?: Record<string, number>;
};
export type IntermediateProductSnapshot = {
  version: number;
  intermediateProduct: Item;
  sheet: PublishedIntermediateProduct;
  materials: { material: Item; unit: Item }[];
};

export const blankIntermediateProductLine = (key: number): IntermediateProductLine => ({
  key,
  materialId: "",
  unitId: "",
  perUnit: "1",
  step: "",
  yields: false,
});

/** A etapa que consome o insumo: a marcada, se ainda estiver no roteiro, ou a primeira. */
export const materialStep = (step: string | undefined, steps: readonly { name: string }[]) =>
  steps.some((s) => s.name === step) ? (step ?? "") : (steps[0]?.name ?? "");
export const firstIntermediateProduct = (): EditableIntermediateProduct => ({
  lines: [blankIntermediateProductLine(1)],
  steps: [],
});

/**
 * A ficha no editor: os minutos antigos por etapa viram o parâmetro "Tempo da etapa", e o setor vem pelo nome; os números
 * salvos com mais de duas casas abrem arredondados meio para cima (ADR 0016).
 */
export function editIntermediateProduct(
  sheet: PublishedIntermediateProduct,
  sectors: RouteSector[] = [],
): EditableIntermediateProduct {
  return {
    lines: sheet.materials.map(({ materialId, unitId, perUnit, step, unitsYielded }, index) => ({
      key: index + 1,
      materialId,
      unitId,
      perUnit: typeof perUnit === "number" ? typedDecimal(decimalFromNumber(perUnit), SHEET_QUANTITY_DIGITS) : "",
      step: step ?? "",
      yields: typeof unitsYielded === "number",
      unitsYielded: unitsYielded ?? undefined,
    })),
    steps: typedSteps(normalizeSteps(sheet.steps, sheet.stageMinutes, sectors)),
  };
}

/** O pedido do rascunho, com quantidades exatas e o rendimento sem quantidade; o tempo de cada etapa vai nos parâmetros dela. */
export function toIntermediateProductSheet(editor: EditableIntermediateProduct) {
  requireTypedRoute(editor.steps);
  const materials = editor.lines.map(({ materialId, unitId, perUnit, step, yields, unitsYielded }, index) => {
    const line = { materialId, unitId, ...(editor.steps.some((s) => s.name === step) ? { step } : {}) };
    if (yields) {
      if (unitsYielded) return { ...line, unitsYielded };
      throw new Error(
        `Insumo ${index + 1}: informe quantas unidades do produto intermediário 1 unidade rende, de 1 a 100.000.`,
      );
    }
    const quantity = parsePositiveDecimal(perUnit, SHEET_QUANTITY_DIGITS);
    if (quantity === null)
      throw new Error(
        decimalRefusal(
          perUnit,
          "Insumo " +
            (index + 1) +
            ": informe a quantidade por unidade com até 12 dígitos inteiros e 4 casas decimais.",
          SHEET_QUANTITY_DIGITS,
        ),
      );
    return { ...line, perUnit: new JsonDecimal(quantity) };
  });
  return { materials, steps: editor.steps };
}
