import React, { useState, type ReactNode } from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { stageName } from "@erp/shared/navigation/routes";
import { useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { partnerWork, reportCounts } from "../domain/excess";
import { consumptionLabel, type Execution, type StageReport } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";
import { workedLabel } from "../domain/starts";
import { ReportReversal } from "./ReportReversal";

/**
 * Sem [target], a OS inteira: cada apontamento diz a peça (ou o produto) e a etapa. [notice] é o retorno do último estorno,
 * para a tela que não tem outro lugar de aviso; [started] avisa a tela que um estorno começou, para ela apagar o aviso anterior.
 * [locked] (a OS encerrada) mostra os apontamentos sem o estorno.
 */
type Props = {
  work: Execution;
  target?: WorkTarget;
  reversed: () => void;
  notice?: string;
  started: () => void;
  locked?: boolean;
};

/** A peça e a etapa do apontamento, pelos índices do roteiro da OS. */
function stageOf(work: Execution, report: Pick<StageReport, "pieceIndex" | "stepIndex">) {
  const piece = work.pieces.find((p) => p.pieceIndex === report.pieceIndex);
  return { piece, step: piece?.steps.find((s) => s.stepIndex === report.stepIndex) };
}

/** Terceiro dia, Q2-06: o que o terceiro devolveu e perdeu entra na etapa sem apontamento (R1-07); a linha o diz. */
function partnerOf(work: Execution, target: WorkTarget, reports: StageReport[]) {
  const { step } = stageOf(work, target);
  return step ? partnerWork(step, reports) : "";
}

/** Q2-04: o apontamento baixou material (o da visão do setor não traz o consumo, e a OS parcial o cita como antes). */
const consumedBy = (work: Execution, report: StageReport) =>
  !!work.partial || report.consumption.some((used) => Number(used.quantity) > 0);

const text = (label: string): TableColumn => ({ label, text: true });
/** A peça e a etapa só na OS inteira; na etapa, elas já são o título da tela. */
const stageColumns: TableColumn[] = ["Quando", text("Registro"), text("Quem"), text("Material"), text("Tempo")];
const orderColumns: TableColumn[] = ["Quando", text("Peça"), text("Etapa"), ...stageColumns.slice(1)];

/** O que a linha do apontamento diz, sem a ação; "—" onde não há dado. */
function reportCells(work: Execution, report: StageReport, timeZone: string, whole: boolean): ReactNode[] {
  const { piece, step } = stageOf(work, report);
  const time = workedLabel(report, timeZone);
  return [
    formatDateTime(report.occurredAt, timeZone),
    ...(whole ? [piece?.name ?? "—", step ? stageName(step.name) : "—"] : []),
    <strong key="counts">{reportCounts(work, report)}</strong>,
    report.actor ?? "—",
    report.consumption.map((used) => consumptionLabel(work.materials, used)).join(", ") || "—",
    time ? (
      <span key="time" className="event-time">
        {time}
      </span>
    ) : (
      "—"
    ),
  ];
}

type TableProps = Pick<Props, "work" | "reversed" | "started"> & {
  label: string;
  reports: StageReport[];
  /** A OS inteira: a linha diz a peça e a etapa. */
  whole: boolean;
  locked: boolean;
};

/** Um apontamento por linha, com o estorno (ou a marca de estornado) à direita e a recusa dele logo embaixo. */
function HistoryTable({ work, label, reports, whole, locked, reversed, started }: Readonly<TableProps>) {
  const timeZone = useTimeZone();
  // A recusa da última tentativa, só sobre o andamento em que ela aconteceu: um estorno ou apontamento que vale troca o
  // andamento, e a recusa antiga some (só a mensagem da última ação fica).
  const [refusal, setRefusal] = useState<{ id: string; text: string; work: Execution } | null>(null);
  const reverses = useAllowed("board.reverse", "production.correct") && !locked;
  const reversible = (r: StageReport) => reverses && stageOf(work, r).step?.canReverse !== false;
  /** A coluna da ação só existe quando alguma linha tem o que mostrar nela. */
  const acts = reports.some((r) => r.reversed || reversible(r));
  const action = (r: StageReport) => {
    if (r.reversed) return <em>Estornado</em>;
    if (!reversible(r)) return "—";
    return (
      <>
        <ReportReversal
          orderId={work.orderId}
          report={r}
          kits={!!stageOf(work, r).piece?.product}
          consumed={consumedBy(work, r)}
          done={reversed}
          start={() => {
            setRefusal(null);
            started();
          }}
          refused={(why) => setRefusal({ id: r.requestId, text: why, work })}
        />
        {refusal?.id === r.requestId && refusal.work === work && (
          <p role="alert" className="field-refusal">
            {refusal.text}
          </p>
        )}
      </>
    );
  };
  return (
    <DataTable
      label={label}
      columns={[...(whole ? orderColumns : stageColumns), ...(acts ? [text("Ação")] : [])]}
      rows={reports.map((r) => ({
        id: r.requestId,
        voided: r.reversed,
        cells: [...reportCells(work, r, timeZone, whole), ...(acts ? [action(r)] : [])],
      }))}
    />
  );
}

/**
 * Os apontamentos da etapa, ou de toda a OS, do mais recente; quem tem "Estornar apontamento" no setor da etapa estorna o
 * apontamento errado (dia na fábrica, A2-15), e o estornado fica marcado.
 */
export function StageHistory({ work, target, reversed, notice, started, locked = false }: Readonly<Props>) {
  const reports = target
    ? work.reports.filter((r) => r.pieceIndex === target.pieceIndex && r.stepIndex === target.stepIndex)
    : work.reports;
  const partner = target ? partnerOf(work, target, reports) : "";
  const title = target ? "Apontamentos da etapa" : "Apontamentos";
  return (
    <section className="order-reports work-history no-print" aria-label={title}>
      <h2>{title}</h2>
      {notice && <StatusLine>{notice}</StatusLine>}
      {partner && <p>{partner}</p>}
      {!reports.length && !partner && (
        <p>{target ? "Nenhum apontamento nesta etapa." : "Nenhum apontamento nesta OS."}</p>
      )}
      {reports.length > 0 && (
        <HistoryTable
          work={work}
          label={title}
          reports={reports}
          whole={!target}
          locked={locked}
          reversed={reversed}
          started={started}
        />
      )}
    </section>
  );
}
