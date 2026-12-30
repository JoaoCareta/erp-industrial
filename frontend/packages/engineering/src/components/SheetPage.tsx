import React, { useState } from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { formLabels, itemsOf, type Catalog, type FormKind } from "../domain/catalog";
import { filledProduct } from "../domain/filled";
import type { EditableSheet, PublishedSheet as SheetBody, Snapshot } from "../domain/sheet";
import { draftPreviewPath, versionPreviewPath } from "../api";
import { ConversionPanel } from "./ConversionPanel";
import { DiscardDraft } from "./DiscardDraft";
import { DraftNotice } from "./DraftNotice";
import { KitPreview } from "./KitPreview";
import { PublishedSheet } from "./PublishedSheet";
import { RemoveVersion } from "./RemoveVersion";
import { SheetChoice } from "./SheetChoice";
import { SheetEditor } from "./SheetEditor";
import { SheetHeading } from "./SheetHeading";
import { SheetOutcome } from "./SheetOutcome";
import { productModel, SHEET_READ_ERROR, useItemSheet, type ItemSheet } from "./useItemSheet";
import { useRequestedSheet } from "./useRequestedSheet";
import type { Run } from "./useRun";

type Props = {
  all: Catalog;
  /** O produto recém-cadastrado, que abre com a primeira ficha em branco. */
  initial: string;
  /** O produto pedido pelo endereço, que abre com a ficha dele. */
  requested: string;
  run: Run;
  /** Cadastrar de dentro da composição, sem sair dela. */
  onCatalog: (kind: FormKind) => void;
  /** Cadastrar o próximo produto ou kit desta tela. */
  onNew: (kind: FormKind) => void;
  /** A ficha do kit de produtos (ADR 0028): só os kits na escolha, e só produtos que não são kit na ficha do produto. */
  bundle?: boolean;
};

type State = ItemSheet<EditableSheet, SheetBody, Snapshot>;
type SheetProps = Readonly<Pick<Props, "all" | "onCatalog" | "bundle"> & { state: State }>;

/** A última versão em consulta, ainda no formato antigo: alguma peça com roteiro na linha. */
const convertible = ({ view, versions, resumable }: State) =>
  !resumable &&
  view?.version === Math.max(...(versions ?? [])) &&
  view.sheet.pieces.some((piece) => !!piece.steps?.length);

/** Os botões de começar: editar ou retomar o rascunho, excluí-lo e converter o formato antigo. */
function StartEditing({ state, convert }: Readonly<{ state: State; convert: () => void }>) {
  const canEdit = usePermission("engineering.edit");
  if (!canEdit || !state.canStartEditing) return null;
  return (
    <div className="row">
      <button type="button" onClick={state.edit}>
        {state.editLabel}
      </button>
      {convertible(state) && (
        <button type="button" onClick={convert}>
          Converter para fichas de peça
        </button>
      )}
      {state.resumable && <DiscardDraft discard={state.discard} />}
    </div>
  );
}

/**
 * A versão consultada: o cabeçalho com o custo e os botões de editar, a composição e o calculado do produto que vem das
 * fichas das peças congeladas nela; a mais recente mostra também o custo do produto, como a peça e o produto intermediário publicados. A
 * exclusão da versão fica no fim, longe do editar.
 */
function PublishedKit({ state, view, convert }: Readonly<{ state: State; view: Snapshot; convert: () => void }>) {
  const { item: product, versions } = state;
  const latest = view.version === Math.max(...(versions ?? []));
  const { name } = view.product.value;
  return (
    <React.Fragment key={view.version}>
      <SheetHeading name={name} version={view.version} item={latest ? product : undefined} per="unidade">
        <StartEditing state={state} convert={convert} />
      </SheetHeading>
      <PublishedSheet view={view} />
      <KitPreview path={versionPreviewPath(product, view.version)} bundle={Boolean(view.sheet.bundleLines?.length)}>
        {latest && <UnitCost itemId={product} per="kit" bundle={Boolean(view.sheet.bundleLines?.length)} />}
      </KitPreview>
      <RemoveVersion name={name} version={view.version} remove={() => state.remove(view.version)}>
        Ela sai da Engenharia, da Nova OS e de Custos, e não volta. As OS já criadas com a V{view.version} continuam
        abrindo normalmente.
      </RemoveVersion>
    </React.Fragment>
  );
}

/**
 * A composição em edição e, depois de salvo o rascunho, o calculado do produto e o custo do produto.
 */
function Editing({ state, all, onCatalog, sheet, bundle }: SheetProps & { sheet: EditableSheet }) {
  const canPublish = usePermission("engineering.publish");
  const { item: product, draft } = state;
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
        <KitPreview path={draftPreviewPath(product, draft.id)} bundle={bundle} revision={draft.revision}>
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
      state.choose(state.item);
    };
    return (
      <ConversionPanel
        product={state.item}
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
      {state.failed && <ReadError retry={() => state.choose(state.item)} message={SHEET_READ_ERROR} />}
      <SheetOutcome outcome={state.removed} />
      {!sheet && <SheetOutcome outcome={state.saved} />}
      <StatusLine>
        {conversion === "done" && "Rascunhos criados: publique a ficha de cada peça e depois a do produto."}
      </StatusLine>
      {view && !sheet ? (
        <PublishedKit state={state} view={view} convert={() => setConversion("open")} />
      ) : (
        <StartEditing state={state} convert={() => setConversion("open")} />
      )}
      {canEdit && sheet && <Editing state={state} all={all} onCatalog={onCatalog} sheet={sheet} bundle={bundle} />}
    </>
  );
}

/** Consulta das versões publicadas e edição do rascunho da ficha do produto ou do kit. */
export function SheetPage({ all, initial, requested, run, onCatalog, onNew, bundle = false }: Readonly<Props>) {
  const state = useItemSheet(run, productModel(bundle), initial);
  const kind = bundle ? "bundle" : "product";
  const products = itemsOf(all, kind);
  const section = useRequestedSheet(requested, products, state);
  // O produto excluído em "Cadastros" com a ficha dele aberta leva a ficha junto.
  const open = products.some((i) => i.id === state.item);
  return (
    <section ref={section}>
      <SheetChoice
        label={formLabels[kind]}
        create={bundle ? "Novo kit" : "Novo produto"}
        onNew={() => onNew(kind)}
        items={products}
        value={state.item}
        choose={state.choose}
      />
      {open && (
        <ProductSheet key={state.item} state={state} all={all} run={run} onCatalog={onCatalog} bundle={bundle} />
      )}
    </section>
  );
}
