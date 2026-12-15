import { currency, percent } from "@erp/shared/format/money";
import { scheduleHistory } from "./schedule";

/**
 * A alteração que o servidor grava em campos (`chave=valor;...`): o setor (`productionStep=true;...`), o canal de venda, a
 * condição do produto no canal, o preço base, a ficha da pessoa (`email= → julia@x`, só o que mudou: dia na fábrica,
 * A1-20) e a da equipe (`sector=pintura → lixamento`, R1-10; o horário, em [scheduleHistory]). Taxas em pontos-base e dinheiro em centavos; vazio é o valor apagado.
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
  login: "Login",
  email: "E-mail",
  teams: "Equipes",
  profile: "Perfil",
  administrator: "Tipo de acesso",
  sector: "Setor",
  members: "Integrantes",
  schedule: "Horário",
};
/** Os campos gravados pelo id (equipes, perfil, setor e integrantes): a tela põe os nomes. */
const namedFields = new Set(["teams", "profile", "sector", "members"]);
const percentFields = new Set(["commission", "payment", "tax"]);
const centFields = new Set(["fixed", "ref", "fixedOverride", "price"]);
const INTEGER = /^-?\d+$/;
const flags: Record<string, string> = { true: "sim", false: "não" };
const accessTypes: Record<string, string> = { true: "Administrador", false: "Personalizado" };
const CHANGE = / → /;
const alphabetical = new Intl.Collator("pt-BR");
/** O `%` e o `;` que o servidor codifica no texto da ficha, porque o `;` separa os campos. */
const ENCODED = /%(25|3B)/g;
const parameterKinds: Record<string, string> = {
  time: "Tempo",
  material: "Material",
  info: "Informativo",
  number: "Número",
};

/**
 * `channel=Loja;commission=1234` vira `Canal: Loja · Comissão: 12,34%`; [named] dá o nome da equipe e do perfil citados
 * pelo id na troca da ficha.
 */
export function historyFields(reason: string, named: (token: string) => string = (token) => token): string {
  return reason
    .split(";")
    .map((field) => {
      const cut = field.indexOf("=");
      if (cut < 0) return field;
      const key = field.slice(0, cut);
      const value = field.slice(cut + 1);
      const shown = CHANGE.test(value) ? change(key, value, named) : fieldValue(key, value);
      return (labels[key] ?? key) + ": " + shown;
    })
    .join(" · ");
}

/** O lado sem valor de uma troca em reais, como Custos o mostra: a referência do canal ainda "A configurar". */
const emptyCents: Record<string, string> = { ref: "A configurar" };

/**
 * A troca gravada na ficha da pessoa: `antes → depois`, com "(vazio)" no lado em branco. Os integrantes, gravados pelo
 * id, saem em ordem de nome, como no cartão da equipe (terceiro dia, T1-05). O preço base e o preço no canal saem em
 * reais, com "em branco" (ou "A configurar") no lado sem preço (terceiro dia, T1-15).
 */
function change(key: string, value: string, named: (token: string) => string): string {
  return value
    .split(CHANGE)
    .map((side) => {
      const text = side.replace(ENCODED, (code) => (code === "%25" ? "%" : ";"));
      if (!text && key in emptyCents) return emptyCents[key];
      if (centFields.has(key)) return fieldValue(key, text);
      if (!text) return "(vazio)";
      if (key === "schedule") return scheduleHistory(text);
      if (key === "administrator") return accessTypes[text] ?? text;
      if (key === "members") return text.split(",").map(named).sort(alphabetical.compare).join(", ");
      if (namedFields.has(key)) return text.split(",").map(named).join(", ");
      return text;
    })
    .join(" → ");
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
