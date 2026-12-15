import { minutesEach } from "@erp/shared/domain/parameters";
import { pluralOf } from "@erp/shared/domain/plural";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { displayInteger } from "@erp/shared/format/quantity";
import type { StepParameter } from "./sheet";

/** Por quanto valem o tempo e o material da etapa: o kit na ficha do produto, a peça ou a unidade do subproduto. */
export type Per = "kit" | "peça" | "unidade";
/** O [Per] no plural, para o "a cada N". */
export const perMany: Record<Per, string> = { kit: "kits", peça: "peças", unidade: "unidades" };

/** Até as quatro casas da quantidade de material (ADR 0018); o tempo e o número digitados têm duas. */
export const sheetDecimal = (value: number | null | undefined) =>
  (value ?? 0).toLocaleString("pt-BR", { maximumFractionDigits: SHEET_QUANTITY_DIGITS });

/** O resultado da conta para uma unidade da ficha: `0,2532 min por peça`. */
export const eachText = (value: number, unit: string, per: Per) => `${sheetDecimal(value)} ${unit} por ${per}`;

/** Minutos somados da etapa, com as seis casas dos minutos que o servidor publica: `0,253165 min`. */
export const minutesText = (value: number) => value.toLocaleString("pt-BR", { maximumFractionDigits: 6 }) + " min";

/** O Tempo gravado: `120 min a cada 474 peças` ou, sem o "a cada", `2 min por peça`. */
export const timeText = (time: StepParameter, per: Per) =>
  (time.every ?? 1) > 1
    ? `${sheetDecimal(time.minutes)} min a cada ${displayInteger(time.every ?? 1)} ${perMany[per]}`
    : eachText(minutesEach(time), "min", per);

/** O rendimento do insumo, com a saída de [units] em [units]: `1 PL a cada 237 peças, de 2 em 2`. */
export function yieldText(unit: string, pieces: number, units?: number | null): string {
  const each = `1 ${unit} a cada ${displayInteger(pieces)} ${pluralOf(pieces, "peça", "peças")}`;
  return units && units > 1 ? `${each}, de ${displayInteger(units)} em ${displayInteger(units)}` : each;
}
