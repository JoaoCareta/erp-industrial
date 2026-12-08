import React, { useCallback, useEffect, useState } from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { useApi } from "@erp/shared/session/PlantSession";
import { loadCatalog, loadSectorSteps, materialCatalogs, removeItem, saveItem } from "../api";
import { emptyCatalog, type Catalog, type ItemValue, type Kind, type PhotoChange } from "../domain/catalog";
import { CatalogPanel } from "./CatalogPanel";
import { MaterialPreview } from "./MaterialPreview";
import { SectorSteps } from "./SectorSteps";
import { SheetPage } from "./SheetPage";
import { SubproductSheetPage } from "./SubproductSheetPage";
import { LOADING, useRun } from "./useRun";

type SheetOf = "product" | "subproduct";

/** Engenharia do produto: cadastros, prévia de materiais e a ficha técnica com roteiro do produto ou do subproduto. */
export function EngineeringPage() {
  const api = useApi();
  const { notice, run, notify } = useRun();
  const [all, setAll] = useState<Catalog>(emptyCatalog);
  // A chave remonta o painel a cada abertura, com o tipo pedido e campos limpos.
  const [catalog, setCatalog] = useState<{ kind: Kind; key: number } | null>(null);
  const [createdProduct, setCreatedProduct] = useState("");
  const [sheetOf, setSheetOf] = useState<SheetOf>("product");
  const [sectorSteps, setSectorSteps] = useState<string[]>([]);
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
    if (kind === "product" && !id) {
      setCreatedProduct(saved.id);
      setSheetOf("product");
      setCatalog(null);
      notify("Produto cadastrado: " + value.code + " · " + value.name + ". Monte a ficha abaixo.");
    }
    return saved;
  };
  const remove = async (kind: Kind, id: string) => {
    await removeItem(api, kind, id);
    await run(reload);
  };
  const openCatalog = (kind: Kind) => setCatalog({ kind, key: Date.now() });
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
      <StatusLine>{notice && <span key={notice}>{notice}</span>}</StatusLine>
      <fieldset className="engineering-workspace" disabled={notice === LOADING}>
        <MaterialPreview run={run} catalogs={() => materialCatalogs(api)} />
        <label>
          Ficha de{" "}
          <select
            value={sheetOf}
            onChange={(e) => setSheetOf(e.target.value === "subproduct" ? "subproduct" : "product")}
          >
            <option value="product">Produto</option>
            <option value="subproduct">Subproduto</option>
          </select>
        </label>
        {sheetOf === "product" ? (
          <SheetPage
            key={createdProduct}
            initialProduct={createdProduct}
            all={all}
            catalog={panel}
            run={run}
            onCatalog={openCatalog}
          />
        ) : (
          <SubproductSheetPage all={all} catalog={panel} run={run} onCatalog={openCatalog} />
        )}
      </fieldset>
    </SectorSteps.Provider>
  );
}
