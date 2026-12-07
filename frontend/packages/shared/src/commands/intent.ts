import { DECIMAL } from "../domain/decimal";

/** Validadores das intenções guardadas no navegador. Só campos aceitos pelo comando voltam a ser enviados. */

export type Fields = Record<string, unknown>;

export function isRecord(value: unknown): value is Fields {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Identificadores e chaves de requisição: UUID ou texto seguro para compor uma URL. */
export function isKey(value: unknown): value is string {
  return typeof value === "string" && /^[\w-]{1,128}$/.test(value);
}

/** O maior inteiro que a API aceita num campo inteiro: o `Int` do back. */
export const INT_MAX = 2_147_483_647;

export function isInteger(value: unknown, min: number, max = INT_MAX): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= min && value <= max;
}

export function isDecimal(value: unknown): value is string {
  return typeof value === "string" && DECIMAL.test(value);
}

export function isText(value: unknown, max: number): value is string {
  return typeof value === "string" && value.length <= max;
}
