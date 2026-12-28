import React, { useId } from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import type { ExcessTo } from "../domain/execution";
import { FieldError, refusedField } from "./common";

type Props = {
  excess: number;
  /** A última etapa da peça: o excedente entra pronto no estoque. */
  last: boolean;
  /** O nome da etapa seguinte, quando o setor a vê. */
  next: string | null;
  /** OS de produto intermediário: no meio do roteiro o excedente só segue; pronto, entra pela conferência. */
  intermediateProduct: boolean;
  choice: ExcessTo | null;
  /** O apontamento foi enviado sem o destino. */
  refused: boolean;
  choose: (choice: ExcessTo) => void;
};

/**
 * O destino do excedente do apontamento (estoque de peças): fora da última etapa, segue para a próxima ou vai para o estoque
 * daquela etapa; na última, entra pronto. A OS de produto intermediário não tem estoque pela metade: no meio do roteiro ele só segue.
 */
export function ExcessChoice({ excess, last, next, intermediateProduct, choice, refused, choose }: Readonly<Props>) {
  const errorId = useId();
  if (!excess) return null;
  const refusal = refused ? "Escolha se o excedente segue para a próxima etapa ou vai para o estoque." : undefined;
  const pieces = "O excedente de " + integerFormat.format(excess) + (excess === 1 ? " peça" : " peças");
  if (last)
    return (
      <p>
        {pieces +
          (intermediateProduct
            ? " entra no estoque do produto intermediário pela conferência."
            : " vai para o estoque como peça pronta.")}
      </p>
    );
  const following = next ?? "a próxima etapa";
  if (intermediateProduct)
    return <p>{pieces + " segue para " + following + ": o do produto intermediário só vai ao estoque pronto."}</p>;
  return (
    <fieldset className="excess-choice" role="radiogroup" {...refusedField(errorId, refusal)}>
      <legend>{pieces} segue para a próxima etapa ou vai para o estoque?</legend>
      <label>
        <input type="radio" name="excessTo" checked={choice === "next"} onChange={() => choose("next")} /> Segue para{" "}
        {following}
      </label>
      <label>
        <input type="radio" name="excessTo" checked={choice === "stock"} onChange={() => choose("stock")} /> Vai para o
        estoque
      </label>
      <FieldError id={errorId} text={refusal} />
    </fieldset>
  );
}
