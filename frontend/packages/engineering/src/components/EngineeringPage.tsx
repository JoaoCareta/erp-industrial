import React, { useCallback, useEffect, useMemo, useState } from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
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
import { CatalogPanel } from "./CatalogPanel";
import { MaterialPreview } from "./MaterialPreview";
import { PartSheetPage } from "./PartSheetPage";
import { SectorSteps, TypedSteps } from "./SectorSteps";
import { SheetPage } from "./SheetPage";
import { SubproductSheetPage } from "./SubproductSheetPage";
import { LOADING, useRun } from "./useRun";

const sheetsOf = ["product", "bundle", "subproduct", "part"] as const;
type SheetOf = (typeof sheetsOf)[number];

/** Engenharia do produto: cadastros, prévia de materiais e a ficha técnica com roteiro do produto, do subproduto ou da peça. */
export function EngineeringPage() {
  const api = useApi();
  const { notice, run, notify } = useRun();
  const [all, setAll] = useState<Catalog>(emptyCatalog);
  const canEdit = usePermission("engineering.edit");
  // A chave remonta o painel a cada abertura, com o tipo pedido e campos limpos. [sequence]: aberto por "Cadastros", para
  // cadastrar um item atrás do outro; o produto salvo ali não fecha o painel.
  const [catalog, setCatalog] = useState<{ kind: FormKind; key: number; sequence?: boolean } | null>(null);
  const [createdProduct, setCreatedProduct] = useState("");
  const [sheetOf, setSheetOf] = useState<SheetOf>("product");
  const [sectorSteps, setSectorSteps] = useState<RouteSector[]>([]);
  const [typedSteps, setTypedSteps] = useState<string[]>([]);
  const typed = useMemo(
    () => ({
      steps: typedSteps,
      add: (step: string) => setTypedSteps((steps) => [...steps, step]),
      remove: (step: string) => setTypedSteps((steps) => steps.filter((typed) => typed !== step)),
    }),
    [typedSteps],
  );
  // Muda só com o cliente da unidade: o efeito abaixo recarrega o catálogo quando a unidade muda.
  const reload = useCallback(async () => {
    const [catalog, steps] = await Promise.all([loadCatalog(api), loadSectorSteps(api)]);
    setAll(catalog);
    setSectorSteps(steps);
  }, [api]);
  useEffect(() => {
    void run(reload);
  }, [run, reload]);
  // O erro da gravação volta ao painel; a releitura do catálogo segue o aviso da página.
  const save = async (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) => {
    const saved = await saveItem(api, kind, id, value);
    await run(reload);
    if (kind === "product" && !id && !catalog?.sequence) {
      setCreatedProduct(saved.id);
      setSheetOf(value.isBundle ? "bundle" : "product");
      setCatalog(null);
      notify(
        (value.isBundle ? "Kit" : "Produto") +
          " cadastrado: " +
          value.code +
          " · " +
          value.name +
          ". Monte a ficha abaixo.",
      );
    }
    return saved;
  };
  const remove = async (kind: Kind, id: string) => {
    await removeItem(api, kind, id);
    await run(reload);
  };
  const openCatalog = (kind: FormKind, sequence = false) => setCatalog({ kind, key: Date.now(), sequence });
  const panel = catalog && (
    <CatalogPanel
      key={catalog.key}
      all={all}
      initialKind={catalog.kind}
      save={save}
      remove={remove}
      close={() => setCatalog(null)}
    />
  );
  return (
    <SectorSteps.Provider value={sectorSteps}>
      <TypedSteps.Provider value={typed}>
        <StatusLine>{notice && <span key={notice}>{notice}</span>}</StatusLine>
        <fieldset className="engineering-workspace" disabled={notice === LOADING}>
          {canEdit && (
            <button type="button" onClick={() => openCatalog("material", true)}>
              Cadastros
            </button>
          )}
          <MaterialPreview run={run} catalogs={() => materialCatalogs(api)} />
          <label>
            Ficha de{" "}
            <select
              value={sheetOf}
              onChange={(e) => setSheetOf(sheetsOf.find((kind) => kind === e.target.value) ?? "product")}
            >
              <option value="product">Produto</option>
              <option value="bundle">Kit</option>
              <option value="subproduct">Subproduto</option>
              <option value="part">Peça</option>
            </select>
          </label>
          {(sheetOf === "product" || sheetOf === "bundle") && (
            <SheetPage
              key={sheetOf + createdProduct}
              bundle={sheetOf === "bundle"}
              initialProduct={createdProduct}
              all={all}
              catalog={panel}
              run={run}
              onCatalog={openCatalog}
            />
          )}
          {sheetOf === "subproduct" && (
            <SubproductSheetPage all={all} catalog={panel} run={run} onCatalog={openCatalog} />
          )}
          {sheetOf === "part" && <PartSheetPage all={all} catalog={panel} run={run} onCatalog={openCatalog} />}
        </fieldset>
      </TypedSteps.Provider>
    </SectorSteps.Provider>
  );
}
