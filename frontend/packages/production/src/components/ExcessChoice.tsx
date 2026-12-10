import React from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import type { ExcessTo } from "../domain/execution";

type Props = {
  excess: number;
  /** A última etapa da peça: o excedente entra pronto no estoque. */
  last: boolean;
  /** O nome da etapa seguinte, quando o setor a vê. */
  next: string | null;
  /** OS de subproduto: no meio do roteiro o excedente só segue; pronto, entra pela conferência. */
  subproduct: boolean;
  choice: ExcessTo | null;
  choose: (choice: ExcessTo) => void;
};

/**
 * O destino do excedente do apontamento (estoque de peças): fora da última etapa, segue para a próxima ou vai para o estoque
 * daquela etapa; na última, entra pronto. A OS de subproduto não tem estoque pela metade: no meio do roteiro ele só segue.
 */
export function ExcessChoice({ excess, last, next, subproduct, choice, choose }: Readonly<Props>) {
  if (!excess) return null;
  const pieces = "O excedente de " + integerFormat.format(excess) + (excess === 1 ? " peça" : " peças");
  if (last)
    return (
      <p>
        {pieces +
          (subproduct ? " entra no estoque do subproduto pela conferência." : " vai para o estoque como peça pronta.")}
      </p>
    );
  const following = next ?? "a próxima etapa";
  if (subproduct) return <p>{pieces + " segue para " + following + ": o do subproduto só vai ao estoque pronto."}</p>;
  return (
    <fieldset className="excess-choice">
      <legend>{pieces} segue para a próxima etapa ou vai para o estoque?</legend>
      <label>
        <input type="radio" name="excessTo" checked={choice === "next"} onChange={() => choose("next")} /> Segue para{" "}
        {following}
      </label>
      <label>
        <input type="radio" name="excessTo" checked={choice === "stock"} onChange={() => choose("stock")} /> Vai para o
        estoque
      </label>
    </fieldset>
  );
}
