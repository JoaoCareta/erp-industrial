import React, { useState } from "react";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import { useApi } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { reverseReport } from "../api";
import { reversalText } from "../domain/excess";
import type { StageReport } from "../domain/execution";

/** [start] avisa que um estorno começou; [refused] leva a recusa a quem a mostra junto do botão. */
type Props = {
  orderId: string;
  report: StageReport;
  /** O roteiro do produto conta kits (Q2-04). */
  kits?: boolean;
  /** O apontamento baixou material; sem ele o aviso não cita o consumo (Q2-04). */
  consumed?: boolean;
  done: () => void;
  start: () => void;
  refused: (text: string) => void;
};

const unconfirmed = "O estorno não foi confirmado. Consulte a etapa e tente de novo.";

/**
 * Estorno do apontamento errado (Economia), depois de confirmar: as peças voltam à etapa e o consumo ao estoque; o excedente
 * nascido na etapa se desfaz ([reversalText]). A recusa do servidor (peças já usadas na etapa seguinte, OS encerrada,
 * estorno repetido) aparece junto do botão, pelo histórico, que guarda só a da última tentativa.
 */
export function ReportReversal({ orderId, report, kits, consumed, done, start, refused }: Readonly<Props>) {
  const api = useApi();
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  async function reverse() {
    setBusy(true);
    start();
    try {
      await reverseReport(api, orderId, crypto.randomUUID(), report.requestId);
      done();
    } catch (e) {
      refused(
        e instanceof ApiError && e.refused
          ? "Estorno recusado. " + refusalDetail(e, unconfirmed)
          : unansweredText(e, unconfirmed),
      );
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <button type="button" className="danger" disabled={busy} onClick={() => setConfirming(true)}>
        Estornar
      </button>
      {confirming && (
        <ConfirmDialog
          title="Estornar apontamento?"
          confirm="Estornar apontamento"
          cancel="Manter apontamento"
          danger
          onConfirm={() => void reverse()}
          close={() => setConfirming(false)}
        >
          {reversalText(report, kits, consumed)}
        </ConfirmDialog>
      )}
    </>
  );
}
