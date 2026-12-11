import React, { useContext } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { parameterKinds } from "@erp/shared/domain/parameters";
import { keyed } from "@erp/shared/ui/keyed";
import type { Catalog } from "../domain/catalog";
import { outsideSector } from "../domain/sectorFields";
import type { RouteSector, RouteStep, StepParameter } from "../domain/sheet";
import { StepUnit, type Per } from "./StepUnit";

type Props = { step: RouteStep; sector: RouteSector | undefined; update: (step: RouteStep) => void; all: Catalog };

/** Até as quatro casas da quantidade de material (ADR 0018); o tempo e o número têm duas. */
const decimal = (value: number | null | undefined) =>
  (value ?? 0).toLocaleString("pt-BR", { maximumFractionDigits: SHEET_QUANTITY_DIGITS });

/** O valor gravado do parâmetro, como a ficha o mostra. */
function described(parameter: StepParameter, per: Per, all: Catalog): string {
  if (parameter.kind === "info") return parameter.text ?? "";
  if (parameter.kind === "number") return decimal(parameter.value);
  if (parameter.kind === "time") return `${decimal(parameter.minutes)} min por ${per}`;
  const material = all.material.find((m) => m.id === parameter.materialId)?.value.name ?? "material";
  const unit = all.unit.find((u) => u.id === parameter.unitId)?.value.code ?? "";
  return `${material} · ${decimal(parameter.quantity)} ${unit} por ${per}`;
}

/**
 * Parâmetros gravados que o setor da etapa não cadastra (do editor livre antigo ou de outro setor): ficam na ficha, com
 * custo e tempo, até a pessoa remover. Não se editam aqui; o setor é quem define os campos.
 */
export function OutsideParameters({ step, sector, update, all }: Readonly<Props>) {
  const { per } = useContext(StepUnit);
  const outside = outsideSector(step, sector);
  if (!outside.length) return null;
  return (
    <div className="step-outside">
      <strong>Fora do setor</strong>
      <ul>
        {keyed(outside, (p) => p.kind + p.name).map(({ key, item }) => (
          <li key={key}>
            <span>
              {item.name} · {parameterKinds[item.kind]} · {described(item, per, all)}
            </span>
            <button
              type="button"
              aria-label={`Remover ${item.name}`}
              onClick={() => update({ ...step, parameters: step.parameters?.filter((p) => p !== item) })}
            >
              Remover
            </button>
          </li>
        ))}
      </ul>
      <p>
        {sector ? `O setor ${sector.name} não tem estes parâmetros.` : "A etapa ainda não tem setor."} Eles continuam na
        ficha até você remover.
      </p>
    </div>
  );
}
