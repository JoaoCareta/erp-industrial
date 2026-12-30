import React, { useContext } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import type { SectorParameter } from "@erp/shared/domain/parameters";
import { textLimits } from "@erp/shared/domain/textLimits";
import { NumberInput } from "@erp/shared/ui/AmountInput";
import { ItemSearch } from "./ItemSearch";
import { keyed } from "@erp/shared/ui/keyed";
import { stageName } from "@erp/shared/navigation/routes";
import type { Catalog, Kind } from "../domain/catalog";
import { perOne } from "../domain/cycle";
import { fieldValue, withField, type FieldValue } from "../domain/sectorFields";
import { cleanText, type RouteSector, type RouteStep } from "../domain/sheet";
import { PartInputs, StepUnit } from "./StepUnit";
import { TimeField } from "./TimeField";

type Catalogs = { all: Catalog; onCatalog: (kind: Kind) => void };
type FieldProps = Catalogs & { step: RouteStep; field: SectorParameter; set: (value: FieldValue | undefined) => void };
type Props = Catalogs & {
  step: RouteStep;
  sector: RouteSector | undefined;
  update: (step: RouteStep) => void;
};

/** Campo Tempo, Número ou Informativo do setor; vazio, o parâmetro não fica na etapa. */
function SimpleField({ step, field, set }: Readonly<FieldProps>) {
  const saved = fieldValue(step, field);
  if (field.kind === "time") return <TimeField name={field.name} saved={saved} set={set} />;
  if (field.kind === "info")
    return (
      <label>
        {field.name}{" "}
        <input
          maxLength={textLimits.stepText}
          value={saved?.text ?? ""}
          onChange={(e) => set(e.target.value ? { text: e.target.value } : undefined)}
          onBlur={(e) => set(cleanText(e.target.value) ? { text: cleanText(e.target.value) } : undefined)}
        />
      </label>
    );
  return (
    <label>
      {field.name}{" "}
      <NumberInput
        value={saved?.value ?? undefined}
        onNumber={(value) => set(value === undefined ? undefined : { value })}
      />
    </label>
  );
}

/** Campo Material na ficha do produto: o material da etapa, a quantidade por unidade e a unidade de medida. */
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
        Quantidade de {field.name} por {perOne[per]}{" "}
        <NumberInput
          places={SHEET_QUANTITY_DIGITS}
          value={saved?.quantity ?? undefined}
          onNumber={(quantity) => keep({ ...value, quantity })}
        />
      </label>
      <span className="unit">{all.unit.find((u) => u.id === saved?.unitId)?.value.code}</span>
    </div>
  );
}

/** Campos Material na ficha da peça e na do produto intermediário: o material vem dos insumos, não da etapa. */
function MaterialInputs({ step, fields }: Readonly<{ step: RouteStep; fields: SectorParameter[] }>) {
  const inputs = useContext(PartInputs);
  const names = fields.map((field) => field.name).join(", ");
  if (!inputs) return <p>{names} (material): informe nos insumos do produto intermediário.</p>;
  const consumed = inputs.at(step.name);
  return (
    <div className="step-inputs">
      <span className="step-group-title">{names} (material) · nos insumos da peça</span>
      {consumed.length ? (
        <ul>
          {keyed(consumed, (input) => input).map(({ key, item }) => (
            <li key={key}>
              {item} <small>· consumido em {stageName(step.name)}</small>
            </li>
          ))}
        </ul>
      ) : (
        <p>Nenhum insumo consumido em {stageName(step.name)}.</p>
      )}
      <button type="button" onClick={() => inputs.add(step.name)}>
        <span aria-hidden="true">+ </span>Adicionar insumo em {stageName(step.name)}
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

/**
 * Recolhido, o grupo reabre quando o navegador recusa um campo dele. Ele abre com animação, e o campo só aceita o foco no segundo
 * quadro: aí o navegador aponta de novo o campo recusado.
 */
function reopen({ currentTarget: group, target }: React.InvalidEvent<HTMLDetailsElement>) {
  if (group.open) return;
  const refused = target as Element;
  group.open = true;
  requestAnimationFrame(() =>
    requestAnimationFrame(() => refused instanceof HTMLInputElement && refused.reportValidity()),
  );
}

/** Os campos que o setor da etapa cadastrou (Permissões › Setores). */
export function SectorFields({ sector, ...group }: Readonly<Props>) {
  if (!sector) return <p>Escolha o setor para ver os parâmetros da etapa.</p>;
  const fields = sector.parameters;
  return (
    <details open onInvalidCapture={reopen}>
      <summary>Parâmetros de {stageName(sector.name)}</summary>
      <SimpleFields {...group} fields={fields.filter((field) => field.kind !== "material")} />
      <MaterialFields {...group} fields={fields.filter((field) => field.kind === "material")} />
      {!fields.length && (
        <p>O setor {stageName(sector.name)} não tem parâmetros. Cadastre em Permissões › Equipes e setores.</p>
      )}
    </details>
  );
}
