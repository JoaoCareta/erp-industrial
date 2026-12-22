import React from "react";
import { StatusLine } from "./StatusLine";

/** Espera de uma tabela: o contorno dela no lugar; o texto ("Carregando ordens…") é anunciado ao leitor de tela. */
export function Loading({ children, rows = 4 }: Readonly<{ children: string; rows?: number }>) {
  return (
    <div className="loading">
      <StatusLine>{children}</StatusLine>
      <div className="loading-rows" aria-hidden="true">
        {Array.from({ length: rows }, (_, row) => (
          <span key={row} />
        ))}
      </div>
    </div>
  );
}
