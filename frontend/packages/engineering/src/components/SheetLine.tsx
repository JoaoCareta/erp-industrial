import React from "react";
import { RemoveButton } from "./RemoveButton";

/** Os títulos das colunas da composição, só no alto; no celular cada campo mostra o próprio rótulo. */
export const LinesHead = ({ kind, titles }: Readonly<{ kind: "item" | "input"; titles: string[] }>) => (
  <div className={"sheet-lines-head " + kind + "-line"} aria-hidden="true">
    {titles.map((title) => (
      <span key={title}>{title}</span>
    ))}
  </div>
);

type RemoveLineProps = { what: string; legend: string; blank: boolean; remove: () => void };

/** Tira a linha da ficha em edição; a linha sem item escolhido sai sem perguntar. */
export const RemoveLine = ({ what, legend, blank, remove }: Readonly<RemoveLineProps>) => (
  <RemoveButton
    label="Remover"
    name={"Remover " + what}
    className="sheet-line-remove"
    blank={blank}
    title={"Remover " + what + "?"}
    confirm="Remover"
    cancel={"Manter " + what}
    remove={remove}
  >
    {legend} sai desta ficha em edição, com a quantidade e as etapas informadas nela. A versão publicada não muda.
  </RemoveButton>
);
