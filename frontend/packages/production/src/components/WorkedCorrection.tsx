import React, { useRef, useState } from "react";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import { useApi } from "@erp/shared/session/PlantSession";
import { correctWorked } from "../api";
import { TypedTime, useTypedTime } from "./TypedTime";

const unconfirmed = "A correção não foi confirmada. Consulte o histórico e tente de novo.";

type Props = { entry: components["schemas"]["StageReportEntry"]; saved: () => void };

/** Os campos `h`/`min`, "Salvar" e "Cancelar"; o vazio e o fora da faixa recusam na tela, a recusa do servidor fica na linha. */
function Editor({ entry, saved, close }: Readonly<Props & { close: () => void }>) {
  const api = useApi();
  const typed = useTypedTime(false);
  const [refusal, setRefusal] = useState("");
  const [busy, setBusy] = useState(false);
  // Um reenvio do mesmo tempo repete a chave; outro tempo é outra tentativa e leva chave nova.
  const attempt = useRef({ minutes: 0, requestId: "" });
  async function save() {
    typed.ask();
    if (typeof typed.worked !== "number") return;
    if (attempt.current.minutes !== typed.worked)
      attempt.current = { minutes: typed.worked, requestId: crypto.randomUUID() };
    setBusy(true);
    setRefusal("");
    try {
      await correctWorked(api, entry.orderId, {
        requestId: attempt.current.requestId,
        reportId: entry.requestId,
        minutes: typed.worked,
      });
      saved();
      close();
    } catch (e) {
      setRefusal(
        e instanceof ApiError && e.refused
          ? "Correção recusada. " + refusalDetail(e, unconfirmed)
          : unansweredText(e, unconfirmed),
      );
      setBusy(false);
    }
  }
  return (
    <div>
      <TypedTime {...typed} />
      {refusal && (
        <p role="alert" className="field-refusal">
          {refusal}
        </p>
      )}
      <button type="button" className="plain" disabled={busy} onClick={() => void save()}>
        Salvar
      </button>{" "}
      <button type="button" className="plain" disabled={busy} onClick={close}>
        Cancelar
      </button>
    </div>
  );
}

/** "Corrigir tempo" do administrador no Histórico de apontamentos; [saved] relê o histórico. */
export function WorkedCorrection(props: Readonly<Props>) {
  const [open, setOpen] = useState(false);
  if (!open)
    return (
      <button type="button" onClick={() => setOpen(true)}>
        Corrigir tempo
      </button>
    );
  return <Editor {...props} close={() => setOpen(false)} />;
}
