import React, { createContext, useContext, useRef, useState } from "react";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import { cleanText, INFO_MAX, MINUTES_MAX, PARAMETERS_MAX, STEP_NAME_MAX, type StepParameter } from "../domain/sheet";

type Catalogs = { all: Catalog; onCatalog: (kind: Kind) => void };
type Props = Catalogs & { parameters: StepParameter[]; update: (parameters: StepParameter[]) => void };
type ValueProps = Catalogs & {
  parameter: StepParameter;
  used: string[];
  replace: (parameter: StepParameter) => void;
};

/** Por quanto valem o tempo e o material da etapa: o kit na ficha do produto, a peça ou a unidade do subproduto. */
export type Per = "kit" | "peça" | "unidade";
/** A unidade dos parâmetros e se a etapa aceita material, definidos pelo roteiro que monta os cartões. */
export const StepUnit = createContext<{ per: Per; materials: boolean }>({ per: "kit", materials: true });

/** Menor quantidade com seis casas, como o servidor aceita. */
const SMALLEST = 0.000001;
const kindLabels: Record<StepParameter["kind"], string> = { time: "Tempo", material: "Material", info: "Informativo" };
const numberOrNone = (text: string) => (text ? Number(text) : undefined);

function ParameterValue({ parameter, used, replace, all, onCatalog }: Readonly<ValueProps>) {
  const { per } = useContext(StepUnit);
  if (parameter.kind === "time")
    return (
      <label>
        Minutos por {per}{" "}
        <input
          type="number"
          required
          min={SMALLEST}
          max={MINUTES_MAX}
          step={SMALLEST}
          value={parameter.minutes ?? ""}
          onChange={(e) => replace({ ...parameter, minutes: numberOrNone(e.target.value) })}
        />
      </label>
    );
  if (parameter.kind === "info")
    return (
      <label>
        Valor{" "}
        <input
          required
          maxLength={INFO_MAX}
          value={parameter.text ?? ""}
          onChange={(e) => replace({ ...parameter, text: e.target.value })}
          onBlur={(e) => replace({ ...parameter, text: cleanText(e.target.value) })}
        />
      </label>
    );
  // Dentro da etapa o material não se repete: a busca oferece só os que ainda não estão nela.
  const free = all.material.filter((m) => m.id === parameter.materialId || !used.includes(m.id));
  return (
    <>
      <ItemSearch
        key={parameter.materialId ?? ""}
        label="Material da etapa"
        items={free}
        id={parameter.materialId ?? ""}
        choose={(id) =>
          replace({ ...parameter, materialId: id, unitId: all.material.find((m) => m.id === id)?.value.unitId })
        }
        create={{ label: "Cadastrar matéria-prima", open: () => onCatalog("material") }}
      />
      <label>
        Quantidade do material por {per}{" "}
        <input
          type="number"
          required
          min={SMALLEST}
          step={SMALLEST}
          value={parameter.quantity ?? ""}
          onChange={(e) => replace({ ...parameter, quantity: numberOrNone(e.target.value) })}
        />
      </label>
      <span className="sheet-line-unit">{all.unit.find((u) => u.id === parameter.unitId)?.value.code}</span>
    </>
  );
}

/** Parâmetros da etapa: tempo, material consumido (só na ficha do produto) ou informação para o operador. */
export function StepParameters({ parameters, update, all, onCatalog }: Readonly<Props>) {
  const { materials } = useContext(StepUnit);
  const kinds = Object.entries(kindLabels).filter(([kind]) => materials || kind !== "material");
  // Chaves locais: o nome do parâmetro muda a cada letra e não serve de chave.
  const next = useRef(parameters.length);
  const [keys, setKeys] = useState(() => parameters.map((_, i) => i));
  const used = parameters.flatMap((p) => (p.kind === "material" && p.materialId ? [p.materialId] : []));
  const replace = (index: number, parameter: StepParameter) =>
    update(parameters.map((p, i) => (i === index ? parameter : p)));
  return (
    <div className="step-parameters">
      {parameters.map((parameter, index) => (
        <div key={keys[index]} className="row pricing-fields">
          <label>
            Tipo do parâmetro{" "}
            <select
              value={parameter.kind}
              onChange={(e) => replace(index, { kind: e.target.value as StepParameter["kind"], name: parameter.name })}
            >
              {kinds.map(([kind, label]) => (
                <option key={kind} value={kind}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label>
            Nome do parâmetro{" "}
            <input
              required
              maxLength={STEP_NAME_MAX}
              value={parameter.name}
              onChange={(e) => replace(index, { ...parameter, name: e.target.value })}
              onBlur={(e) => replace(index, { ...parameter, name: cleanText(e.target.value) })}
            />
          </label>
          <ParameterValue
            parameter={parameter}
            used={used}
            replace={(p) => replace(index, p)}
            all={all}
            onCatalog={onCatalog}
          />
          <button
            type="button"
            onClick={() => {
              setKeys(keys.filter((_, i) => i !== index));
              update(parameters.filter((_, i) => i !== index));
            }}
          >
            Remover parâmetro
          </button>
        </div>
      ))}
      <button
        type="button"
        disabled={parameters.length >= PARAMETERS_MAX}
        onClick={() => {
          setKeys([...keys, next.current++]);
          update([...parameters, { kind: "time", name: "" }]);
        }}
      >
        Incluir parâmetro
      </button>
    </div>
  );
}
