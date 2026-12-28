import type { components } from "@erp/shared/api/schema";
import { decimalRefusal, parseDecimal, typedDecimal } from "@erp/shared/domain/decimal";
import { minutesEach } from "@erp/shared/domain/parameters";
import { displayQuantity } from "@erp/shared/format/quantity";

export type StepParameter = components["schemas"]["StepParameter"];
/** Um início aberto na etapa: `person` só com `board.data.people`; `id` só no da própria conta, que o cancela. */
export type StageStart = components["schemas"]["StageStart"];
/** O que a baixa automática leva de um material se todo o disponível da etapa for apontado (Economia). */
export type PlannedMaterial = components["schemas"]["PlannedMaterial"];

/**
 * Campos da etapa liberados pelo perfil (`fields`), se o setor pode apontá-la (`canReport`) e estornar o apontamento dela
 * (`canReverse`).
 */
export type StepProgress = {
  stepIndex: number;
  name: string;
  completed: string;
  available: string;
  canReport?: boolean;
  canReverse?: boolean;
  fields?: { label: string; value: string }[];
  /** Setor gravado na etapa; omitido na etapa antiga, que resolve o setor pelo nome. */
  sectorId?: string;
  parameters?: StepParameter[];
  planned?: PlannedMaterial[];
  /** Excedente disponível na etapa, além do lote (`available`); nunca vira kit (estoque de peças). */
  excess?: string;
  /** Peças do estoque que a OS recebeu nesta etapa, já contadas em `available`. */
  fromStock?: string;
  /** Peças do lote que o estoque já entregou adiante desta etapa: não passam por ela e já saíram de `available`. */
  coveredByStock?: string;
  /** Peças do lote com terceiros nesta etapa (Dia na fábrica, R1-07), já fora de `available`. */
  withPartner?: string;
  /** Peças perdidas nesta etapa (as do terceiro entram aqui sem apontamento). */
  lost?: string;
  /** Os inícios abertos na etapa, do mais antigo (início e fim da tarefa); omitido quando não há. */
  starts?: StageStart[];
};
/** Destino do excedente concluído: segue para a próxima etapa ou entra no estoque de peças daquela etapa. */
export type ExcessTo = "next" | "stock";
/** `includesLastStep: false`: o setor vê só parte do roteiro, então a peça não entra em Concluído. */
export type PieceProgress = {
  pieceIndex: number;
  name: string;
  total: string;
  includesLastStep?: boolean;
  /** Roteiro do produto: vem por último, com o nome do produto e o lote em kits como total. */
  product?: boolean;
  steps: StepProgress[];
};
export type MaterialUse = {
  materialId: string;
  name: string;
  unitCode: string;
  initial: string;
  consumed: string;
  remaining: string;
  /** Composição, 7.4: a baixa automática dos insumos das peças e os ajustes do operador, em separado. */
  automatic?: string;
  adjusted?: string;
  /** A falta que resta na OS liberada com falta, enquanto ela espera; aí `initial` é o que a reserva cobriu. */
  shortage?: string;
};
export type Consumption = { materialId: string; quantity: string };
export type ReportData = {
  pieceIndex: number;
  stepIndex: number;
  quantity: number;
  /**
   * O consumo real de cada material (Economia). O objeto único e o nulo só vêm de intenção guardada antes da lista: o objeto é
   * o ajuste com sinal sobre o previsto, e o servidor ainda o entende.
   */
  consumption: Consumption[] | Consumption | null;
  /** Só vai ao servidor quando há perda: peças perdidas saem da etapa e não seguem no roteiro. */
  lost?: number;
  /** Peças além do lote, concluídas e perdidas, e o destino do excedente concluído; só vão quando há excedente. */
  excess?: number;
  excessLost?: number;
  excessTo?: ExcessTo;
  /** Quanto tempo levou, em minutos, para quem não iniciou a etapa; omitido com o início da própria conta. */
  minutes?: number;
};
/** O apontamento gravado traz o consumo real de cada material que ele baixou (Economia). */
export type StageReport = Omit<ReportData, "consumption" | "minutes"> & {
  consumption: Consumption[];
  requestId: string;
  actor?: string;
  occurredAt: string;
  /** Estornado: as peças voltaram à etapa e o consumo ao estoque. */
  reversed?: boolean;
  /** O tempo do apontamento: início medido (ausente se informado), minutos (os da correção, se houver) e a origem. */
  startedAt?: string;
  workedMinutes?: number;
  workedTyped?: boolean;
  workedFixed?: boolean;
};
export type Execution = {
  orderId: string;
  number: number;
  productName: string;
  quantity: number;
  version: number;
  /** Visão parcial do setor: sem os materiais da ordem. */
  partial?: boolean;
  /** OS de produto intermediário: no meio do roteiro o excedente só segue; pronto, entra pela conferência. */
  intermediateProduct?: boolean;
  pieces: PieceProgress[];
  materials: MaterialUse[];
  reports: StageReport[];
};

/** `OS-0007`: o número sequencial da OS na unidade, com a regra única do `@erp/shared`. */
export { orderNumber } from "@erp/shared/format/order";

/** Peças no lote: por kit vezes kits, em inteiro exato. */
export const piecesInLot = (perKit: number | string, kits: number) => BigInt(perKit) * BigInt(kits);

/** Percentual concluído da etapa, truncado. */
export function stepPercent(completed: string, planned: string): number {
  return Number((BigInt(completed) * 100n) / BigInt(planned));
}

/** `Chapa MDF · 1,5 PL`: o material consumido no apontamento, na unidade da reserva. */
export function consumptionLabel(materials: MaterialUse[], consumed: Consumption): string {
  const material = materials.find((item) => item.materialId === consumed.materialId);
  return material ? material.name + " · " + displayQuantity(consumed.quantity, material.unitCode) : "";
}

/** Previsto para o cartão: o valor por kit vezes as unidades do cartão, divididas pelas peças por kit (produto: 1). */
const forCard = (perKitValue: number, cardQuantity: number, perKit: number) => (perKitValue * cardQuantity) / perKit;

/** Material previsto para as unidades do cartão; nome e unidade do material vêm de `Execution.materials`. */
export const plannedMaterial = (param: StepParameter, cardQuantity: number, perKit: number): number =>
  forCard(param.quantity ?? 0, cardQuantity, perKit);

/** Minutos previstos para as unidades do cartão, divididos pelo "a cada" do Tempo (120 min a cada 474 peças). */
export const plannedMinutes = (param: StepParameter, cardQuantity: number, perKit: number): number =>
  forCard(minutesEach(param), cardQuantity, perKit);

/** Peças da peça por kit; o roteiro do produto anda em kits, e a OS sem kits conta 1. */
export const perKitOf = (piece: PieceProgress, kits: number) =>
  piece.product || !kits ? 1 : Number(piece.total) / kits;

/** Uma linha de material do apontamento: o previsto pelas peças apontadas, no formato do campo digitado. */
export type PlannedLine = { materialId: string; name: string; unitCode: string; planned: string };

/** Casas do previsto que o servidor manda, as do razão (`Limits.LEDGER_SCALE`). */
const LEDGER_DIGITS = 6;
/** Três casas: a terceira decide o meio para cima do `typedDecimal`. */
const SHARE_DIGITS = 3;
/** A base decimal das casas. */
const TEN = 10n;

/** O real acima de duas vezes o previsto pede confirmação (A2-16). */
const DOUBLE = 2n;

/** Uma quantidade com ponto em milionésimos, as casas do razão, sem ponto flutuante. */
function micros(quantity: string): bigint {
  const [whole, fraction = ""] = quantity.split(".");
  return BigInt(whole + fraction.padEnd(LEDGER_DIGITS, "0").slice(0, LEDGER_DIGITS));
}

/** `quantity × pieces ÷ available` truncado a três casas, sem ponto flutuante. */
function share(quantity: string, pieces: number, available: string): string {
  const scaled = micros(quantity);
  const units =
    (scaled * BigInt(pieces) * TEN ** BigInt(SHARE_DIGITS)) / (TEN ** BigInt(LEDGER_DIGITS) * BigInt(available));
  const digits = units.toString().padStart(SHARE_DIGITS + 1, "0");
  return digits.slice(0, -SHARE_DIGITS) + "." + digits.slice(-SHARE_DIGITS);
}

/**
 * O previsto de cada material para [pieces] concluídas mais perdidas: o servidor manda o previsto do disponível inteiro da
 * etapa (o mesmo da baixa automática), e a tela o reparte pelas peças, a duas casas. Com o disponível inteiro, é o exato.
 */
export function prefilledConsumption(step: StepProgress, pieces: number): PlannedLine[] {
  const available = step.available === "0" ? "1" : step.available;
  return (step.planned ?? []).map(({ materialId, name, unitCode, quantity }) => ({
    materialId,
    name,
    unitCode,
    planned: typedDecimal(share(quantity, pieces, available)),
  }));
}

/**
 * Dia na fábrica, A2-16: o consumo real acima do dobro do previsto pede confirmação antes de gravar, sem bloquear: "2 GL de
 * Tinta é mais que o dobro do previsto, 0,03 GL. Confirma?". O material sem previsto (o incluído) não tem com o que comparar.
 * O aviso do excedente que nasce ([excess], terceiro dia, T2-06) vem antes, na mesma pergunta.
 */
export function overrunQuestion(
  lines: { name: string; unitCode: string; planned?: string; real: string }[],
  excess = "",
): string {
  const over = lines.flatMap(({ name, unitCode, planned, real }) => {
    const typed = parseDecimal(real);
    if (!planned || typed === null || micros(typed) <= DOUBLE * micros(planned)) return [];
    return [
      displayQuantity(typed, unitCode) +
        " de " +
        name +
        " é mais que o dobro do previsto, " +
        displayQuantity(planned, unitCode) +
        ".",
    ];
  });
  const sentences = [excess, ...over].filter(Boolean);
  return sentences.length ? sentences.join(" ") + " Confirma?" : "";
}

/** O consumo real digitado de cada material, zero incluído, ou a recusa do primeiro valor fora do formato. */
export function typedConsumption(lines: { materialId: string; real: string }[]): Consumption[] | string {
  const consumption: Consumption[] = [];
  for (const { materialId, real } of lines) {
    const quantity = parseDecimal(real);
    if (quantity === null)
      return decimalRefusal(real, "Informe o consumo real de cada material com até duas casas decimais.");
    consumption.push({ materialId, quantity });
  }
  return consumption;
}
