import React from "react";
import { keyed } from "@erp/shared/ui/keyed";
import { plannedMaterial, plannedMinutes, type MaterialUse, type StepParameter } from "../domain/execution";

type Props = { parameters: StepParameter[]; materials: MaterialUse[]; cardQuantity: number; perKit: number };

const decimal = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 6 });

/**
 * Informativos, números, tempo e material previsto da etapa para as unidades do cartão. Na visão do setor a execução não traz os
 * materiais da OS: o material aparece pelo nome do parâmetro, sem unidade.
 */
function value(parameter: StepParameter, { materials, cardQuantity, perKit }: Omit<Props, "parameters">): string {
  if (parameter.kind === "info") return parameter.text ?? "";
  if (parameter.kind === "number") return decimal.format(parameter.value ?? 0);
  if (parameter.kind === "time") return decimal.format(plannedMinutes(parameter, cardQuantity, perKit)) + " min";
  const planned = decimal.format(plannedMaterial(parameter, cardQuantity, perKit));
  const material = materials.find((m) => m.materialId === parameter.materialId);
  return material ? material.name + " · " + planned + " " + material.unitCode : planned;
}

/** Linhas da lista de totais da etapa (`dl`), uma por parâmetro. */
export function StepParametersView({ parameters, ...card }: Readonly<Props>) {
  return (
    <>
      {keyed(parameters, (p) => p.name).map(({ key, item: parameter }) => (
        <div key={key}>
          <dt>{parameter.name}</dt>
          <dd>{value(parameter, card)}</dd>
        </div>
      ))}
    </>
  );
}
