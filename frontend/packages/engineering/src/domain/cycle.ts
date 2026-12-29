import { minutesEach } from "@erp/shared/domain/parameters";
import { pluralOf } from "@erp/shared/domain/plural";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { displayInteger } from "@erp/shared/format/quantity";
import type { Item } from "./catalog";
import type { StepParameter } from "./sheet";

/** Por quanto valem o tempo e o material da etapa: o kit na ficha do produto, a peça ou a unidade do produto intermediário. */
export type Per = "kit" | "peça" | "unidade";
/** O [Per] na tela, no singular e no plural ("a cada N"): o kit do produto aparece como unidade. */
export const perOne: Record<Per, string> = { kit: "unidade", peça: "peça", unidade: "unidade" };
export const perMany: Record<Per, string> = { kit: "unidades", peça: "peças", unidade: "unidades" };

/** Abaixo disto, quatro casas zeram ou dobram a conta. */
const SMALL = 0.001;

/**
 * Até as quatro casas da quantidade de material (ADR 0018); o tempo e o número digitados têm duas. O resultado pequeno demais
 * para elas sai com dois algarismos: 1 ÷ 100.000 é 0,00001, e não 0.
 */
export function sheetDecimal(value: number | null | undefined): string {
  return (value ?? 0).toLocaleString(
    "pt-BR",
    (value ?? 0) < SMALL ? { maximumSignificantDigits: 2 } : { maximumFractionDigits: SHEET_QUANTITY_DIGITS },
  );
}

/** O resultado da conta para uma unidade da ficha ([per], uma palavra): `0,2532 min por peça`, `0,0037 GL por placa`. */
export const eachText = (value: number, unit: string, per: string) => `${sheetDecimal(value)} ${unit} por ${per}`;

/** O que o insumo rende, no singular e no plural: as peças da ficha da peça ou a unidade do produto intermediário. */
export type Words = readonly [one: string, many: string];
const PIECES: Words = ["peça", "peças"];

/**
 * A unidade do cadastro em palavras, para o rendimento dizer "270 placas": a de uma palavra só terminada em vogal ganha o "s".
 * O plural das outras ("Galão", "Metro quadrado") não é certo, e elas ficam com o código.
 */
export function unitWords(unit: Item | undefined): Words {
  if (!unit) return ["unidade", "unidades"];
  const name = unit.value.name.toLocaleLowerCase("pt-BR");
  return /^\p{L}*[^\P{L}ã][aeio]$/u.test(name) ? [name, name + "s"] : [unit.value.code, unit.value.code];
}

/** Minutos somados da etapa, com as seis casas dos minutos que o servidor publica: `0,253165 min`. */
export const minutesText = (value: number) => value.toLocaleString("pt-BR", { maximumFractionDigits: 6 }) + " min";

/** O Tempo gravado: `120 min a cada 474 peças` ou, sem o "a cada", `2 min por peça`. */
export const timeText = (time: StepParameter, per: Per) =>
  (time.every ?? 1) > 1
    ? `${sheetDecimal(time.minutes)} min a cada ${displayInteger(time.every ?? 1)} ${perMany[per]}`
    : eachText(minutesEach(time), "min", perOne[per]);

/**
 * O rendimento do insumo, com a saída de [units] em [units]: `1 PL a cada 237 peças, de 2 em 2`; na matéria-prima do
 * produto intermediário, pela unidade dele ([words]): `1 GL a cada 270 placas`.
 */
export function yieldText(unit: string, pieces: number, units?: number | null, words: Words = PIECES): string {
  const each = `1 ${unit} a cada ${displayInteger(pieces)} ${pluralOf(pieces, ...words)}`;
  return units && units > 1 ? `${each}, de ${displayInteger(units)} em ${displayInteger(units)}` : each;
}
