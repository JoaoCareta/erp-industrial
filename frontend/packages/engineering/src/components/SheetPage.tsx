import React, { useState } from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { itemsOf, type Catalog, type FormKind, type Item } from "../domain/catalog";
import { filledProduct } from "../domain/filled";
import type { EditableSheet, Snapshot } from "../domain/sheet";
import { draftPreviewPath, versionPreviewPath } from "../api";
import { ConversionPanel } from "./ConversionPanel";
import { DiscardDraft } from "./DiscardDraft";
import { DraftNotice } from "./DraftNotice";
import { KitPreview } from "./KitPreview";
import { PublishedSheet } from "./PublishedSheet";
import { RemovalOutcome } from "./RemovalOutcome";
import { RemoveVersion } from "./RemoveVersion";
import { SheetEditor } from "./SheetEditor";
import { useProductSheet } from "./useProductSheet";
import type { Run } from "./useRun";

type Props = {
  all: Catalog;
  initialProduct: string;
  catalog: React.ReactNode;
  run: Run;
  onCatalog: (kind: FormKind) => void;
  /** A ficha do kit de produtos (ADR 0028): só os kits na escolha, e só produtos que não são kit na ficha do produto. */
  bundle?: boolean;
};

const activeOptions = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));

type SheetProps = Readonly<Pick<Props, "all" | "onCatalog" | "bundle"> & { state: ReturnType<typeof useProductSheet> }>;
type State = SheetProps["state"];

/** A última versão em consulta, ainda no formato antigo: alguma peça com roteiro na linha (composição, 4.7). */
const convertible = ({ view, versions, resumable }: State) =>
  !resumable &&
  view?.version === Math.max(...(versions ?? [])) &&
  view.sheet.pieces.some((piece) => piece.steps.length > 0);

/** Os botões de começar: editar ou retomar o rascunho, excluí-lo, converter o formato antigo e excluir a versão em consulta. */
function StartEditing({ state, convert }: Readonly<{ state: State; convert: () => void }>) {
  const { view } = state;
  if (!state.canStartEditing) return null;
  return (
    <div className="row">
      <button type="button" onClick={state.edit}>
        {state.editLabel}
      </button>
      {state.resumable && <DiscardDraft discard={state.discard} />}
      {convertible(state) && (
        <button type="button" onClick={convert}>
          Converter para fichas de peça
        </button>
      )}
      {view && (
        <RemoveVersion name={view.product.value.name} version={view.version} remove={() => state.remove(view.version)}>
          Ela sai da Engenharia, da Nova OS e de Custos, e não volta. As OS já criadas com a V{view.version} continuam
          abrindo normalmente.
        </RemoveVersion>
      )}
    </div>
  );
}

/**
 * A versão consultada, com o calculado do produto que vem das fichas das peças congeladas nela; a mais recente mostra
 * também o custo do produto, como a peça e o subproduto publicados.
 */
function PublishedKit({ product, view, latest }: Readonly<{ product: string; view: Snapshot; latest: number }>) {
  return (
    <React.Fragment key={view.version}>
      <PublishedSheet view={view} />
      <KitPreview path={versionPreviewPath(product, view.version)}>
        {view.version === latest && (
          <UnitCost itemId={product} per="kit" bundle={Boolean(view.sheet.bundleLines?.length)} />
        )}
      </KitPreview>
    </React.Fragment>
  );
}

/**
 * A composição em edição e, depois de salvo o rascunho, o calculado do produto e o custo do produto (composição, 4.8).
 */
function Editing({ state, all, onCatalog, sheet, bundle }: SheetProps & { sheet: EditableSheet }) {
  const canPublish = usePermission("engineering.publish");
  const { product, draft } = state;
  return (
    <>
      {draft && <DraftNotice savedAt={draft.savedAt} filled={filledProduct(draft.saved, all)} />}
      <SheetEditor
        sheet={sheet}
        all={all}
        canPublish={canPublish}
        change={state.setSheet}
        submit={state.submit}
        cancel={() => state.setSheet(null)}
        onCatalog={onCatalog}
        saved={state.saved}
        bundle={bundle}
      />
      {draft && (
        <KitPreview path={draftPreviewPath(product, draft.id)} revision={draft.revision}>
          <UnitCost itemId={product} draft={draft.id} revision={draft.revision} per="kit" bundle={bundle} />
        </KitPreview>
      )}
    </>
  );
}

function ProductSheet({ state, all, run, onCatalog, bundle }: SheetProps & Readonly<{ run: Run }>) {
  const canEdit = usePermission("engineering.edit");
  const [conversion, setConversion] = useState<"open" | "done" | null>(null);
  const { sheet, view, versions } = state;
  if (conversion === "open") {
    const done = () => {
      setConversion("done");
      state.choose(state.product);
    };
    return (
      <ConversionPanel
        product={state.product}
        all={all}
        run={run}
        close={() => setConversion(null)}
        done={done}
        onCatalog={onCatalog}
      />
    );
  }
  return (
    <>
      <div className="row">
        {versions?.map((v) => (
          <button key={v} aria-pressed={!sheet && view?.version === v} onClick={() => state.consult(v)}>
            Consultar V{v}
          </button>
        ))}
      </div>
      <RemovalOutcome outcome={state.removed} />
      {!sheet && state.saved.text && <StatusLine refusal={state.saved.refusal}>{state.saved.text}</StatusLine>}
      {view && !sheet && <PublishedKit product={state.product} view={view} latest={Math.max(...(versions ?? []))} />}
      {canEdit && <StartEditing state={state} convert={() => setConversion("open")} />}
      {conversion === "done" && (
        <StatusLine>Rascunhos criados: publique a ficha de cada peça e depois a do produto.</StatusLine>
      )}
      {canEdit && sheet && <Editing state={state} all={all} onCatalog={onCatalog} sheet={sheet} bundle={bundle} />}
    </>
  );
}

/** Consulta das versões publicadas e edição do rascunho da ficha do produto. */
export function SheetPage({ all, initialProduct, catalog, run, onCatalog, bundle = false }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const state = useProductSheet(initialProduct, run, bundle);
  const kind = bundle ? "bundle" : "product";
  const products = itemsOf(all, kind);
  // O produto excluído em "Cadastros" com a ficha dele aberta leva a ficha junto.
  const open = products.some((i) => i.id === state.product);
  return (
    <section>
      <h2>{bundle ? "Ficha do kit e roteiro" : "Ficha do produto e roteiro"}</h2>
      <p>
        {bundle
          ? "Selecione um kit para consultar seus produtos, materiais e etapas."
          : "Selecione um produto para consultar suas peças, materiais e etapas de fabricação."}
      </p>
      <div className="sheet-toolbar">
        <label>
          {bundle ? "Kit" : "Produto pai"}{" "}
          <select value={state.product} onChange={(e) => state.choose(e.target.value)}>
            <option value="">Selecione</option>
            {activeOptions(products)}
          </select>
        </label>
        {canEdit && <button onClick={() => onCatalog(kind)}>Novo</button>}
      </div>
      {catalog}
      {open && (
        <ProductSheet key={state.product} state={state} all={all} run={run} onCatalog={onCatalog} bundle={bundle} />
      )}
    </section>
  );
}
