import React, { useState } from "react";

const focus = (line: HTMLElement | null) => line?.focus();

/** Resultado do último envio do cadastro: confirmação (`status`) ou erro do servidor (`alert`). */
export type Feedback = { role: "status" | "alert"; text: string } | null;

/** Recebe o foco: "Salvar" fica desabilitado durante o envio, e o foco cairia no início da página. */
export function SaveFeedback({ feedback }: Readonly<{ feedback: Feedback }>) {
  if (!feedback) return null;
  return (
    <p key={feedback.text} ref={focus} tabIndex={-1} role={feedback.role} className="catalog-feedback">
      {feedback.text}
    </p>
  );
}

/**
 * Envia o cadastro e guarda o resultado para o painel: a confirmação segue para `done`; na falha os
 * campos ficam como estão, para corrigir e reenviar. `clear` tira a mensagem quando um campo muda: ela fala sempre do que
 * está na tela.
 */
export function useSaveFeedback() {
  const [feedback, setFeedback] = useState<Feedback>(null);
  const [saving, setSaving] = useState(false);
  /** [text] pode depender do que [request] devolve, como o aviso do preço gravado junto com o cadastro. */
  const send = <T,>(
    request: Promise<T>,
    text: string | ((value: T) => string),
    done: (text: string, value: T) => void,
  ) => {
    setSaving(true);
    setFeedback(null);
    request
      .then(
        (value) => {
          const message = typeof text === "string" ? text : text(value);
          done(message, value);
          setFeedback({ role: "status", text: message });
        },
        (error: Error) => setFeedback({ role: "alert", text: error.message }),
      )
      .finally(() => setSaving(false));
  };
  return { feedback, saving, send, clear: () => setFeedback(null) };
}
