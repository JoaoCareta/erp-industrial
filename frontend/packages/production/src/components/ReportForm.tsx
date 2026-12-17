import React, { useState } from "react";
import { parseDecimal, typedDecimal } from "@erp/shared/domain/decimal";
import {
  countLabels,
  excessRoute,
  excessWarning,
  refusedCounts,
  splitReport,
  type CountField,
  type ReportCounts,
} from "../domain/excess";
import {
  overrunQuestion,
  prefilledConsumption,
  typedConsumption,
  type Consumption,
  type ExcessTo,
  type MaterialUse,
  type PieceProgress,
  type StepProgress,
} from "../domain/execution";
import { ConsumptionFields, type ConsumptionLine } from "./ConsumptionFields";
import { ExcessChoice } from "./ExcessChoice";
import { TypedTime, useTypedTime } from "./TypedTime";
import { useExactPlanned } from "./useExactPlanned";

type Props = {
  orderId: string;
  piece: PieceProgress;
  step: StepProgress;
  /** OS de subproduto: o excedente não vai ao estoque no meio do roteiro. */
  subproduct: boolean;
  /** Os materiais da OS; vazio na visão do setor. */
  materials: MaterialUse[];
  /** A própria conta iniciou a etapa: o tempo é medido, e a tela não pergunta quanto levou. */
  started: boolean;
  /** [minutes]: o tempo informado de quem não iniciou; ausente com o início. */
  save: (counts: ReportCounts & { excessTo?: ExcessTo; minutes?: number }, consumption: Consumption[]) => void;
};

/** O lote da peça na primeira etapa, onde o excedente nasce; o roteiro do produto não tem excedente. */
const lotAt = (piece: PieceProgress, step: StepProgress) =>
  step.stepIndex === 0 && !piece.product ? Number(piece.total) : null;

type Checked = {
  split: ReportCounts | string;
  consumption: Consumption[] | string;
  typed: Record<CountField, string>;
  sent: ConsumptionLine[];
};

/**
 * Revalidação R3CN01: os campos que a recusa mostrada ([error]) aponta, feita antes de enviar. Mudar qualquer campo apaga a
 * recusa e, com ela, a marca.
 */
function marked(error: string, { split, consumption, typed, sent }: Checked) {
  if (error === "") return { counted: [], refused: undefined };
  return {
    counted: error === split ? refusedCounts(typed) : [],
    refused: error === consumption ? sent.find((line) => parseDecimal(line.real) === null)?.materialId : undefined,
  };
}

/**
 * Peças concluídas e perdidas na etapa e o consumo real de cada material (Economia). O previsto acompanha concluídas mais
 * perdidas até o operador alterar o campo: o exato do servidor quando ele responde, senão o estimado proporcional. Só vai o
 * material que o operador alterou (o zero inclusive) ou incluiu; o resto o servidor baixa pelo seu previsto exato. O que passa
 * do lote é excedente (estoque de peças), e fora da última etapa a pessoa escolhe se ele segue ou vai para o estoque.
 */
export function ReportForm({ orderId, piece, step, subproduct, materials, started, save }: Readonly<Props>) {
  const [pieces, setPieces] = useState("");
  const [losses, setLosses] = useState("");
  const typed = useTypedTime(started);
  const [edited, setEdited] = useState<Record<string, string>>({});
  const [added, setAdded] = useState<string[]>([]);
  const [error, setError] = useState("");
  /** A pergunta do consumo acima do dobro do previsto já feita: enviar de novo, sem mudar nada, confirma. */
  const [asked, setAsked] = useState("");
  const [choice, setChoice] = useState<ExcessTo | null>(null);
  const lot = lotAt(piece, step);
  const split = splitReport({ ...step, kits: !!piece.product }, lot, Number(pieces || 0), Number(losses || 0));
  const labels = countLabels(piece);
  const counts = typeof split === "string" ? null : split;
  const route = excessRoute(piece, step);
  const estimate = prefilledConsumption(step, counts ? Object.values(counts).reduce((sum, n) => sum + n, 0) : 0);
  const exact = useExactPlanned(
    { orderId, pieceIndex: piece.pieceIndex, stepIndex: step.stepIndex, ...(counts ?? { quantity: 0, lost: 0 }) },
    counts !== null && estimate.length > 0,
  );
  const planned = estimate.map((line) =>
    exact ? { ...line, planned: typedDecimal(exact[line.materialId] ?? "0") } : { ...line, estimated: true },
  );
  const listed = new Set([...planned.map((line) => line.materialId), ...added]);
  const lines: ConsumptionLine[] = [
    // O previsto abre no campo como o operador digita, com vírgula.
    ...planned.map((line) => ({ ...line, real: edited[line.materialId] ?? line.planned.replace(".", ",") })),
    ...materials
      .filter((m) => added.includes(m.materialId))
      .map(({ materialId, name, unitCode }) => ({ materialId, name, unitCode, real: edited[materialId] ?? "" })),
  ];
  const sent = lines.filter((line) => line.materialId in edited || added.includes(line.materialId));
  const consumption = typedConsumption(sent);
  // Terceiro dia, T2-06: o excedente que nasce na primeira etapa pede confirmação, com o destino que ele vai ter.
  const warning = excessWarning(counts, { lot, ...route, choice });
  const question = typeof consumption === "string" ? "" : overrunQuestion(sent, warning);
  const { counted, refused } = marked(error, { split, consumption, typed: { pieces, losses }, sent });
  function submit(e: React.FormEvent) {
    e.preventDefault();
    if (typeof split === "string") return setError(split);
    if (typeof typed.worked === "string") return typed.ask();
    const asks = split.excess > 0 && !route.last && !subproduct;
    if (asks && !choice) return setError("Escolha se o excedente segue para a próxima etapa ou vai para o estoque.");
    if (typeof consumption === "string") return setError(consumption);
    if (question !== asked) {
      setAsked(question);
      return setError(question);
    }
    const excessTo = split.excess > 0 && !route.last ? (choice ?? "next") : undefined;
    save({ ...split, excessTo, minutes: typed.worked }, consumption);
  }
  return (
    // O aviso do envio anterior some quando a pessoa corrige qualquer campo.
    <form
      className="report-form"
      onSubmit={submit}
      onChange={() => {
        setError("");
        setAsked("");
      }}
    >
      <label>
        {labels.done}{" "}
        <input
          type="number"
          min="0"
          step="1"
          value={pieces}
          aria-invalid={counted.includes("pieces")}
          onChange={(e) => setPieces(e.target.value)}
        />
      </label>
      <label>
        {labels.lost}{" "}
        <input
          type="number"
          min="0"
          step="1"
          value={losses}
          aria-invalid={counted.includes("losses")}
          onChange={(e) => setLosses(e.target.value)}
        />
      </label>
      <TypedTime {...typed} />
      <ExcessChoice
        excess={counts?.excess ?? 0}
        {...route}
        subproduct={subproduct}
        choice={choice}
        choose={setChoice}
      />
      <ConsumptionFields
        lines={lines}
        refused={refused}
        others={materials.filter((m) => !listed.has(m.materialId))}
        change={(materialId, real) => setEdited({ ...edited, [materialId]: real })}
        include={(materialId) => setAdded([...added, materialId])}
      />
      {error && <p role="alert">{error}</p>}
      <button type="submit">{asked ? "Confirmar apontamento" : "Registrar apontamento"}</button>
    </form>
  );
}
