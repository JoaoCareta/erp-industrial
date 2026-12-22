import React, { useId } from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import type { MaterialUse } from "../domain/execution";
import { FieldError, refusedField } from "./common";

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
  /** O motivo da recusa de cada material cujo consumo a tela não aceitou, embaixo do campo dele. */
  refused: Record<string, string | undefined>;
  change: (materialId: string, real: string) => void;
  include: (materialId: string) => void;
};

/**
 * O consumo real de cada material do apontamento (Economia): a tela traz o previsto da etapa, o operador zera, altera ou inclui
 * outro material da OS. Vai no apontamento só o que ele alterou ou incluiu, o zero inclusive.
 */
export function ConsumptionFields({ lines, others, refused, change, include }: Readonly<Props>) {
  const errorId = useId();
  if (!lines.length && !others.length) return null;
  return (
    <fieldset className="consumption-fields">
      <legend>Consumo real de material</legend>
      {lines.map((line) => (
        <div key={line.materialId} className="entry-field">
          <label className="work-amount">
            <span>{"Consumo real de " + line.name}</span>
            <span>
              <AmountInput
                value={line.real}
                onValue={(real) => change(line.materialId, real)}
                aria-label={"Consumo real de " + line.name}
                {...refusedField(errorId + line.materialId, refused[line.materialId])}
              />{" "}
              {line.unitCode}
            </span>
            {line.planned !== undefined && (
              <small>
                {"Previsto " + displayQuantity(line.planned, line.unitCode) + (line.estimated ? " (estimado)" : "")}
              </small>
            )}
          </label>
          <FieldError id={errorId + line.materialId} text={refused[line.materialId]} />
        </div>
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
