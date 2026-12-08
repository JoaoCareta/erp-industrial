import React from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import type { Catalog, Item, Kind } from "../domain/catalog";
import type { EditableSheet } from "../domain/sheet";
import { DiscardDraft } from "./DiscardDraft";
import { KitPreview } from "./KitPreview";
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

type SheetProps = Readonly<Pick<Props, "all" | "onCatalog"> & { state: ReturnType<typeof useProductSheet> }>;

/** A composição em edição e, depois de salvo o rascunho, o calculado do kit e o custo do kit (composição, 4.8). */
function Editing({ state, all, onCatalog, sheet }: SheetProps & { sheet: EditableSheet }) {
  const canPublish = usePermission("engineering.publish");
  const { product, draft } = state;
  return (
    <>
      <SheetEditor
        sheet={sheet}
        all={all}
        canPublish={canPublish}
        change={state.setSheet}
        submit={state.submit}
        cancel={() => state.setSheet(null)}
        onCatalog={onCatalog}
      />
      {draft && (
        <>
          <KitPreview product={product} draft={draft} />
          <UnitCost itemId={product} draft={draft.id} revision={draft.revision} per="kit" />
        </>
      )}
    </>
  );
}

function ProductSheet({ state, all, onCatalog }: SheetProps) {
  const canEdit = usePermission("engineering.edit");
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
      {canEdit && sheet && <Editing state={state} all={all} onCatalog={onCatalog} sheet={sheet} />}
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
