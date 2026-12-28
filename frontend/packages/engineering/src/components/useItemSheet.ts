import { useContext, useState } from "react";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { itemSheetApi, removeVersion, type DraftRef, type SheetOwner } from "../api";
import type { RouteSector } from "../domain/sheet";
import { hasUntypedNumber } from "../domain/typedRoute";
import { SectorSteps } from "./SectorSteps";
import { DRAFT_SAVED, NO_OUTCOME, refusedNear, sheetPublished, versionRemoved, type Outcome, type Run } from "./useRun";

/**
 * Como a ficha de um tipo de cadastro vai e volta do editor ([E]): o publicado ([S]) vira editor, a primeira ficha começa
 * em branco e o editor vira o pedido do contrato. A etapa sem setor gravado pega o setor da fábrica ([RouteSector]) pelo nome.
 */
export type SheetModel<E, S> = {
  owner: SheetOwner;
  edit: (sheet: S, sectors: RouteSector[]) => E;
  first: () => E;
  request: (editor: E) => unknown;
};

/**
 * [rounded]: o gravado tinha mais de duas casas e abriu arredondado; publicar grava antes o arredondado (ADR 0016). [savedAt]:
 * quando foi gravado o que veio do servidor; salvo nesta tela, sem data, para o aviso de rascunho sair.
 */
type Draft<E> = DraftRef & { saved: E; baseVersion?: number; rounded?: boolean; savedAt?: string | null };

/**
 * Estado da ficha de um produto intermediário ou de uma peça, como o da ficha do produto: versões publicadas, versão em consulta ([V])
 * e rascunho em edição. O rascunho gravado no servidor volta ao escolher o cadastro e só é retomado sobre a versão que o
 * originou, ou excluído. [initial]: o cadastro recém-criado, que abre com a primeira ficha em branco.
 */
export function useItemSheet<E, S, V extends { version: number; sheet: S }>(
  run: Run,
  model: SheetModel<E, S>,
  initial = "",
) {
  const api = useApi();
  const sheets = itemSheetApi(api, model.owner);
  const canEdit = usePermission("engineering.edit");
  const sectors = useContext(SectorSteps);
  const [item, setItem] = useState(initial);
  const [sheet, setSheet] = useState<E | null>(() => (initial ? model.first() : null));
  const [draft, setDraft] = useState<Draft<E> | null>(null);
  const [versions, setVersions] = useState<number[] | null>(() => (initial ? [] : null));
  const [view, setView] = useState<V | null>(null);
  // A confirmação do último envio; some quando a ficha muda, para falar sempre do que está na tela.
  const [saved, setSaved] = useState<Outcome>(NO_OUTCOME);
  const [removed, setRemoved] = useState<Outcome>(NO_OUTCOME);
  const change = (next: E | null) => {
    setSaved(NO_OUTCOME);
    setRemoved(NO_OUTCOME);
    setSheet(next);
  };
  const resumable = draft && draft.baseVersion === view?.version ? draft : null;
  const latest = versions?.length ? Math.max(...versions) : undefined;

  const showLatest = async (id: string) => {
    const list = await sheets.versions(id);
    setVersions(list);
    if (list.length) setView(await sheets.version<V>(id, Math.max(...list)));
    return list;
  };
  /** Rascunho em aberto do servidor; quem não edita fichas não o consulta. */
  const loadDraft = async (id: string, base?: number) => {
    const read = canEdit ? await sheets.openDraft<S>(id) : null;
    const loaded = read?.draft
      ? {
          ...read.draft,
          saved: model.edit(read.draft.sheet, sectors),
          baseVersion: base,
          rounded: hasUntypedNumber(read.draft.sheet),
          savedAt: read.savedAt,
        }
      : null;
    setDraft(loaded);
    return loaded;
  };
  /** A ficha do zero: a última versão e o rascunho sobre ela, ou a primeira ficha em branco. */
  const open = async (id: string) => {
    change(null);
    setDraft(null);
    setView(null);
    setVersions(null);
    if (!id) return;
    const list = await showLatest(id);
    const loaded = await loadDraft(id, list.length ? Math.max(...list) : undefined);
    if (!list.length) setSheet(loaded?.saved ?? model.first());
  };
  const choose = (id: string) => {
    setItem(id);
    void run(() => open(id));
  };
  const remove = (version: number) =>
    void run(
      refusedNear(setRemoved, async () => {
        await removeVersion(api, model.owner, item, version);
        await open(item);
        setRemoved({ text: versionRemoved(version) });
      }),
    );
  const discard = () =>
    void run(async () => {
      if (!resumable) return;
      await sheets.removeDraft(item, resumable);
      await loadDraft(item, resumable.baseVersion);
    });
  const submit = (publish: boolean) =>
    void run(
      refusedNear(setSaved, async () => {
        if (!sheet) return;
        const clean = draft?.saved === sheet && !draft.rounded ? draft : null;
        const next = clean ?? (await sheets.saveDraft(item, draft, model.request(sheet)));
        // Sem mudança nada foi gravado de novo: o rascunho continua o de antes, com a data dele.
        if (!clean) setDraft({ id: next.id, revision: next.revision, saved: sheet, baseVersion: view?.version });
        if (!publish) return setSaved({ text: DRAFT_SAVED });
        const version = await sheets.publishDraft(item, next);
        setDraft(null);
        setSheet(null);
        setSaved({ text: sheetPublished(version) });
        await showLatest(item);
      }),
    );
  const consult = (version: number) =>
    run(async () => {
      setView(await sheets.version<V>(item, version));
      change(null);
    });
  const edit = () => {
    setDraft(resumable);
    change(resumable?.saved ?? (view ? model.edit(view.sheet, sectors) : model.first()));
  };
  let editLabel = "Criar composição";
  if (resumable) editLabel = "Retomar rascunho";
  else if (view) editLabel = "Editar composição";
  return {
    item,
    sheet,
    draft,
    versions,
    view,
    latest,
    saved,
    removed,
    setSheet: change,
    choose,
    submit,
    consult,
    edit,
    remove,
    resumable: Boolean(resumable),
    discard,
    editLabel,
    canStartEditing: !sheet && (!!view || versions?.length === 0),
  };
}

export type ItemSheet<E, S, V extends { version: number; sheet: S }> = ReturnType<typeof useItemSheet<E, S, V>>;
