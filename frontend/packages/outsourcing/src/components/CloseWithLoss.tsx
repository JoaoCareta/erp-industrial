import React, { useState } from "react";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import { useApi } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { useAreaReport, useLastAction } from "@erp/shared/ui/EntryArea";
import { sentence } from "@erp/shared/ui/entryValues";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { closeLot } from "../api";
import { closingText, type Shipment } from "../domain/lots";

const unconfirmed = "O encerramento não foi confirmado. Consulte o lote e tente de novo.";

/**
 * "Encerrar com a perda" (Terceiro dia, Q1-11): depois de confirmar, libera o lote hoje pelas peças devolvidas. A mensagem da
 * ação fica na área em volta, que a mantém quando o lote encerrado tira o botão da tela.
 */
export function CloseWithLoss({
  lot,
  refresh,
  focus,
}: Readonly<{ lot: Shipment; refresh: () => void; focus: () => void }>) {
  const api = useApi();
  const report = useAreaReport();
  const action = useLastAction();
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState({ text: "", refusal: false });
  const announce = (text: string, refusal: boolean) => {
    setMessage({ text, refusal });
    report(text);
    action.claim(text);
  };
  async function close() {
    setBusy(true);
    announce("", false);
    try {
      await closeLot(api, lot.id, crypto.randomUUID());
      announce("Lote " + lot.lotNumber + " encerrado com a perda.", false);
      focus();
    } catch (e) {
      const text =
        e instanceof ApiError && e.refused
          ? "Encerramento recusado. " + sentence(refusalDetail(e, unconfirmed))
          : unansweredText(e, unconfirmed);
      announce(text, true);
    } finally {
      setBusy(false);
      refresh();
    }
  }
  return (
    <>
      <button type="button" className="danger" disabled={busy} onClick={() => setConfirming(true)}>
        Encerrar com a perda
      </button>
      {confirming && (
        <ConfirmDialog
          title={"Encerrar o lote " + lot.lotNumber + " com a perda?"}
          confirm="Confirmar encerramento"
          cancel="Manter lote aberto"
          danger
          onConfirm={() => void close()}
          close={() => setConfirming(false)}
        >
          {closingText(lot)}
        </ConfirmDialog>
      )}
      <StatusLine refusal={message.refusal}>{action.visible(message.text)}</StatusLine>
    </>
  );
}
