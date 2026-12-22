import React from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { Outcome } from "./useRun";

const focus = (line: HTMLDivElement | null) => line?.focus();

/**
 * O que deu salvar, publicar ou excluir uma versão da ficha. Recebe o foco: o botão clicado fica desabilitado durante o envio
 * ou some com a edição e com a versão, e o foco cairia no início da página.
 */
export function SheetOutcome({ outcome }: Readonly<{ outcome: Outcome }>) {
  if (!outcome.text) return null;
  return (
    <div key={outcome.text} ref={focus} tabIndex={-1}>
      <StatusLine refusal={outcome.refusal}>{outcome.text}</StatusLine>
    </div>
  );
}
