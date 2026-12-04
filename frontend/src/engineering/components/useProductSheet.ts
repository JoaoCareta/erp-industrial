import { useState } from "react";
import { useApi } from "../../shared/session/PlantSession";
import { productVersion, productVersions, publishDraft, saveDraft, type DraftRef } from "../api";
import { editPublishedSheet, firstSheet, type EditableSheet, type Snapshot } from "../domain/sheet";
import type { Run } from "./useRun";

type Draft = DraftRef & { saved: EditableSheet; baseVersion?: number };

/**
 * Estado da ficha de um produto: versões publicadas, versão em consulta e rascunho em edição.
 * O rascunho salvo só é retomado sobre a mesma versão publicada que o originou.
 */
export function useProductSheet(initialProduct: string, run: Run) {
  const api = useApi();
  const [product, setProduct] = useState(initialProduct);
  const [sheet, setSheet] = useState<EditableSheet | null>(() => (initialProduct ? firstSheet() : null));
  const [draft, setDraft] = useState<Draft | null>(null);
  const [versions, setVersions] = useState<number[] | null>(initialProduct ? [] : null);
  const [view, setView] = useState<Snapshot | null>(null);
  const resumable = draft && draft.baseVersion === view?.version ? draft : null;

  const showLatest = async (id: string) => {
    const list = await productVersions(api, id);
    setVersions(list);
    if (list.length) setView(await productVersion(api, id, Math.max(...list)));
    return list;
  };
  const persist = async (editor: EditableSheet): Promise<DraftRef> => {
    if (draft?.saved === editor) return draft;
    const next = await saveDraft(api, product, draft, editor);
    setDraft({ ...next, saved: editor, baseVersion: view?.version });
    return next;
  };
  const choose = (id: string) => {
    setProduct(id);
    setSheet(null);
    setDraft(null);
    setView(null);
    setVersions(null);
    if (id)
      void run(async () => {
        if (!(await showLatest(id)).length) setSheet(firstSheet());
      });
  };
  const submit = (publish: boolean) =>
    void run(async () => {
      if (!sheet) return;
      const next = await persist(sheet);
      if (!publish) return;
      await publishDraft(api, product, next);
      setDraft(null);
      setSheet(null);
      await showLatest(product);
    });
  const consult = (version: number) =>
    run(async () => {
      setView(await productVersion(api, product, version));
      setSheet(null);
    });
  const edit = () => {
    setDraft(resumable);
    setSheet(resumable?.saved ?? (view ? editPublishedSheet(view.sheet) : firstSheet()));
  };
  let editLabel = "Criar composição";
  if (resumable) editLabel = "Retomar rascunho";
  else if (view) editLabel = "Editar composição";
  const canStartEditing = !sheet && (!!view || versions?.length === 0);
  return { product, sheet, versions, view, setSheet, choose, submit, consult, edit, editLabel, canStartEditing };
}
