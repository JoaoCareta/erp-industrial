import React from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import type { Item } from "../domain/catalog";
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
  /** A versão consultada ([ItemSheet.view]), mostrada enquanto nenhuma ficha está em edição. */
  published: React.ReactNode;
  /** Os campos da ficha em edição ([ItemSheet.sheet]). */
  fields: React.ReactNode;
};
type Body<E, S, V extends { version: number; sheet: S }> = Pick<
  Props<E, S, V>,
  "per" | "state" | "published" | "fields"
>;

/** Versões, consulta, custo calculado e edição da ficha do cadastro escolhido; a versão mais recente mostra o custo. */
function ItemSheetBody<E, S, V extends { version: number; sheet: S }>(props: Readonly<Body<E, S, V>>) {
  const { per, state, published, fields } = props;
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
      {view && !sheet && (
        <React.Fragment key={view.version}>
          {published}
          {view.version === state.latest && <UnitCost itemId={item} per={per} />}
        </React.Fragment>
      )}
      {canEdit && state.canStartEditing && (
        <button type="button" onClick={state.edit}>
          {state.editLabel}
        </button>
      )}
      {canEdit && sheet && (
        <SheetForm canPublish={canPublish} submit={state.submit} cancel={() => state.setSheet(null)}>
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
      {state.item && <ItemSheetBody {...props} />}
    </section>
  );
}
