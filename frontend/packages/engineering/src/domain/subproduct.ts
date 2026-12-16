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
 * Matéria-prima na ficha do subproduto: no editor a quantidade por unidade é texto decimal, como na ficha do produto, ou, com
 * [yields], o rendimento: 1 unidade dela rende [unitsYielded] unidades do subproduto. [step] é a etapa que a consome
 * ("Consumido em", dia na fábrica, A2-25); vazia, a primeira.
 */
export type SubproductLine = {
  key: number;
  materialId: string;
  unitId: string;
  perUnit: string;
  step: string;
  yields: boolean;
  unitsYielded?: number;
};
/** Ficha do subproduto no editor: as etapas em cartões, com setor e o tempo por unidade nos parâmetros de tempo. */
export type EditableSubproduct = { lines: SubproductLine[]; steps: RouteStep[] };
/** Ficha do subproduto como o contrato a grava: quantidades por unidade em número JSON; a antiga traz minutos por etapa. */
export type PublishedSubproduct = {
  materials: components["schemas"]["SubproductMaterial"][];
  steps: StoredStep[];
  stageMinutes?: Record<string, number>;
};
export type SubproductSnapshot = {
  version: number;
  subproduct: Item;
  sheet: PublishedSubproduct;
  materials: { material: Item; unit: Item }[];
};

export const blankSubproductLine = (key: number): SubproductLine => ({
  key,
  materialId: "",
  unitId: "",
  perUnit: "1",
  step: "",
  yields: false,
});

/** A etapa que consome a matéria-prima: a marcada, se ainda estiver no roteiro, ou a primeira. */
export const materialStep = (step: string | undefined, steps: readonly { name: string }[]) =>
  steps.some((s) => s.name === step) ? (step ?? "") : (steps[0]?.name ?? "");
export const firstSubproduct = (): EditableSubproduct => ({ lines: [blankSubproductLine(1)], steps: [] });

/**
 * A ficha no editor: os minutos antigos por etapa viram o parâmetro "Tempo da etapa", e o setor vem pelo nome; os números
 * salvos com mais de duas casas abrem arredondados meio para cima (ADR 0016).
 */
export function editSubproduct(sheet: PublishedSubproduct, sectors: RouteSector[] = []): EditableSubproduct {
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
export function toSubproductSheet(editor: EditableSubproduct) {
  requireTypedRoute(editor.steps);
  const materials = editor.lines.map(({ materialId, unitId, perUnit, step, yields, unitsYielded }, index) => {
    const line = { materialId, unitId, ...(editor.steps.some((s) => s.name === step) ? { step } : {}) };
    if (yields) {
      if (unitsYielded) return { ...line, unitsYielded };
      throw new Error(
        `Matéria-prima ${index + 1}: informe quantas unidades do subproduto 1 unidade rende, de 1 a 100.000.`,
      );
    }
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
    return { ...line, perUnit: new JsonDecimal(quantity) };
  });
  return { materials, steps: editor.steps };
}
