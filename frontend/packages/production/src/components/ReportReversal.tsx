import React, { useState } from "react";
import { ApiError, refusalDetail } from "@erp/shared/api/http";
import { pluralOf } from "@erp/shared/domain/plural";
import { integerFormat } from "@erp/shared/format/quantity";
import { useApi } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { reverseReport } from "../api";
import type { StageReport } from "../domain/execution";

type Props = { orderId: string; report: StageReport; done: () => void };

const unconfirmed = "O estorno não foi confirmado. Consulte a etapa e tente de novo.";

/**
 * Estorno do apontamento errado (Economia), depois de confirmar: as peças voltam à etapa e o consumo ao estoque. A recusa do
 * servidor (peças já usadas na etapa seguinte, OS encerrada, estorno repetido) aparece junto do botão.
 */
export function ReportReversal({ orderId, report, done }: Readonly<Props>) {
  const api = useApi();
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  async function reverse() {
    setBusy(true);
    setError("");
    try {
      await reverseReport(api, orderId, crypto.randomUUID(), report.requestId);
      done();
    } catch (e) {
      setError(e instanceof ApiError && e.refused ? "Estorno recusado. " + refusalDetail(e, unconfirmed) : unconfirmed);
    } finally {
      setBusy(false);
    }
  }
  const extra = (report.excess ?? 0) + (report.excessLost ?? 0);
  const count = report.quantity + (report.lost ?? 0) + extra;
  const pieces = integerFormat.format(count) + " " + pluralOf(count, "peça", "peças");
  return (
    <>
      <button type="button" disabled={busy} onClick={() => setConfirming(true)}>
        Estornar
      </button>
      {error && <p role="alert">{error}</p>}
      {confirming && (
        <ConfirmDialog
          title="Estornar apontamento?"
          confirm="Estornar apontamento"
          cancel="Manter apontamento"
          onConfirm={() => void reverse()}
          close={() => setConfirming(false)}
        >
          {"O estorno devolve " + pieces + " à etapa e o consumo ao estoque."}
        </ConfirmDialog>
      )}
    </>
  );
}
