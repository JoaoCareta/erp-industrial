import { useContext, useState } from "react";
import type { ApiClient } from "@erp/shared/api/http";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { itemSheetApi, productReads, removeVersion, type DraftRef, type SheetOwner } from "../api";
import { currentProduct } from "../domain/legacyCut";
import {
  editPublishedSheet,
  firstSheet,
  requireSectors,
  toSheet,
  type EditableSheet,
  type PublishedSheet,
  type RouteSector,
  type Snapshot,
} from "../domain/sheet";
import { hasUntypedNumber } from "../domain/typedRoute";
import { SectorSteps } from "./SectorSteps";
import { DRAFT_SAVED, NO_OUTCOME, refusedNear, sheetPublished, versionRemoved, type Outcome, type Run } from "./useRun";

/**
 * Como a ficha de um tipo de cadastro vai e volta do editor ([E]): o publicado ([S]) vira editor, a primeira ficha
 * começa em branco e o editor vira o pedido do contrato. A etapa sem setor gravado pega o setor da fábrica
 * ([RouteSector]) pelo nome.
 */
export type SheetModel<E, S, V> = {
  owner: SheetOwner;
  edit: (sheet: S, sectors: RouteSector[]) => E;
  first: () => E;
  request: (editor: E) => unknown;
  version: (api: ApiClient, id: string, version: number) => Promise<V>;
  openDraft: (
    api: ApiClient,
    id: string,
  ) => Promise<{ draft: (DraftRef & { sheet: S }) | null; savedAt: string | null }>;
  /** Recusa a ficha que ainda não pode ser publicada. */
  publishable?: (editor: E) => void;
};

/** A ficha do produto ou do kit ([bundle]). A versão antiga chega com o corte a laser pelos campos do cliente. */
export const productModel = (bundle: boolean): SheetModel<EditableSheet, PublishedSheet, Snapshot> => ({
  owner: "products",
  edit: editPublishedSheet,
  first: () => firstSheet(bundle),
  request: toSheet,
  openDraft: productReads.openDraft,
  version: async (api, id, version) => currentProduct(await productReads.version(api, id, version)),
  publishable: requireSectors,
});

/**
 * [rounded]: o gravado tinha mais de duas casas e abriu arredondado; publicar grava antes o arredondado (ADR 0016).
 * [savedAt]: quando foi gravado o que veio do servidor; salvo nesta tela, sem data, para o aviso de rascunho sair.
 */
type Draft<E> = DraftRef & { saved: E; baseVersion?: number; rounded?: boolean; savedAt?: string | null };

/** O aviso da ficha que não abriu inteira; ao lado dele, a nova tentativa. */
export const SHEET_READ_ERROR = "Não foi possível abrir a ficha.";

/** O que o servidor tem da ficha, já no formato da tela: a versão publicada e o rascunho em aberto. */
function sheetReader<E, S, V>(api: ApiClient, model: SheetModel<E, S, V>, sectors: RouteSector[]) {
  return {
    version: (id: string, version: number) => model.version(api, id, version),
    /** As versões publicadas, o número da mais recente e a ficha dela. */
    latest: async (id: string) => {
      const list = await itemSheetApi(api, model.owner).versions(id);
      const last = list.length ? Math.max(...list) : undefined;
      return { list, last, view: last === undefined ? null : await model.version(api, id, last) };
    },
    /** [base]: a versão publicada sobre a qual o rascunho pode ser retomado. */
    draft: async (id: string, base?: number): Promise<Draft<E> | null> => {
      const read = await model.openDraft(api, id);
      if (!read.draft) return null;
      return {
        ...read.draft,
        saved: model.edit(read.draft.sheet, sectors),
        baseVersion: base,
        rounded: hasUntypedNumber(read.draft.sheet),
        savedAt: read.savedAt,
      };
    },
  };
}

/**
 * Estado da ficha de um produto, de um produto intermediário ou de uma peça: versões publicadas, versão em consulta
 * ([V]) e rascunho em edição. O rascunho gravado no servidor volta ao escolher o cadastro, sobre a versão mais recente,
 * e só é retomado sobre a versão que o originou, ou excluído. [initial]: o cadastro recém-criado, que abre com a
 * primeira ficha em branco.
 */
export function useItemSheet<E, S, V extends { version: number; sheet: S }>(
  run: Run,
  model: SheetModel<E, S, V>,
  initial = "",
) {
  const api = useApi();
  const sheets = itemSheetApi(api, model.owner);
  const canEdit = usePermission("engineering.edit");
  const sectors = useContext(SectorSteps);
  const reader = sheetReader(api, model, sectors);
  const [item, setItem] = useState(initial);
  const [sheet, setSheet] = useState<E | null>(() => (initial ? model.first() : null));
  const [draft, setDraft] = useState<Draft<E> | null>(null);
  const [versions, setVersions] = useState<number[] | null>(() => (initial ? [] : null));
  const [view, setView] = useState<V | null>(null);
  const [failed, setFailed] = useState(false);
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

  /** Quem não edita fichas não consulta o rascunho. */
  const loadDraft = async (id: string, base?: number) => {
    const loaded = canEdit ? await reader.draft(id, base) : null;
    setDraft(loaded);
    return loaded;
  };
  /**
   * A ficha do zero: a última versão e o rascunho sobre ela, ou a primeira ficha em branco. Só aparece inteira: sem uma das
   * leituras, a tela diz que não abriu, e ninguém edita sem saber do rascunho que existe.
   */
  const open = async (id: string) => {
    change(null);
    setDraft(null);
    setView(null);
    setVersions(null);
    setFailed(false);
    if (!id) return;
    try {
      const found = await reader.latest(id);
      const loaded = await loadDraft(id, found.last);
      setVersions(found.list);
      setView(found.view);
      if (!found.view) setSheet(loaded?.saved ?? model.first());
    } catch {
      setFailed(true);
    }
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
        if (publish) model.publishable?.(sheet);
        const clean = draft?.saved === sheet && !draft.rounded ? draft : null;
        const next = clean ?? (await sheets.saveDraft(item, draft, model.request(sheet)));
        // Sem mudança nada foi gravado de novo: o rascunho continua o de antes, com a data dele.
        if (!clean) setDraft({ id: next.id, revision: next.revision, saved: sheet, baseVersion: view?.version });
        if (!publish) return setSaved({ text: DRAFT_SAVED });
        const version = await sheets.publishDraft(item, next);
        setDraft(null);
        setSheet(null);
        setSaved({ text: sheetPublished(version) });
        const found = await reader.latest(item);
        setVersions(found.list);
        setView(found.view);
      }),
    );
  const consult = (version: number) =>
    run(async () => {
      setView(await reader.version(item, version));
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
    failed,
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
