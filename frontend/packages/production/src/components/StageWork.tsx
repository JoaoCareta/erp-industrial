import React, { useState } from "react";
import { refusalDetail } from "@erp/shared/api/http";
import { integerFormat } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths, reportStage } from "../api";
import { perKitOf, type Execution, type StepProgress } from "../domain/execution";
import type { ReportIntent } from "../domain/intents";
import type { WorkTarget } from "../domain/kanban";
import { ownStart, reportedNotice } from "../domain/starts";
import { MaterialTotals, ProductionError } from "./common";
import type { ReportCommand } from "./KanbanBoard";
import { ReportArea } from "./ReportArea";
import { StageClock } from "./StageClock";
import { StageHistory } from "./StageHistory";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { StepParametersView } from "./StepParametersView";
import { WorkHeader } from "./WorkHeader";

type Props = { target: WorkTarget; canReport: boolean; back: () => void; command: ReportCommand; resume: () => void };

type Feedback = { notice: string; error: string };
type StepProps = Omit<Props, "back"> & {
  work: Execution;
  step: StepProgress;
  perKit: number;
  /** O cartão anda em unidades do produto (o roteiro do produto), não em peças. */
  product: boolean;
  feedback: Feedback;
  setFeedback: (feedback: Feedback) => void;
  update: (work: Execution) => void;
  reload: () => void;
};

const quiet: Feedback = { notice: "", error: "" };

/**
 * O custo, o preço e as comissões da OS que a concessão libera: valores da OS, num bloco à parte, e não parâmetros da etapa
 * (dia na fábrica, A2-21).
 */
function OrderValues({ fields = [] }: Readonly<{ fields?: NonNullable<StepProgress["fields"]> }>) {
  if (!fields.length) return null;
  return (
    <section className="order-values" aria-label="Valores da OS">
      <span className="order-label">Valores da OS</span>
      <dl className="work-totals">
        {fields.map((field) => (
          <div key={field.label}>
            <dt>{field.label}</dt>
            <dd>{field.value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

/**
 * Saldo da etapa e apontamento; a mensagem do resultado fica junto do formulário. A mensagem vive
 * em `StageWork` porque a recusa recarrega a etapa e desmonta esta seção enquanto consulta.
 */
function StepSection({
  work,
  step,
  perKit,
  product,
  target,
  canReport,
  command,
  resume,
  update,
  reload,
  feedback,
  setFeedback,
}: StepProps) {
  const api = useApi();
  const { notice, error } = feedback;
  async function send(intent: ReportIntent) {
    setFeedback(quiet);
    const outcome = await command.submit(intent, (i) => reportStage(api, i));
    if (outcome.status === "confirmed") {
      update(outcome.result);
      setFeedback({ ...quiet, notice: reportedNotice(outcome.result, intent.requestId) });
    } else if (outcome.status === "refused") {
      reload();
      const detail = refusalDetail(outcome.error, "Confira a quantidade disponível na etapa e o consumo informado.");
      setFeedback({ ...quiet, error: "Apontamento recusado. " + detail });
    } else if (outcome.status === "unconfirmed")
      setFeedback({ ...quiet, error: "A confirmação não chegou. Reenvie o apontamento para verificar o resultado." });
  }
  return (
    <section className="order-stage" aria-label="Etapa da peça">
      <span className="order-label">{target.finished ? "Última etapa" : "Etapa selecionada"}</span>
      <h2>{step.name}</h2>
      <dl className="work-totals">
        <div>
          <dt>Disponíveis para esta etapa</dt>
          <dd>{integerFormat.format(BigInt(step.available))}</dd>
        </div>
        {(step.excess ?? "0") !== "0" && (
          <div>
            <dt>Excedente nesta etapa</dt>
            <dd>{integerFormat.format(BigInt(step.excess ?? "0"))}</dd>
          </div>
        )}
        <StepParametersView
          parameters={step.parameters ?? []}
          materials={work.materials}
          planned={step.planned}
          cardQuantity={Number(target.finished ? step.completed : step.available)}
          perKit={perKit}
          product={product}
        />
        <div>
          <dt>Apontadas nesta etapa</dt>
          <dd>{integerFormat.format(BigInt(step.completed))}</dd>
        </div>
      </dl>
      <OrderValues fields={step.fields} />
      {notice && <StatusLine>{notice}</StatusLine>}
      {error && <p role="alert">{error}</p>}
      {canReport && step.canReport !== false && (
        <>
          <StageClock
            orderId={work.orderId}
            target={target}
            step={step}
            update={update}
            reload={reload}
            say={(text) => setFeedback({ ...quiet, error: text })}
          />
          <ReportArea
            work={work}
            target={target}
            step={step}
            command={command}
            send={(intent) => void send(intent)}
            resume={resume}
            started={!!ownStart(step)}
          />
        </>
      )}
    </section>
  );
}

/** Uma etapa de uma peça: saldo disponível, apontamento (ou reenvio do pendente) e histórico. */
export function StageWork({ back, ...props }: Readonly<Props>) {
  const api = useApi();
  const read = useRead<Execution>(api, productionPaths.execution(props.target.orderId) + "?view=board");
  const [feedback, setFeedback] = useState(quiet);
  const returnButton = (
    <button type="button" className="order-back" onClick={back}>
      <span aria-hidden="true">‹</span>Voltar ao Kanban
    </button>
  );
  const work = read.value;
  if (work === null || work === "error")
    return (
      <>
        {returnButton}
        {work === null ? <StatusLine>Consultando etapa…</StatusLine> : <ProductionError retry={read.reload} />}
      </>
    );
  const { pieceIndex, stepIndex } = props.target;
  const piece = work.pieces.find((p) => p.pieceIndex === pieceIndex);
  const step = piece?.steps.find((s) => s.stepIndex === stepIndex);
  if (!piece || !step)
    return (
      <>
        {returnButton}
        <StatusLine>Esta etapa não está disponível.</StatusLine>
      </>
    );
  return (
    <div className="work-detail">
      {returnButton}
      <WorkHeader work={work} target={props.target} />
      <div className="order-columns">
        <StepSection
          {...props}
          feedback={feedback}
          setFeedback={setFeedback}
          work={work}
          step={step}
          perKit={perKitOf(piece, work.quantity)}
          product={!!piece.product}
          update={read.setValue}
          reload={read.refresh}
        />
        {!work.partial && (
          <section className="order-materials" aria-label="Materiais da etapa">
            <h2 className="order-label">Materiais da ordem</h2>
            {work.materials.map((m) => (
              <MaterialTotals key={m.materialId} material={m} />
            ))}
            {!work.materials.length && <p>Esta ficha não exige reserva de material.</p>}
          </section>
        )}
        <StageHistory
          work={work}
          target={props.target}
          reversed={() => {
            setFeedback({ ...quiet, notice: "Apontamento estornado." });
            read.refresh();
          }}
          started={() => setFeedback(quiet)}
        />
      </div>
    </div>
  );
}
