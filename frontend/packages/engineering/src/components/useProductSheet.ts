import { useContext, useState } from "react";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import {
  openDraft,
  productVersion,
  productVersions,
  publishDraft,
  removeDraft,
  removeVersion,
  saveDraft,
  type DraftRef,
} from "../api";
import { editPublishedSheet, firstSheet, requireSectors, type EditableSheet, type Snapshot } from "../domain/sheet";
import { hasUntypedNumber } from "../domain/typedRoute";
import { SectorSteps } from "./SectorSteps";
import { DRAFT_SAVED, NO_OUTCOME, refusedNear, sheetPublished, versionRemoved, type Outcome, type Run } from "./useRun";

/**
 * [rounded]: o gravado tinha mais de duas casas e abriu arredondado; publicar grava antes o arredondado (ADR 0016). [savedAt]:
 * quando foi gravado o que veio do servidor; salvo nesta tela, sem data, para o aviso de rascunho sair.
 */
type Draft = DraftRef & {
  saved: EditableSheet;
  baseVersion?: number;
  rounded?: boolean;
  savedAt?: string | null;
};

/**
 * Estado da ficha de um produto: versões publicadas, versão em consulta e rascunho em edição.
 * O rascunho salvo só é retomado sobre a mesma versão publicada que o originou. O rascunho gravado no servidor
 * volta ao escolher o produto, sobre a versão mais recente, e pode ser excluído.
 */
export function useProductSheet(initialProduct: string, run: Run, bundle = false) {
  const api = useApi();
  const canEdit = usePermission("engineering.edit");
  const sectors = useContext(SectorSteps);
  const [product, setProduct] = useState(initialProduct);
  const [sheet, setSheet] = useState<EditableSheet | null>(() => (initialProduct ? firstSheet(bundle) : null));
  const [draft, setDraft] = useState<Draft | null>(null);
  const [versions, setVersions] = useState<number[] | null>(initialProduct ? [] : null);
  const [view, setView] = useState<Snapshot | null>(null);
  // A confirmação do último envio; some quando a ficha muda, para falar sempre do que está na tela.
  const [saved, setSaved] = useState<Outcome>(NO_OUTCOME);
  const [removed, setRemoved] = useState<Outcome>(NO_OUTCOME);
  const change = (next: EditableSheet | null) => {
    setSaved(NO_OUTCOME);
    setRemoved(NO_OUTCOME);
    setSheet(next);
  };
  const resumable = draft && draft.baseVersion === view?.version ? draft : null;

  const showLatest = async (id: string) => {
    const list = await productVersions(api, id);
    setVersions(list);
    if (list.length) setView(await productVersion(api, id, Math.max(...list)));
    return list;
  };
  const persist = async (editor: EditableSheet): Promise<DraftRef> => {
    if (draft?.saved === editor && !draft.rounded) return draft;
    const next = await saveDraft(api, product, draft, editor);
    setDraft({ ...next, saved: editor, baseVersion: view?.version });
    return next;
  };
  /** Rascunho em aberto do servidor, retomável sobre [base]; quem não edita fichas não o consulta. */
  const loadDraft = async (id: string, base?: number) => {
    const read = canEdit ? await openDraft(api, id) : null;
    const loaded = read?.draft
      ? {
          id: read.draft.id,
          revision: read.draft.revision,
          saved: editPublishedSheet(read.draft.sheet, sectors),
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
    if (!list.length) setSheet(loaded?.saved ?? firstSheet(bundle));
  };
  const choose = (id: string) => {
    setProduct(id);
    void run(() => open(id));
  };
  const remove = (version: number) =>
    void run(
      refusedNear(setRemoved, async () => {
        await removeVersion(api, "products", product, version);
        await open(product);
        setRemoved({ text: versionRemoved(version) });
      }),
    );
  const discard = () =>
    void run(async () => {
      if (!resumable) return;
      await removeDraft(api, product, resumable);
      await loadDraft(product, resumable.baseVersion);
    });
  const submit = (publish: boolean) =>
    void run(
      refusedNear(setSaved, async () => {
        if (!sheet) return;
        if (publish) requireSectors(sheet);
        const next = await persist(sheet);
        if (!publish) return setSaved({ text: DRAFT_SAVED });
        const version = await publishDraft(api, product, next);
        setDraft(null);
        setSheet(null);
        setSaved({ text: sheetPublished(version) });
        await showLatest(product);
      }),
    );
  const consult = (version: number) =>
    run(async () => {
      setView(await productVersion(api, product, version));
      change(null);
    });
  const edit = () => {
    setDraft(resumable);
    change(resumable?.saved ?? (view ? editPublishedSheet(view.sheet, sectors) : firstSheet(bundle)));
  };
  let editLabel = "Criar composição";
  if (resumable) editLabel = "Retomar rascunho";
  else if (view) editLabel = "Editar composição";
  const canStartEditing = !sheet && (!!view || versions?.length === 0);
  return {
    product,
    draft,
    sheet,
    versions,
    view,
    saved,
    removed,
    setSheet: change,
    choose,
    submit,
    consult,
    edit,
    editLabel,
    canStartEditing,
    resumable: Boolean(resumable),
    discard,
    remove,
  };
}
