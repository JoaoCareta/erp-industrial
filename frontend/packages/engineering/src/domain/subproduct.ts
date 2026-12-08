import { decimalFromNumber, JsonDecimal, parseDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { Item } from "./catalog";

/** Matéria-prima na ficha do subproduto; no editor a quantidade por unidade é texto decimal, como na ficha do produto. */
export type SubproductLine = { key: number; materialId: string; unitId: string; perUnit: string };
/** Ficha do subproduto no editor: os minutos por unidade de cada etapa também são texto, e o vazio conta zero. */
export type EditableSubproduct = { lines: SubproductLine[]; steps: string[]; minutes: Record<string, string> };
/** Ficha do subproduto como o contrato a grava: quantidades e minutos por unidade em número JSON. */
export type PublishedSubproduct = {
  materials: { materialId: string; unitId: string; perUnit: number }[];
  steps: string[];
  stageMinutes?: Record<string, number>;
};
export type SubproductSnapshot = {
  version: number;
  subproduct: Item;
  sheet: PublishedSubproduct;
  materials: { material: Item; unit: Item }[];
};

export const blankSubproductLine = (key: number): SubproductLine => ({ key, materialId: "", unitId: "", perUnit: "1" });
export const firstSubproduct = (): EditableSubproduct => ({ lines: [blankSubproductLine(1)], steps: [], minutes: {} });

export function editSubproduct(sheet: PublishedSubproduct): EditableSubproduct {
  const minutes = Object.entries(sheet.stageMinutes ?? {}).map(([step, value]) => [step, decimalFromNumber(value)]);
  return {
    lines: sheet.materials.map((m, index) => ({ ...m, key: index + 1, perUnit: decimalFromNumber(m.perUnit) })),
    steps: [...sheet.steps],
    minutes: Object.fromEntries(minutes),
  };
}

/** O pedido do rascunho, com quantidades e minutos exatos; a etapa sem minutos fica de fora e conta zero no servidor. */
export function toSubproductSheet(editor: EditableSubproduct) {
  const materials = editor.lines.map(({ materialId, unitId, perUnit }, index) => {
    const quantity = parsePositiveDecimal(perUnit);
    if (quantity === null)
      throw new Error(
        "Matéria-prima " +
          (index + 1) +
          ": informe a quantidade por unidade com até 12 dígitos inteiros e 6 casas decimais.",
      );
    return { materialId, unitId, perUnit: new JsonDecimal(quantity) };
  });
  const stageMinutes: Record<string, JsonDecimal> = {};
  for (const step of editor.steps) {
    const text = (editor.minutes[step] ?? "").trim();
    if (!text) continue;
    const minutes = parseDecimal(text);
    if (minutes === null)
      throw new Error("Minutos por unidade em " + step + ": informe um número com até 6 casas decimais.");
    stageMinutes[step] = new JsonDecimal(minutes);
  }
  return { materials, steps: editor.steps, stageMinutes };
}

/** Troca as etapas e descarta os minutos das que saíram do roteiro. */
export function withSubproductSteps(editor: EditableSubproduct, steps: string[]): EditableSubproduct {
  const minutes = Object.entries(editor.minutes).filter(([step]) => steps.includes(step));
  return { ...editor, steps, minutes: Object.fromEntries(minutes) };
}
