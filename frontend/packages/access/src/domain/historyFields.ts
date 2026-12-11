import { currency, percent } from "@erp/shared/format/money";

/**
 * A alteração que o servidor grava em campos (`chave=valor;...`): o setor (`productionStep=true;...`), o canal de venda, a
 * condição do produto no canal e o preço base. Taxas em pontos-base e dinheiro em centavos; vazio é o valor apagado.
 */
export const FIELDS = /^[A-Za-z]+=/;

const labels: Record<string, string> = {
  productionStep: "Etapa da produção",
  cutting: "Corte a laser",
  parameters: "Parâmetros",
  channel: "Canal",
  product: "Produto",
  name: "Nome",
  active: "Habilitado",
  commission: "Comissão",
  fixed: "Taxa fixa",
  payment: "Meio de pagamento",
  tax: "Imposto",
  ref: "Preço de referência",
  fixedOverride: "Taxa fixa específica",
  price: "Preço base",
};
const percentFields = new Set(["commission", "payment", "tax"]);
const centFields = new Set(["fixed", "ref", "fixedOverride", "price"]);
const INTEGER = /^-?\d+$/;
const flags: Record<string, string> = { true: "sim", false: "não" };
const parameterKinds: Record<string, string> = {
  time: "Tempo",
  material: "Material",
  info: "Informativo",
  number: "Número",
};

/** `channel=Loja;commission=1234` vira `Canal: Loja · Comissão: 12,34%`. */
export function historyFields(reason: string): string {
  return reason
    .split(";")
    .map((field) => {
      const cut = field.indexOf("=");
      if (cut < 0) return field;
      const key = field.slice(0, cut);
      return (labels[key] ?? key) + ": " + fieldValue(key, field.slice(cut + 1));
    })
    .join(" · ");
}

function fieldValue(key: string, value: string): string {
  if (key === "parameters") return parameterList(value);
  if (!value) return "em branco";
  if (INTEGER.test(value) && percentFields.has(key)) return percent(BigInt(value));
  if (INTEGER.test(value) && centFields.has(key)) return currency(BigInt(value));
  return flags[value] ?? value;
}

function parameterList(list: string): string {
  if (!list) return "nenhum";
  return list
    .split(",")
    .map((parameter) => {
      const cut = parameter.lastIndexOf(":");
      const kind = parameter.slice(cut + 1);
      return `${parameter.slice(0, cut)} (${parameterKinds[kind] ?? kind})`;
    })
    .join(", ");
}
