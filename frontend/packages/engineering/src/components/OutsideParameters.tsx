import React, { useContext } from "react";
import { parameterKinds } from "@erp/shared/domain/parameters";
import { keyed } from "@erp/shared/ui/keyed";
import { stageName } from "@erp/shared/navigation/routes";
import type { Catalog } from "../domain/catalog";
import { perOne, sheetDecimal, timeText, type Per } from "../domain/cycle";
import { outsideSector } from "../domain/sectorFields";
import type { RouteSector, RouteStep, StepParameter } from "../domain/sheet";
import { RemoveButton } from "./RemoveButton";
import { StepUnit } from "./StepUnit";

type Props = { step: RouteStep; sector: RouteSector | undefined; update: (step: RouteStep) => void; all: Catalog };

/** O valor gravado do parâmetro, como a ficha o mostra. */
function described(parameter: StepParameter, per: Per, all: Catalog): string {
  if (parameter.kind === "info") return parameter.text ?? "";
  if (parameter.kind === "number") return sheetDecimal(parameter.value);
  if (parameter.kind === "time") return timeText(parameter, per);
  const material = all.material.find((m) => m.id === parameter.materialId)?.value.name ?? "material";
  const unit = all.unit.find((u) => u.id === parameter.unitId)?.value.code ?? "";
  return `${material} · ${sheetDecimal(parameter.quantity)} ${unit} por ${perOne[per]}`;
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
            <RemoveButton
              label="Remover"
              name={`Remover ${item.name}`}
              title={`Remover ${item.name}?`}
              confirm="Remover"
              cancel="Manter"
              remove={() => update({ ...step, parameters: step.parameters?.filter((p) => p !== item) })}
            >
              O parâmetro sai desta ficha em edição e deixa de contar no custo e no tempo dela.
            </RemoveButton>
          </li>
        ))}
      </ul>
      <p>
        {sector ? `O setor ${stageName(sector.name)} não tem estes parâmetros.` : "A etapa ainda não tem setor."} Eles
        continuam na ficha até você remover.
      </p>
    </div>
  );
}
