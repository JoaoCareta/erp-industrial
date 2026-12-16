import React from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { Item } from "../domain/catalog";
import type { Filled } from "../domain/filled";
import { DraftNotice } from "./DraftNotice";
import { RemovalOutcome } from "./RemovalOutcome";
import { RemoveVersion } from "./RemoveVersion";
import { SheetForm } from "./SheetForm";
import type { ItemSheet } from "./useItemSheet";

type Props<E, S, V extends { version: number; sheet: S }> = {
  title: string;
  intro: string;
  label: string;
  owners: Item[];
  per: React.ComponentProps<typeof UnitCost>["per"];
  state: ItemSheet<E, S, V>;
  catalog: React.ReactNode;
  /** O que acontece com quem já usa a versão [version] que sai. */
  removal: (version: number) => string;
  /** A versão consultada ([ItemSheet.view]), mostrada enquanto nenhuma ficha está em edição. */
  published: React.ReactNode;
  /** O que uma ficha tem preenchido, para o aviso do rascunho salvo. */
  filled: (sheet: E) => Filled;
  /** Os campos da ficha em edição ([ItemSheet.sheet]). */
  fields: React.ReactNode;
};
type Body<E, S, V extends { version: number; sheet: S }> = Pick<
  Props<E, S, V>,
  "owners" | "per" | "state" | "published" | "filled" | "fields" | "removal"
>;

/** Fora da edição: a confirmação da publicação e a versão consultada; a mais recente mostra o custo. */
function ItemPublished<E, S, V extends { version: number; sheet: S }>(
  props: Readonly<Pick<Body<E, S, V>, "per" | "state" | "published">>,
) {
  const { per, state, published } = props;
  const { item, sheet, view } = state;
  if (sheet) return null;
  return (
    <>
      {state.saved.text && <StatusLine refusal={state.saved.refusal}>{state.saved.text}</StatusLine>}
      {view && (
        <React.Fragment key={view.version}>
          {published}
          {view.version === state.latest && <UnitCost itemId={item} per={per} />}
        </React.Fragment>
      )}
    </>
  );
}

/** Os botões da versão em consulta: editar ou retomar o rascunho e excluir a versão. */
function ItemActions<E, S, V extends { version: number; sheet: S }>(
  props: Readonly<Pick<Body<E, S, V>, "owners" | "state" | "removal">>,
) {
  const { owners, state, removal } = props;
  const { view } = state;
  const owner = owners.find((i) => i.id === state.item);
  if (!state.canStartEditing) return null;
  return (
    <div className="row">
      <button type="button" onClick={state.edit}>
        {state.editLabel}
      </button>
      {owner && view && (
        <RemoveVersion name={owner.value.name} version={view.version} remove={() => state.remove(view.version)}>
          {removal(view.version)}
        </RemoveVersion>
      )}
    </div>
  );
}

/** Versões, consulta, custo calculado e edição da ficha do cadastro escolhido. */
function ItemSheetBody<E, S, V extends { version: number; sheet: S }>(props: Readonly<Body<E, S, V>>) {
  const { per, state, published, filled, fields } = props;
  const canEdit = usePermission("engineering.edit");
  const canPublish = usePermission("engineering.publish");
  const { item, sheet, view, draft } = state;
  return (
    <>
      <div className="row">
        {state.versions?.map((v) => (
          <button key={v} aria-pressed={!sheet && view?.version === v} onClick={() => void state.consult(v)}>
            Consultar V{v}
          </button>
        ))}
      </div>
      <RemovalOutcome outcome={state.removed} />
      <ItemPublished per={per} state={state} published={published} />
      {canEdit && <ItemActions {...props} />}
      {canEdit && sheet && draft && <DraftNotice savedAt={draft.savedAt} filled={filled(draft.saved)} />}
      {canEdit && sheet && (
        <SheetForm
          canPublish={canPublish}
          submit={state.submit}
          cancel={() => state.setSheet(null)}
          saved={state.saved}
        >
          {fields}
        </SheetForm>
      )}
      {canEdit && sheet && draft && <UnitCost itemId={item} draft={draft.id} revision={draft.revision} per={per} />}
    </>
  );
}

/** Ficha de um subproduto ou de uma peça: a escolha do cadastro, o painel de cadastros e a ficha escolhida. */
export function ItemSheetPage<E, S, V extends { version: number; sheet: S }>(props: Readonly<Props<E, S, V>>) {
  const { title, intro, label, owners, catalog, state } = props;
  return (
    <section>
      <h2>{title}</h2>
      <p>{intro}</p>
      <div className="sheet-toolbar">
        <label>
          {label}{" "}
          <select value={state.item} onChange={(e) => state.choose(e.target.value)}>
            <option value="">Selecione</option>
            {owners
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
      {owners.some((i) => i.id === state.item) && <ItemSheetBody {...props} />}
    </section>
  );
}
