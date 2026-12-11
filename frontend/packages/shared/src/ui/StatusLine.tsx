import React, { type ReactNode } from "react";

/**
 * Consulta em andamento ou retorno de uma operação: o `<output>` anuncia o texto ao leitor de tela. A recusa
 * (`refusal`) tem o visual de erro das outras telas (`.field-refusal` do base.css).
 */
export function StatusLine({ children, refusal = false }: Readonly<{ children: ReactNode; refusal?: boolean }>) {
  return (
    <p className={refusal ? "field-refusal" : undefined}>
      <output>{children}</output>
    </p>
  );
}
