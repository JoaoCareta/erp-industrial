import React from "react";
import { UnitCost } from "@erp/costs";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { displayQuantity } from "@erp/shared/format/quantity";
import { usePermission } from "@erp/shared/session/PlantSession";
import { itemsOf, type Catalog, type Kind } from "../domain/catalog";
import type { SubproductSnapshot } from "../domain/subproduct";
import { SubproductEditor } from "./SubproductEditor";
import type { Run } from "./useRun";
import { useSubproductSheet } from "./useSubproductSheet";

type Props = { all: Catalog; catalog: React.ReactNode; run: Run; onCatalog: (kind: Kind) => void };

/** A versão consultada; a mais recente ([latest]) mostra também o custo por unidade calculado. */
function PublishedSubproduct({ view, latest }: Readonly<{ view: SubproductSnapshot; latest?: number }>) {
  const { sheet, materials } = view;
  return (
    <>
      <article className="published-sheet">
        <h3>
          {view.subproduct.value.name} · V{view.version}
        </h3>
        <ul>
          {sheet.materials.map((m, i) => (
            <li key={m.materialId}>
              {materials[i].material.value.name} ·{" "}
              {displayQuantity(decimalFromNumber(m.perUnit), materials[i].unit.value.code)}
            </li>
          ))}
          {sheet.steps.map((step) => (
            <li key={step}>
              {step} · {displayQuantity(decimalFromNumber(sheet.stageMinutes?.[step] ?? 0), "min")}
            </li>
          ))}
        </ul>
      </article>
      {view.version === latest && <UnitCost itemId={view.subproduct.id} />}
    </>
  );
}

type State = ReturnType<typeof useSubproductSheet>;

/** Versões, consulta, custo e edição da ficha do subproduto escolhido. */
function SubproductSheet({ state, all, onCatalog }: Readonly<Pick<Props, "all" | "onCatalog"> & { state: State }>) {
  const canEdit = usePermission("engineering.edit");
  const canPublish = usePermission("engineering.publish");
  const { subproduct, sheet, view, draft } = state;
  const editing = canEdit && sheet;
  return (
    <>
      <div className="row">
        {state.versions?.map((v) => (
          <button key={v} aria-pressed={!sheet && view?.version === v} onClick={() => void state.consult(v)}>
            Consultar V{v}
          </button>
        ))}
      </div>
      {view && !sheet && <PublishedSubproduct key={view.version} view={view} latest={state.latest} />}
      {canEdit && state.canStartEditing && (
        <button type="button" onClick={state.edit}>
          {state.editLabel}
        </button>
      )}
      {editing && (
        <SubproductEditor
          sheet={editing}
          all={all}
          canPublish={canPublish}
          change={state.setSheet}
          submit={state.submit}
          cancel={() => state.setSheet(null)}
          onCatalog={onCatalog}
        />
      )}
      {editing && draft && <UnitCost itemId={subproduct} draft={draft.id} revision={draft.revision} />}
    </>
  );
}

/** Ficha do subproduto: só matérias-primas, as etapas que a fábrica faz e o custo por unidade calculado. */
export function SubproductSheetPage({ all, catalog, run, onCatalog }: Readonly<Props>) {
  const state = useSubproductSheet(run);
  return (
    <section>
      <h2>Ficha do subproduto e roteiro</h2>
      <p>Selecione um subproduto para consultar as matérias-primas e as etapas de cada unidade.</p>
      <div className="sheet-toolbar">
        <label>
          Subproduto{" "}
          <select value={state.subproduct} onChange={(e) => state.choose(e.target.value)}>
            <option value="">Selecione</option>
            {itemsOf(all, "subproduct")
              .filter((i) => i.value.active)
              .map((i) => (
                <option key={i.id} value={i.id}>
                  {i.value.name}
                </option>
              ))}
          </select>
        </label>
      </div>
      {catalog}
      {state.subproduct && <SubproductSheet state={state} all={all} onCatalog={onCatalog} />}
    </section>
  );
}
