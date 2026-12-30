import { hasExtraPlaces, parseDecimal, TYPED_DECIMALS_REFUSAL } from "../domain/decimal";
import { formatDate } from "../format/dates";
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
  /** Textos já usados que o navegador sugere enquanto se digita; outro texto continua valendo. */
  suggestions?: string[];
  defaultValue?: string;
  /** Continua com o valor enviado depois da confirmação, como a etapa que se está contando; os outros voltam ao inicial. */
  kept?: boolean;
  /** Decimal que pode ficar vazio: vazio segue como texto vazio. */
  optional?: boolean;
  /** O valor de um envio guardado sem este campo, que a tela passou a pedir depois dele. */
  whenMissing?: string;
  /** Esvazia o campo quando um dos campos listados muda, como o preço negociado ao trocar o canal. */
  clearWhen?: string[];
  /** Valor sugerido quando um campo de `clearWhen` muda, no lugar de esvaziar. A pessoa pode alterá-lo em seguida. */
  fill?: (values: Record<string, string>) => string;
};
export type EntryValues = Record<string, string | number>;
/** O campo recusado antes de enviar, para marcá-lo, e o motivo. */
export type EntryRefusal = { name: string; text: string };
export type Raw = Record<string, string>;

const decimalError = "informe um número com até 12 dígitos inteiros e duas casas decimais.";
const isDecimal = (field: EntryField) => field.kind === "decimal" || field.kind === "money";
/** O campo em reais pede "um valor"; o decimal, "uma quantidade". */
const minimumOf = (field: EntryField) => (field.kind === "money" ? "um valor" : "uma quantidade");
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
      return {
        name: field.name,
        text: hasExtraPlaces(text) ? TYPED_DECIMALS_REFUSAL : field.label + ": " + decimalError,
      };
    if (belowMin(field, decimal))
      return {
        name: field.name,
        text: field.label + ": informe " + minimumOf(field) + " a partir de " + moneyText(field.min ?? "") + ".",
      };
  }
  return null;
}

/** O campo de texto livre: nem decimal, data ou inteiro, nem escolha entre opções. */
const kindOfText = (field: EntryField) => (field.kind ?? "text") === "text" && !field.options;

const valueName = (field: EntryField) => (kindOfText(field) ? "um texto" : "um número");

/** A frase termina com ponto: a mensagem do servidor vem sem ele ("Saldo de acabados insuficiente"). */
export const sentence = (text: string) => (/[.!?]$/.test(text) ? text : text + ".");

/**
 * O texto obrigatório só com espaços (o navegador o aceita, mas não há o que gravar) e o texto acima do limite: o campo não
 * tem o `maxlength` do navegador, que cortaria o colado em silêncio, e a recusa diz o limite.
 */
export function textRefusal(fields: EntryField[], raw: Raw): EntryRefusal | null {
  for (const field of fields.filter(kindOfText)) {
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

/**
 * O que o navegador barra pelo `required`, `min` e `max` do campo, dito pela tela: a bolha dele não marca o campo nem diz a
 * data ou o número que cabe. Sem violação, ou com outra (formato), não há recusa.
 */
export function boundsRefusal(
  field: EntryField,
  v: Pick<ValidityState, "valueMissing" | "rangeOverflow" | "rangeUnderflow" | "stepMismatch">,
  min = "",
  max = "",
): EntryRefusal | null {
  const date = field.kind === "date";
  const shown = (bound: string) => (date ? formatDate(bound) : bound);
  const what = date ? "uma data" : valueName(field);
  const reasons: [boolean, string][] = [
    [v.valueMissing, field.options ? "escolha uma opção" : "informe " + what],
    [v.rangeOverflow, "informe " + what + " até " + shown(max)],
    [v.rangeUnderflow, "informe " + what + " a partir de " + shown(min)],
    [v.stepMismatch, "informe " + what + " inteiro"],
  ];
  const text = reasons.find(([violated]) => violated)?.[1];
  return text ? { name: field.name, text: field.label + ": " + text + "." } : null;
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

/** Uma conferência antes de enviar: a recusa com o campo a marcar, ou nula. */
export type Check = (values: Raw) => EntryRefusal | null;

/** A primeira recusa das [checks], na ordem dos campos. */
export const firstOf =
  (...checks: Check[]): Check =>
  (values) =>
    checks.reduce<EntryRefusal | null>((found, check) => found ?? check(values), null);

/**
 * A data ([field], do evento [what]) antes da data do evento de origem ([of], em [earliest]): "A data do estorno não pode
 * ser anterior à data da expedição (24/11/2026)." O servidor recusa o mesmo.
 */
export const notBefore =
  (field: string, what: string, earliest: string, of: string): Check =>
  (values) =>
    values[field] && values[field] < earliest
      ? {
          name: field,
          text: "A data " + what + " não pode ser anterior à data " + of + " (" + formatDate(earliest) + ").",
        }
      : null;

/** Mais em [field] do que [limit]: a recusa ([text]) diz quanto cabe e de onde vem o número. */
export const atMost =
  (field: string, limit: number, text: (limit: number) => string): Check =>
  (values) =>
    Number(values[field]) > limit ? { name: field, text: text(limit) } : null;
