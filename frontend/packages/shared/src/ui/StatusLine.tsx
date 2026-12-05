import React, { type ReactNode } from "react";

/** Consulta em andamento ou retorno de uma operação: o `<output>` anuncia o texto ao leitor de tela. */
export function StatusLine({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <p>
      <output>{children}</output>
    </p>
  );
}
