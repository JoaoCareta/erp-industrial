import React from "react";
import { timeName } from "@erp/shared/domain/parameters";
import { keyed } from "@erp/shared/ui/keyed";
import {
  plannedMaterial,
  plannedMinutes,
  type MaterialUse,
  type PlannedMaterial,
  type StepParameter,
} from "../domain/execution";

type Props = {
  parameters: StepParameter[];
  materials: MaterialUse[];
  /** O previsto da etapa, com nome e unidade: na visão do setor, sem os materiais da OS, é dele que vem a unidade. */
  planned?: PlannedMaterial[];
  cardQuantity: number;
  perKit: number;
  /** O cartão anda em unidades do produto (o roteiro do produto), não em peças: o tempo é "por unidade". */
  product: boolean;
};

const decimal = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 6 });
/** O tempo previsto do cartão, com as duas casas do minuto digitado: o "a cada" raramente divide exato. */
const total = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 2 });
/** O tempo por unidade, com as quatro casas que a ficha mostra ao lado do campo. */
const perUnit = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });

/**
 * Informativos, números, tempo e material previsto da etapa para as unidades do cartão. O tempo diz que é o previsto do cartão
 * e, ao lado, o tempo por unidade (dia na fábrica, A2-19). O material vem com nome e unidade, dos materiais da OS ou, na visão
 * do setor, do previsto da etapa; sem nenhum dos dois, só a quantidade.
 */
function value(parameter: StepParameter, card: Omit<Props, "parameters">): string {
  const { materials, planned = [], cardQuantity, perKit, product } = card;
  if (parameter.kind === "info") return parameter.text ?? "";
  if (parameter.kind === "number") return decimal.format(parameter.value ?? 0);
  if (parameter.kind === "time") {
    const each = perUnit.format(plannedMinutes(parameter, 1, perKit));
    return (
      total.format(plannedMinutes(parameter, cardQuantity, perKit)) +
      " min previstos (" +
      each +
      " min por " +
      (product ? "unidade" : "peça") +
      ")"
    );
  }
  const quantity = decimal.format(plannedMaterial(parameter, cardQuantity, perKit));
  const material =
    materials.find((m) => m.materialId === parameter.materialId) ??
    planned.find((m) => m.materialId === parameter.materialId);
  return material ? material.name + " · " + quantity + " " + material.unitCode : quantity;
}

/** Linhas da lista de totais da etapa (`dl`), uma por parâmetro; o de tempo sem o "(min por …)" do nome. */
export function StepParametersView({ parameters, ...card }: Readonly<Props>) {
  return (
    <>
      {keyed(parameters, (p) => p.name).map(({ key, item: parameter }) => (
        <div key={key}>
          <dt>{parameter.kind === "time" ? timeName(parameter.name) : parameter.name}</dt>
          <dd>{value(parameter, card)}</dd>
        </div>
      ))}
    </>
  );
}
