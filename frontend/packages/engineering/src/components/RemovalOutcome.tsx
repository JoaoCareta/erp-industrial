import React from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { Outcome } from "./useRun";

const focus = (line: HTMLDivElement | null) => line?.focus();

/**
 * O que deu a exclusão da versão, acima da ficha. Recebe o foco: o botão de excluir fica no fim da ficha, longe daqui, e
 * some com a versão.
 */
export function RemovalOutcome({ outcome }: Readonly<{ outcome: Outcome }>) {
  if (!outcome.text) return null;
  return (
    <div key={outcome.text} ref={focus} tabIndex={-1}>
      <StatusLine refusal={outcome.refusal}>{outcome.text}</StatusLine>
    </div>
  );
}
