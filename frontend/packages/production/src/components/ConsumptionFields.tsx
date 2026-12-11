import React from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import type { MaterialUse } from "../domain/execution";

/**
 * Um material do apontamento: o previsto da etapa (ausente no material incluído; [estimated] enquanto o exato do servidor não
 * chega) e o consumo real digitado.
 */
export type ConsumptionLine = {
  materialId: string;
  name: string;
  unitCode: string;
  planned?: string;
  estimated?: boolean;
  real: string;
};

type Props = {
  lines: ConsumptionLine[];
  /** Os outros materiais da OS; vazio na visão do setor, que não conhece a OS inteira. */
  others: MaterialUse[];
  /** O material cujo consumo a tela recusou antes de enviar: o campo dele fica marcado. */
  refused?: string;
  change: (materialId: string, real: string) => void;
  include: (materialId: string) => void;
};

/**
 * O consumo real de cada material do apontamento (Economia): a tela traz o previsto da etapa, o operador zera, altera ou inclui
 * outro material da OS. Vai no apontamento só o que ele alterou ou incluiu, o zero inclusive.
 */
export function ConsumptionFields({ lines, others, refused, change, include }: Readonly<Props>) {
  if (!lines.length && !others.length) return null;
  return (
    <fieldset className="consumption-fields">
      <legend>Consumo real de material</legend>
      {lines.map((line) => (
        <label key={line.materialId} className="work-amount">
          <span>{"Consumo real de " + line.name}</span>
          <span>
            <AmountInput
              value={line.real}
              onValue={(real) => change(line.materialId, real)}
              aria-label={"Consumo real de " + line.name}
              aria-invalid={line.materialId === refused}
            />{" "}
            {line.unitCode}
          </span>
          {line.planned !== undefined && (
            <small>
              {"Previsto " + displayQuantity(line.planned, line.unitCode) + (line.estimated ? " (estimado)" : "")}
            </small>
          )}
        </label>
      ))}
      {others.length > 0 && (
        <label>
          Incluir material da OS{" "}
          <select value="" onChange={(e) => include(e.target.value)}>
            <option value="">Escolha um material</option>
            {others.map((m) => (
              <option key={m.materialId} value={m.materialId}>
                {m.name}
              </option>
            ))}
          </select>
        </label>
      )}
    </fieldset>
  );
}
