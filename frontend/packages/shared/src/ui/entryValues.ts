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
/** O campo recusado antes de enviar, para marcá-lo, e o motivo. */
export type EntryRefusal = { name: string; text: string };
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
export function decimalRefusal(fields: EntryField[], raw: Raw): EntryRefusal | null {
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

/** A frase termina com ponto: a mensagem do servidor vem sem ele ("Saldo de acabados insuficiente"). */
export const sentence = (text: string) => (/[.!?]$/.test(text) ? text : text + ".");

/**
 * O texto obrigatório só com espaços (o navegador o aceita, mas não há o que gravar) e o texto acima do limite: o campo não
 * tem o `maxlength` do navegador, que cortaria o colado em silêncio, e a recusa diz o limite (Dia na fábrica, A1-26).
 */
export function textRefusal(fields: EntryField[], raw: Raw): EntryRefusal | null {
  const text = (field: EntryField) => (field.kind ?? "text") === "text" && !field.options;
  for (const field of fields.filter(text)) {
    const value = raw[field.name] ?? "";
    if (!field.optional && value !== "" && value.trim() === "")
      return { name: field.name, text: field.label + ": informe um texto." };
    if (field.maxLength !== undefined && value.length > field.maxLength)
      return {
        name: field.name,
        text: field.label + ": até " + field.maxLength + " caracteres; o texto tem " + value.length + ".",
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
