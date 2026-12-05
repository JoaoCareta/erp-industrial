import React from "react";
import { usePermission } from "../../shared/session/PlantSession";
import type { Catalog, Item, Kind } from "../domain/catalog";
import { DiscardDraft } from "./DiscardDraft";
import { PublishedSheet } from "./PublishedSheet";
import { SheetEditor } from "./SheetEditor";
import { useProductSheet } from "./useProductSheet";
import type { Run } from "./useRun";

type Props = {
  all: Catalog;
  initialProduct: string;
  catalog: React.ReactNode;
  run: Run;
  onCatalog: (kind: Kind) => void;
};

const activeOptions = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));

function ProductSheet({
  state,
  all,
  onCatalog,
}: Readonly<Pick<Props, "all" | "onCatalog"> & { state: ReturnType<typeof useProductSheet> }>) {
  const canEdit = usePermission("engineering.edit");
  const canPublish = usePermission("engineering.publish");
  const { sheet, view, versions } = state;
  return (
    <>
      <div className="row">
        {versions?.map((v) => (
          <button key={v} aria-pressed={!sheet && view?.version === v} onClick={() => state.consult(v)}>
            Consultar V{v}
          </button>
        ))}
      </div>
      {view && !sheet && <PublishedSheet key={view.version} view={view} />}
      {canEdit && state.canStartEditing && (
        <button type="button" onClick={state.edit}>
          {state.editLabel}
        </button>
      )}
      {canEdit && state.canStartEditing && state.resumable && <DiscardDraft discard={state.discard} />}
      {canEdit && sheet && (
        <SheetEditor
          sheet={sheet}
          all={all}
          canPublish={canPublish}
          change={state.setSheet}
          submit={state.submit}
          cancel={() => state.setSheet(null)}
          onCatalog={onCatalog}
        />
      )}
    </>
  );
}

/** Consulta das versões publicadas e edição do rascunho da ficha do produto. */
export function SheetPage({ all, initialProduct, catalog, run, onCatalog }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const state = useProductSheet(initialProduct, run);
  return (
    <section>
      <h2>Ficha do produto e roteiro</h2>
      <p>Selecione um produto para consultar suas peças, materiais e etapas de fabricação.</p>
      <div className="sheet-toolbar">
        <label>
          Produto pai{" "}
          <select value={state.product} onChange={(e) => state.choose(e.target.value)}>
            <option value="">Selecione</option>
            {activeOptions(all.product)}
          </select>
        </label>
        {canEdit && <button onClick={() => onCatalog("product")}>Novo</button>}
      </div>
      {catalog}
      {state.product && <ProductSheet state={state} all={all} onCatalog={onCatalog} />}
    </section>
  );
}
