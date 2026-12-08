import { useState } from "react";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import {
  openSubproductDraft,
  publishSubproductDraft,
  saveSubproductDraft,
  subproductVersion,
  subproductVersions,
  type DraftRef,
} from "../api";
import {
  editSubproduct,
  firstSubproduct,
  type EditableSubproduct,
  type SubproductSnapshot,
} from "../domain/subproduct";
import type { Run } from "./useRun";

type Draft = DraftRef & { saved: EditableSubproduct; baseVersion?: number };

/**
 * Estado da ficha de um subproduto, como o da ficha do produto: versões publicadas, versão em consulta e rascunho em
 * edição. O rascunho gravado no servidor volta ao escolher o subproduto e só é retomado sobre a versão que o originou.
 */
export function useSubproductSheet(run: Run) {
  const api = useApi();
  const canEdit = usePermission("engineering.edit");
  const [subproduct, setSubproduct] = useState("");
  const [sheet, setSheet] = useState<EditableSubproduct | null>(null);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [versions, setVersions] = useState<number[] | null>(null);
  const [view, setView] = useState<SubproductSnapshot | null>(null);
  const resumable = draft && draft.baseVersion === view?.version ? draft : null;
  const latest = versions?.length ? Math.max(...versions) : undefined;

  const showLatest = async (id: string) => {
    const list = await subproductVersions(api, id);
    setVersions(list);
    if (list.length) setView(await subproductVersion(api, id, Math.max(...list)));
    return list;
  };
  /** Rascunho em aberto do servidor; quem não edita fichas não o consulta. */
  const loadDraft = async (id: string, base?: number) => {
    const open = canEdit ? (await openSubproductDraft(api, id)).draft : null;
    const loaded = open ? { ...open, saved: editSubproduct(open.sheet), baseVersion: base } : null;
    setDraft(loaded);
    return loaded;
  };
  const choose = (id: string) => {
    setSubproduct(id);
    setSheet(null);
    setDraft(null);
    setView(null);
    setVersions(null);
    if (id)
      void run(async () => {
        const list = await showLatest(id);
        const loaded = await loadDraft(id, list.length ? Math.max(...list) : undefined);
        if (!list.length) setSheet(loaded?.saved ?? firstSubproduct());
      });
  };
  const submit = (publish: boolean) =>
    void run(async () => {
      if (!sheet) return;
      const next = draft?.saved === sheet ? draft : await saveSubproductDraft(api, subproduct, draft, sheet);
      setDraft({ id: next.id, revision: next.revision, saved: sheet, baseVersion: view?.version });
      if (!publish) return;
      await publishSubproductDraft(api, subproduct, next);
      setDraft(null);
      setSheet(null);
      await showLatest(subproduct);
    });
  const consult = (version: number) =>
    run(async () => {
      setView(await subproductVersion(api, subproduct, version));
      setSheet(null);
    });
  const edit = () => {
    setDraft(resumable);
    setSheet(resumable?.saved ?? (view ? editSubproduct(view.sheet) : firstSubproduct()));
  };
  let editLabel = "Criar composição";
  if (resumable) editLabel = "Retomar rascunho";
  else if (view) editLabel = "Editar composição";
  return {
    subproduct,
    sheet,
    draft,
    versions,
    view,
    latest,
    setSheet,
    choose,
    submit,
    consult,
    edit,
    editLabel,
    canStartEditing: !sheet && (!!view || versions?.length === 0),
  };
}
