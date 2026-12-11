import { hasExtraPlaces, parseDecimal, TYPED_DECIMALS_REFUSAL } from "../domain/decimal";
import { moneyText } from "../format/money";

/**
 * Campo de formulário com a conversão central: `integer` vira número, `decimal` vira texto canônico
 * (o contrato usa texto para quantidades e valores) e os demais seguem como texto.
 */
export type EntryField = {
  name: string;
  label: string;
  /** `money`: reais com vírgula e até duas casas, enviado como decimal canônico. */
  kind?: "text" | "integer" | "decimal" | "money" | "date";
  min?: string;
  max?: string;
  options?: { value: string; label: string }[];
  maxLength?: number;
  defaultValue?: string;
  /** Decimal que pode ficar vazio: vazio segue como texto vazio. */
  optional?: boolean;
  /** Esvazia o campo quando um dos campos listados muda, como o preço negociado ao trocar o canal. */
  clearWhen?: string[];
  /** Valor sugerido quando um campo de `clearWhen` muda, no lugar de esvaziar. A pessoa pode alterá-lo em seguida. */
  fill?: (values: Record<string, string>) => string;
};
export type EntryValues = Record<string, string | number>;
export type Raw = Record<string, string>;

const decimalError = "Informe um número com até 12 dígitos inteiros e duas casas decimais.";
const isDecimal = (field: EntryField) => field.kind === "decimal" || field.kind === "money";
const decimalOf = (field: EntryField, text: string) => (field.optional && text === "" ? "" : parseDecimal(text));
/** O decimal abaixo do `min` do campo, como o valor total zero de uma compra. */
const belowMin = (field: EntryField, decimal: string) =>
  field.min !== undefined && decimal !== "" && Number(decimal) < Number(field.min);

/**
 * O primeiro decimal recusado, para marcar o campo, e o motivo: casas a mais, como o servidor diz (ADR 0016), fora do
 * formato ou abaixo do mínimo.
 */
export function decimalRefusal(fields: EntryField[], raw: Raw): { name: string; text: string } | null {
  for (const field of fields.filter(isDecimal)) {
    const text = raw[field.name] ?? "";
    const decimal = decimalOf(field, text);
    if (decimal === null)
      return { name: field.name, text: hasExtraPlaces(text) ? TYPED_DECIMALS_REFUSAL : decimalError };
    if (belowMin(field, decimal))
      return {
        name: field.name,
        text: field.label + ": informe um valor a partir de " + moneyText(field.min ?? "") + ".",
      };
  }
  return null;
}

/** Converte os textos do formulário. Devolve `null` quando um decimal é inválido. */
export function convertEntry(fields: EntryField[], raw: Raw): EntryValues | null {
  const values: EntryValues = {};
  for (const field of fields) {
    const text = raw[field.name] ?? "";
    if (field.kind === "integer") values[field.name] = Number(text);
    else if (isDecimal(field)) {
      const decimal = decimalOf(field, text);
      if (decimal === null || belowMin(field, decimal)) return null;
      values[field.name] = decimal;
    } else values[field.name] = text;
  }
  return values;
}
