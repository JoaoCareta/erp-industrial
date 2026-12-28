import React, { useState } from "react";
import { refusalDetail, unansweredText } from "@erp/shared/api/http";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths, reportStage } from "../api";
import { perKitOf, type Execution, type PieceProgress, type StepProgress } from "../domain/execution";
import type { ReportIntent } from "../domain/intents";
import type { WorkTarget } from "../domain/kanban";
import { ownStart, reportedNotice } from "../domain/starts";
import { ProductionError } from "./common";
import type { ReportCommand } from "./KanbanBoard";
import { UsedMaterials } from "./MaterialTable";
import { ReportArea } from "./ReportArea";
import { StageClock } from "./StageClock";
import { StageHistory } from "./StageHistory";
import { focusOnMount } from "@erp/shared/ui/forms";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { StepTotals } from "./StepTotals";
import { WorkHeader } from "./WorkHeader";

type Props = {
  target: WorkTarget;
  canReport: boolean;
  back: () => void;
  command: ReportCommand;
  resume: () => void;
  /** O apontamento confirmado, para o quadro mostrar para onde as peças foram. */
  reported: (target: WorkTarget) => void;
};

type Feedback = { notice: string; error: string };
type StepProps = Omit<Props, "back"> & {
  work: Execution;
  piece: PieceProgress;
  step: StepProgress;
  feedback: Feedback;
  setFeedback: (feedback: Feedback) => void;
  update: (work: Execution) => void;
  reload: () => void;
};

const quiet: Feedback = { notice: "", error: "" };

/**
 * Saldo da etapa e apontamento; a mensagem do resultado fica junto do formulário. A mensagem vive
 * em `StageWork` porque a recusa recarrega a etapa e desmonta esta seção enquanto consulta.
 */
function StepSection({
  work,
  piece,
  step,
  target,
  canReport,
  command,
  resume,
  update,
  reload,
  feedback,
  setFeedback,
  reported,
}: StepProps) {
  const api = useApi();
  const { notice, error } = feedback;
  const [perKit, product] = [perKitOf(piece, work.quantity), !!piece.product];
  async function send(intent: ReportIntent) {
    setFeedback(quiet);
    const outcome = await command.submit(intent, (i) => reportStage(api, i));
    if (outcome.status === "confirmed") {
      update(outcome.result);
      reported(target);
      setFeedback({ ...quiet, notice: reportedNotice(outcome.result, intent.requestId) });
    } else if (outcome.status === "refused") {
      reload();
      const detail = refusalDetail(outcome.error, "Confira o que há para fazer na etapa e o consumo informado.");
      setFeedback({ ...quiet, error: "Apontamento recusado. " + detail });
    } else if (outcome.status === "unconfirmed")
      setFeedback({
        ...quiet,
        error: unansweredText(
          outcome.error,
          "A confirmação não chegou. Reenvie o apontamento para verificar o resultado.",
        ),
      });
  }
  return (
    <section className="order-stage" aria-label="Etapa da peça">
      <StepTotals
        work={work}
        piece={piece}
        step={step}
        finished={!!target.finished}
        perKit={perKit}
        product={product}
      />
      {/* O envio tira o formulário da tela, e o foco com ele: a mensagem do resultado o recebe. */}
      {notice && (
        <div ref={focusOnMount} tabIndex={-1}>
          <StatusLine>{notice}</StatusLine>
        </div>
      )}
      {error && (
        <p ref={focusOnMount} tabIndex={-1} role="alert" className="field-refusal">
          {error}
        </p>
      )}
      {canReport && step.canReport !== false && (
        <>
          <StageClock
            orderId={work.orderId}
            target={target}
            step={step}
            update={update}
            reload={reload}
            primary={!command.pending}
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
        {work === null ? (
          <StatusLine>Consultando etapa…</StatusLine>
        ) : (
          <ProductionError retry={read.reload} part="esta etapa" />
        )}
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
          piece={piece}
          step={step}
          update={read.setValue}
          reload={read.refresh}
        />
        {!work.partial && (
          <section className="order-materials" aria-label="Materiais da etapa">
            <h2>Materiais da ordem</h2>
            {work.materials.length > 0 ? (
              <UsedMaterials lines={work.materials.map((material) => ({ material }))} />
            ) : (
              <p>Esta ficha não exige reserva de material.</p>
            )}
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
