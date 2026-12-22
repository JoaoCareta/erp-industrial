import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Tabs, type Tab } from "@erp/shared/ui/Tabs";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { loadCatalog, loadSectorSteps, materialCatalogs, removeItem, saveItem } from "../api";
import {
  emptyCatalog,
  type Catalog,
  type FormKind,
  type ItemValue,
  type Kind,
  type PhotoChange,
} from "../domain/catalog";
import type { RouteSector } from "../domain/sheet";
import { CatalogPanel, type Saved } from "./CatalogPanel";
import { MaterialPreview } from "./MaterialPreview";
import { PartSheetPage } from "./PartSheetPage";
import { SectorSteps, TypedSteps } from "./SectorSteps";
import { SheetPage } from "./SheetPage";
import { SubproductSheetPage } from "./SubproductSheetPage";
import { LOADING, useRun } from "./useRun";

const PANEL = "engineering-sheet-panel";
const tabs = [
  { id: "product", label: "Produto" },
  { id: "bundle", label: "Kit" },
  { id: "subproduct", label: "Subproduto" },
  { id: "part", label: "Peça" },
] as const satisfies readonly Tab<FormKind>[];
type SheetOf = (typeof tabs)[number]["id"];
const createdText: Record<SheetOf, string> = {
  product: "Produto cadastrado: ",
  bundle: "Kit cadastrado: ",
  subproduct: "Subproduto cadastrado: ",
  part: "Peça cadastrada: ",
};
const sheetOfKind = (kind: FormKind) => tabs.find((tab) => tab.id === kind)?.id;

/**
 * De onde o painel de cadastros foi aberto: do botão "Cadastros" (`list`) ele fica aberto, para um item atrás do outro; do
 * "Novo produto" (`new`) ele fecha na ficha do item criado; de uma linha da composição (`line`) ele fecha na composição.
 */
type Origin = "list" | "new" | "line";

/** O catálogo e os setores da fábrica em uso; [failed]: a primeira leitura falhou e não há o que mostrar. */
function useCatalog(run: ReturnType<typeof useRun>["run"]) {
  const api = useApi();
  const [all, setAll] = useState<Catalog>(emptyCatalog);
  const [sectorSteps, setSectorSteps] = useState<RouteSector[]>([]);
  const [failed, setFailed] = useState(false);
  const reload = useCallback(async () => {
    const [catalog, steps] = await Promise.all([loadCatalog(api), loadSectorSteps(api)]);
    setAll(catalog);
    setSectorSteps(steps);
  }, [api]);
  // Muda só com o cliente da unidade: o efeito recarrega o catálogo quando a unidade muda.
  const start = useCallback(() => {
    void run(() =>
      reload().then(
        () => setFailed(false),
        () => setFailed(true),
      ),
    );
  }, [run, reload]);
  useEffect(start, [start]);
  return { api, all, sectorSteps, failed, reload, start };
}

/** Engenharia do produto: a ficha técnica com roteiro do produto, do kit, do subproduto ou da peça, e os cadastros. */
export function EngineeringPage() {
  const { notice, run, notify } = useRun();
  const { api, all, sectorSteps, failed, reload, start } = useCatalog(run);
  const canEdit = usePermission("engineering.edit");
  const [catalog, setCatalog] = useState<{ kind: FormKind; origin: Origin } | null>(null);
  const [sheetOf, setSheetOf] = useState<SheetOf>("product");
  const [created, setCreated] = useState("");
  const [typedSteps, setTypedSteps] = useState<string[]>([]);
  const typed = useMemo(
    () => ({
      steps: typedSteps,
      add: (step: string) => setTypedSteps((steps) => [...steps, step]),
      remove: (step: string) => setTypedSteps((steps) => steps.filter((typed) => typed !== step)),
    }),
    [typedSteps],
  );
  const opener = useRef<Element | null>(null);
  const loading = notice === LOADING;
  // Fechado o painel, o foco volta ao botão que o abriu, depois que a tela deixa de estar carregando.
  useEffect(() => {
    if (catalog || loading) return;
    if (opener.current instanceof HTMLElement) opener.current.focus();
    opener.current = null;
  }, [catalog, loading]);
  // O erro da gravação volta ao painel; a releitura do catálogo segue o aviso da página.
  const save = async (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) => {
    const saved = await saveItem(api, kind, id, value);
    await run(reload);
    return saved;
  };
  const remove = async (kind: Kind, id: string) => {
    await removeItem(api, kind, id);
    await run(reload);
  };
  function saved({ item, kind, created: isNew, text }: Saved) {
    if (catalog?.origin === "list") return;
    setCatalog(null);
    const sheet = sheetOfKind(kind);
    if (catalog?.origin !== "new" || !isNew || !sheet) return notify(text);
    setSheetOf(sheet);
    setCreated(item.id);
    notify(createdText[sheet] + item.value.code + " · " + item.value.name + ". Monte a ficha abaixo.");
  }
  const open = (origin: Origin) => (kind: FormKind) => {
    opener.current = document.activeElement;
    notify("");
    setCatalog({ kind, origin });
  };
  if (failed) return <ReadError retry={start} message="Não foi possível carregar os cadastros e as fichas." />;
  const sheet = { key: sheetOf + created, all, run, initial: created, onCatalog: open("line"), onNew: open("new") };
  return (
    <SectorSteps.Provider value={sectorSteps}>
      <TypedSteps.Provider value={typed}>
        <StatusLine>{notice && <span key={notice}>{notice}</span>}</StatusLine>
        <fieldset className="engineering-workspace" disabled={loading}>
          {catalog && (
            <CatalogPanel
              all={all}
              initialKind={catalog.kind}
              save={save}
              remove={remove}
              saved={saved}
              close={() => setCatalog(null)}
            />
          )}
          {/* Escondida, e não desmontada: a composição em edição continua como estava na volta do cadastro. */}
          <div hidden={catalog !== null}>
            <div className="page-actions">
              <Tabs
                label="Tipo de ficha"
                tabs={tabs}
                current={sheetOf}
                choose={(next) => {
                  setCreated("");
                  setSheetOf(next);
                }}
                panel={PANEL}
              />
              {canEdit && (
                <button type="button" onClick={() => open("list")("material")}>
                  Cadastros
                </button>
              )}
              <MaterialPreview run={run} catalogs={() => materialCatalogs(api)} />
            </div>
            <div id={PANEL} role="tabpanel" aria-labelledby={PANEL + "-tab-" + sheetOf}>
              {sheetOf === "part" && <PartSheetPage {...sheet} key={sheet.key} />}
              {sheetOf === "subproduct" && <SubproductSheetPage {...sheet} key={sheet.key} />}
              {(sheetOf === "product" || sheetOf === "bundle") && (
                <SheetPage {...sheet} key={sheet.key} bundle={sheetOf === "bundle"} />
              )}
            </div>
          </div>
        </fieldset>
      </TypedSteps.Provider>
    </SectorSteps.Provider>
  );
}
