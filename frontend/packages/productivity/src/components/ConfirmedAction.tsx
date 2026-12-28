import React, { useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { sentence } from "@erp/shared/ui/entryValues";

type Props = {
  /** O texto do botão e, para quem só ouve a tela, o registro a que ele se refere. */
  label: string;
  of: string;
  title: string;
  confirm: string;
  cancel: string;
  /** O que a ação desfaz. */
  children: ReactNode;
  /** Repetir a ação no servidor não muda nada: sem confirmação, a pessoa tenta de novo. */
  act: () => Promise<unknown>;
  done: () => void;
};

const failureOf = (e: unknown) =>
  e instanceof ApiError && e.refused
    ? "Operação recusada. " + sentence(refusalDetail(e, "Confira sua permissão"))
    : unansweredText(e, "Sem confirmação do servidor. Tente de novo.");

/** Botão que pede confirmação antes de estornar ou excluir; a recusa do servidor fica junto dele. */
export function ConfirmedAction({ label, of, title, confirm, cancel, children, act, done }: Readonly<Props>) {
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState("");
  async function run() {
    setBusy(true);
    setFailure("");
    try {
      await act();
      done();
    } catch (e) {
      setFailure(failureOf(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <button
        type="button"
        className="danger"
        aria-label={label + " " + of}
        disabled={busy}
        onClick={() => setConfirming(true)}
      >
        {label}
      </button>
      <StatusLine refusal={failure !== ""}>{failure}</StatusLine>
      {/* Fora da lista, que dá aos botões das linhas a aparência de link. */}
      {confirming &&
        createPortal(
          <ConfirmDialog
            danger
            title={title}
            confirm={confirm}
            cancel={cancel}
            onConfirm={() => void run()}
            close={() => setConfirming(false)}
          >
            {children}
          </ConfirmDialog>,
          document.body,
        )}
    </>
  );
}
