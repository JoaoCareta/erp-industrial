import React, { useContext, type ReactNode } from "react";
import { TYPED_STEP } from "@erp/shared/domain/decimal";
import type { SectorParameter } from "@erp/shared/domain/parameters";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import { keyed } from "@erp/shared/ui/keyed";
import type { Catalog, Kind } from "../domain/catalog";
import { fieldValue, withField, type FieldValue } from "../domain/sectorFields";
import { cleanText, INFO_MAX, MINUTES_MAX, NUMBER_MAX, type RouteSector, type RouteStep } from "../domain/sheet";
import { PartInputs, StepUnit } from "./StepUnit";

type Catalogs = { all: Catalog; onCatalog: (kind: Kind) => void };
type FieldProps = Catalogs & { step: RouteStep; field: SectorParameter; set: (value: FieldValue | undefined) => void };
type Props = Catalogs & {
  step: RouteStep;
  sector: RouteSector | undefined;
  update: (step: RouteStep) => void;
  /** O bloco do corte, na etapa de corte. */
  children?: ReactNode;
};

const numberOrNone = (text: string) => (text ? Number(text) : undefined);

/** Campo Tempo, Número ou Informativo do setor; vazio, o parâmetro não fica na etapa. */
function SimpleField({ step, field, set }: Readonly<FieldProps>) {
  const { per } = useContext(StepUnit);
  const saved = fieldValue(step, field);
  if (field.kind === "info")
    return (
      <label>
        {field.name}{" "}
        <input
          maxLength={INFO_MAX}
          value={saved?.text ?? ""}
          onChange={(e) => set(e.target.value ? { text: e.target.value } : undefined)}
          onBlur={(e) => set(cleanText(e.target.value) ? { text: cleanText(e.target.value) } : undefined)}
        />
      </label>
    );
  const time = field.kind === "time";
  return (
    <label>
      {time ? `${field.name} (min por ${per})` : field.name}{" "}
      <input
        type="number"
        min={TYPED_STEP}
        max={time ? MINUTES_MAX : NUMBER_MAX}
        step={TYPED_STEP}
        value={(time ? saved?.minutes : saved?.value) ?? ""}
        onChange={(e) => {
          const typed = numberOrNone(e.target.value);
          if (typed === undefined) set(undefined);
          else set(time ? { minutes: typed } : { value: typed });
        }}
      />
    </label>
  );
}

/** Campo Material na ficha do produto: o material da etapa, a quantidade por kit e a unidade. */
function MaterialField({ step, field, set, all, onCatalog }: Readonly<FieldProps>) {
  const { per } = useContext(StepUnit);
  const saved = fieldValue(step, field);
  // Dentro da etapa o material não se repete: a busca oferece só os que outro campo ainda não usa.
  const used = new Set(
    (step.parameters ?? []).filter((p) => p !== saved && p.kind === "material").map((p) => p.materialId),
  );
  const value = { materialId: saved?.materialId, unitId: saved?.unitId, quantity: saved?.quantity };
  const keep = (next: FieldValue) => set(next.materialId || next.quantity !== undefined ? next : undefined);
  return (
    <div className="step-material">
      <ItemSearch
        key={saved?.materialId ?? ""}
        label={field.name}
        items={all.material.filter((m) => !used.has(m.id))}
        id={saved?.materialId ?? ""}
        choose={(id) =>
          keep({ ...value, materialId: id || undefined, unitId: all.material.find((m) => m.id === id)?.value.unitId })
        }
        create={{ label: "Cadastrar matéria-prima", open: () => onCatalog("material") }}
        optional
      />
      <label>
        Quantidade de {field.name} por {per}{" "}
        <input
          type="number"
          min={TYPED_STEP}
          step={TYPED_STEP}
          value={saved?.quantity ?? ""}
          onChange={(e) => keep({ ...value, quantity: numberOrNone(e.target.value) })}
        />
      </label>
      <span className="unit">{all.unit.find((u) => u.id === saved?.unitId)?.value.code}</span>
    </div>
  );
}

/** Campos Material na ficha da peça e na do subproduto: o material vem dos insumos, não da etapa (decisão D1). */
function MaterialInputs({ step, fields }: Readonly<{ step: RouteStep; fields: SectorParameter[] }>) {
  const inputs = useContext(PartInputs);
  const names = fields.map((field) => field.name).join(", ");
  if (!inputs) return <p>{names} (material): informe nas matérias-primas do subproduto.</p>;
  const consumed = inputs.at(step.name);
  return (
    <div className="step-inputs">
      <span className="step-group-title">{names} (material) · nos insumos da peça</span>
      {consumed.length ? (
        <ul>
          {keyed(consumed, (input) => input).map(({ key, item }) => (
            <li key={key}>
              {item} <small>· consumido em {step.name}</small>
            </li>
          ))}
        </ul>
      ) : (
        <p>Nenhum insumo consumido em {step.name}.</p>
      )}
      <button type="button" onClick={() => inputs.add(step.name)}>
        <span aria-hidden="true">+ </span>Adicionar insumo em {step.name}
      </button>
    </div>
  );
}

type GroupProps = Catalogs & { step: RouteStep; fields: SectorParameter[]; update: (step: RouteStep) => void };

const fieldProps = ({ step, all, onCatalog, update }: GroupProps, field: SectorParameter): FieldProps => ({
  step,
  field,
  all,
  onCatalog,
  set: (value) => update(withField(step, field, value)),
});

/** Os campos Tempo, Número e Informativo do setor, numa linha. */
function SimpleFields(group: Readonly<GroupProps>) {
  if (!group.fields.length) return null;
  return (
    <div className="row pricing-fields">
      {group.fields.map((field) => (
        <SimpleField key={field.kind + field.name} {...fieldProps(group, field)} />
      ))}
    </div>
  );
}

/** Os campos Material do setor: a busca e a quantidade na ficha do produto; os insumos nas outras fichas. */
function MaterialFields(group: Readonly<GroupProps>) {
  const { materials } = useContext(StepUnit);
  if (!group.fields.length) return null;
  if (!materials) return <MaterialInputs step={group.step} fields={group.fields} />;
  return (
    <div className="step-materials">
      {group.fields.map((field) => (
        <MaterialField key={field.name} {...fieldProps(group, field)} />
      ))}
    </div>
  );
}

/** Os campos que o setor da etapa cadastrou (Permissões › Setores) e, na etapa de corte, o bloco do corte. */
export function SectorFields({ sector, children, ...group }: Readonly<Props>) {
  const fields = sector?.parameters ?? [];
  if (!sector && !children) return <p>Escolha o setor para ver os parâmetros da etapa.</p>;
  return (
    <details open>
      <summary>{sector ? `Parâmetros de ${sector.name}` : "Parâmetros da etapa"}</summary>
      {children}
      <SimpleFields {...group} fields={fields.filter((field) => field.kind !== "material")} />
      <MaterialFields {...group} fields={fields.filter((field) => field.kind === "material")} />
      {sector && !fields.length && !children && (
        <p>O setor {sector.name} não tem parâmetros. Cadastre em Permissões › Gerenciar equipes › Setores.</p>
      )}
    </details>
  );
}
