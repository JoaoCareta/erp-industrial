import React from "react";
import { UnitCost } from "@erp/costs";
import { usePermission } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import type { Item } from "../domain/catalog";
import type { Filled } from "../domain/filled";
import { DiscardDraft } from "./DiscardDraft";
import { DraftNotice } from "./DraftNotice";
import { RemoveVersion } from "./RemoveVersion";
import { SheetChoice } from "./SheetChoice";
import { SheetForm } from "./SheetForm";
import { SheetHeading } from "./SheetHeading";
import { SheetOutcome } from "./SheetOutcome";
import { SHEET_READ_ERROR, type ItemSheet } from "./useItemSheet";
import { useRequestedSheet } from "./useRequestedSheet";

type Props<E, S, V extends { version: number; sheet: S }> = {
  label: string;
  /** O botão que cadastra outro: "Nova peça". */
  create: string;
  onNew: () => void;
  /** O nome do cadastro como foi congelado na versão em consulta. */
  name: string;
  owners: Item[];
  /** O cadastro pedido pelo endereço, que abre com a ficha dele. */
  requested: string;
  per: React.ComponentProps<typeof UnitCost>["per"];
  state: ItemSheet<E, S, V>;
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
  "name" | "per" | "state" | "published" | "filled" | "fields" | "removal"
>;

/** Os botões de começar: editar a composição ou retomar o rascunho, e excluí-lo. */
function StartEditing<E, S, V extends { version: number; sheet: S }>({
  state,
}: Readonly<Pick<Body<E, S, V>, "state">>) {
  const canEdit = usePermission("engineering.edit");
  if (!canEdit || !state.canStartEditing) return null;
  return (
    <div className="row">
      <button type="button" onClick={state.edit}>
        {state.editLabel}
      </button>
      {state.resumable && <DiscardDraft discard={state.discard} />}
    </div>
  );
}

/**
 * Fora da edição: a confirmação da publicação e a versão consultada, com o editar no alto e o excluir no fim; a mais recente
 * mostra o custo.
 */
function ItemPublished<E, S, V extends { version: number; sheet: S }>(props: Readonly<Body<E, S, V>>) {
  const { name, per, state, published, removal } = props;
  const { item, sheet, view } = state;
  if (sheet) return null;
  const latest = view?.version === state.latest;
  return (
    <>
      <SheetOutcome outcome={state.saved} />
      {view ? (
        <React.Fragment key={view.version}>
          <SheetHeading name={name} version={view.version} item={latest ? item : undefined} per={per ?? "unidade"}>
            <StartEditing state={state} />
          </SheetHeading>
          {published}
          {latest && <UnitCost itemId={item} per={per} />}
          <RemoveVersion name={name} version={view.version} remove={() => state.remove(view.version)}>
            {removal(view.version)}
          </RemoveVersion>
        </React.Fragment>
      ) : (
        <StartEditing state={state} />
      )}
    </>
  );
}

/** Versões, consulta, custo calculado e edição da ficha do cadastro escolhido. */
function ItemSheetBody<E, S, V extends { version: number; sheet: S }>(props: Readonly<Body<E, S, V>>) {
  const { per, state, filled, fields } = props;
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
      {state.failed && <ReadError retry={() => state.choose(state.item)} message={SHEET_READ_ERROR} />}
      <SheetOutcome outcome={state.removed} />
      <ItemPublished {...props} />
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

/** Ficha de um produto intermediário ou de uma peça: a escolha do cadastro e a ficha escolhida. */
export function ItemSheetPage<E, S, V extends { version: number; sheet: S }>(props: Readonly<Props<E, S, V>>) {
  const { label, create, onNew, owners, requested, state } = props;
  const section = useRequestedSheet(requested, owners, state);
  return (
    <section ref={section}>
      <SheetChoice
        label={label}
        create={create}
        onNew={onNew}
        items={owners}
        value={state.item}
        choose={state.choose}
      />
      {owners.some((i) => i.id === state.item) && <ItemSheetBody {...props} />}
    </section>
  );
}
