import React, { useEffect, useRef, useState } from "react";
import { typedDecimal } from "@erp/shared/domain/decimal";
import { excessRoute, excessWarning, splitReport, type ReportCounts } from "../domain/excess";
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
import { CountFields } from "./CountFields";
import { ExcessChoice } from "./ExcessChoice";
import { TypedTime, useTypedTime } from "./TypedTime";
import { useExactPlanned } from "./useExactPlanned";

type Props = {
  orderId: string;
  piece: PieceProgress;
  step: StepProgress;
  /** OS de produto intermediário: o excedente não vai ao estoque no meio do roteiro. */
  intermediateProduct: boolean;
  /** Os materiais da OS; vazio na visão do setor. */
  materials: MaterialUse[];
  /** A própria conta iniciou a etapa: o tempo é medido, e a tela não pergunta quanto levou. */
  started: boolean;
  /** [minutes]: o tempo informado de quem não iniciou; ausente com o início. */
  save: (counts: ReportCounts & { excessTo?: ExcessTo; minutes?: number }, consumption: Consumption[]) => void;
};

/** O primeiro campo recusado; no destino do excedente a marca é do grupo, e o foco vai à primeira opção. */
const FIRST_REFUSED = ':is(input, select)[aria-invalid="true"], [aria-invalid="true"] input';

/** O lote da peça na primeira etapa, onde o excedente nasce; o roteiro do produto não tem excedente. */
const lotAt = (piece: PieceProgress, step: StepProgress) =>
  step.stepIndex === 0 && !piece.product ? Number(piece.total) : null;

/** O consumo recusado de cada material alterado ou incluído, com o motivo. */
function refusedLines(sent: ConsumptionLine[]): Record<string, string> {
  return Object.fromEntries(
    sent.flatMap((line) => {
      const checked = typedConsumption([line]);
      return typeof checked === "string" ? [[line.materialId, checked]] : [];
    }),
  );
}

/** O previsto de cada material: o exato do servidor quando ele responde, senão o estimado proporcional. */
function usePlanned({ orderId, piece, step }: Pick<Props, "orderId" | "piece" | "step">, counts: ReportCounts | null) {
  const estimate = prefilledConsumption(step, counts ? Object.values(counts).reduce((sum, n) => sum + n, 0) : 0);
  const exact = useExactPlanned(
    { orderId, pieceIndex: piece.pieceIndex, stepIndex: step.stepIndex, ...(counts ?? { quantity: 0, lost: 0 }) },
    counts !== null && estimate.length > 0,
  );
  return estimate.map((line) =>
    exact ? { ...line, planned: typedDecimal(exact[line.materialId] ?? "0") } : { ...line, estimated: true },
  );
}

/** O consumo real: o previsto da etapa mais os materiais incluídos, com o que a pessoa alterou; [sent] é só o que vai. */
function useConsumption(props: Readonly<Props>, counts: ReportCounts | null) {
  const { materials } = props;
  const [edited, setEdited] = useState<Record<string, string>>({});
  const [added, setAdded] = useState<string[]>([]);
  const planned = usePlanned(props, counts);
  const listed = new Set([...planned.map((line) => line.materialId), ...added]);
  const lines: ConsumptionLine[] = [
    // O previsto abre no campo como o operador digita, com vírgula.
    ...planned.map((line) => ({ ...line, real: edited[line.materialId] ?? line.planned.replace(".", ",") })),
    ...materials
      .filter((m) => added.includes(m.materialId))
      .map(({ materialId, name, unitCode }) => ({ materialId, name, unitCode, real: edited[materialId] ?? "" })),
  ];
  return {
    lines,
    sent: lines.filter((line) => line.materialId in edited || added.includes(line.materialId)),
    others: materials.filter((m) => !listed.has(m.materialId)),
    change: (materialId: string, real: string) => setEdited({ ...edited, [materialId]: real }),
    include: (materialId: string) => setAdded([...added, materialId]),
  };
}

/**
 * O que o envio recusou, todos os campos de uma vez, até a pessoa mudar qualquer um ou iniciar a etapa ([started]); o foco vai
 * ao primeiro.
 */
function useRefusals(started: boolean) {
  const [triedWith, setTriedWith] = useState<boolean | null>(null);
  const tried = triedWith === started;
  const setTried = (refused: boolean) => setTriedWith(refused ? started : null);
  const form = useRef<HTMLFormElement>(null);
  useEffect(() => {
    if (tried) form.current?.querySelector<HTMLElement>(FIRST_REFUSED)?.focus();
  }, [tried]);
  return { tried, setTried, form };
}

/** A pergunta e o registro, no pé. Um amarelo por vez: sem o início, o passo é "Iniciar etapa", e o registro fica neutro. */
function ReportBar({ asked, started }: Readonly<{ asked: string; started: boolean }>) {
  return (
    <div className="report-bar">
      {asked && (
        <p role="alert" className="field-refusal">
          {asked}
        </p>
      )}
      <button type="submit" value={started || asked ? undefined : "save"}>
        {asked ? "Confirmar apontamento" : "Registrar apontamento"}
      </button>
    </div>
  );
}

/** A quantidade digitada; o campo ainda vazio vale zero. */
const countOf = (text: string) => Number(text || 0);

/**
 * Peças concluídas e perdidas na etapa e o consumo real de cada material (Economia). O previsto acompanha concluídas mais
 * perdidas até o operador alterar o campo: o exato do servidor quando ele responde, senão o estimado proporcional. Só vai o
 * material que o operador alterou (o zero inclusive) ou incluiu; o resto o servidor baixa pelo seu previsto exato. O que passa
 * do lote é excedente (estoque de peças), e fora da última etapa a pessoa escolhe se ele segue ou vai para o estoque.
 */
export function ReportForm(props: Readonly<Props>) {
  const { piece, step, intermediateProduct, started, save } = props;
  const [typedCounts, setTypedCounts] = useState({ pieces: "", losses: "" });
  const typed = useTypedTime(started);
  const { tried, setTried, form } = useRefusals(started);
  /** A pergunta do consumo acima do dobro do previsto já feita: enviar de novo, sem mudar nada, confirma. */
  const [asked, setAsked] = useState("");
  const [choice, setChoice] = useState<ExcessTo | null>(null);
  const lot = lotAt(piece, step);
  const split = splitReport(
    { ...step, kits: !!piece.product },
    lot,
    countOf(typedCounts.pieces),
    countOf(typedCounts.losses),
  );
  const refusal = typeof split === "string" ? split : undefined;
  const counts = typeof split === "string" ? null : split;
  const route = excessRoute(piece, step);
  const { sent, ...fields } = useConsumption(props, counts);
  const consumption = typedConsumption(sent);
  // Terceiro dia, T2-06: o excedente que nasce na primeira etapa pede confirmação, com o destino que ele vai ter.
  const warning = excessWarning(counts, { lot, ...route, choice });
  const passes = counts !== null && counts.excess > 0 && !route.last;
  const unsettled = passes && !intermediateProduct && !choice;
  function submit(e: React.SubmitEvent) {
    e.preventDefault();
    typed.ask();
    if (!counts || typeof consumption === "string" || typeof typed.worked === "string" || unsettled)
      return setTried(true);
    const question = overrunQuestion(sent, warning);
    if (question !== asked) return setAsked(question);
    save({ ...counts, excessTo: passes ? (choice ?? "next") : undefined, minutes: typed.worked }, consumption);
  }
  return (
    // O aviso do envio anterior some quando a pessoa corrige qualquer campo.
    <form
      ref={form}
      className="report-form"
      onSubmit={submit}
      onChange={() => {
        setTried(false);
        setAsked("");
      }}
    >
      <div className="report-fields">
        <CountFields
          piece={piece}
          values={typedCounts}
          change={(name, text) => setTypedCounts({ ...typedCounts, [name]: text })}
          refusal={tried ? refusal : undefined}
        />
        <TypedTime {...typed} />
        <ExcessChoice
          excess={counts?.excess ?? 0}
          {...route}
          intermediateProduct={intermediateProduct}
          choice={choice}
          refused={tried && unsettled}
          choose={setChoice}
        />
        <ConsumptionFields {...fields} refused={tried ? refusedLines(sent) : {}} />
      </div>
      <ReportBar asked={asked} started={started} />
    </form>
  );
}
