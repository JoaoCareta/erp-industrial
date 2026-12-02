import React, { useEffect, useState } from "react";
import { useApi } from "../../shared/session/PlantSession";
import { loadCatalog, materialCatalogs, saveItem } from "../api";
import { emptyCatalog, type Catalog, type ItemValue, type Kind, type PhotoChange } from "../domain/catalog";
import { CatalogPanel } from "./CatalogPanel";
import { MaterialPreview } from "./MaterialPreview";
import { SheetPage } from "./SheetPage";
import { LOADING, useRun } from "./useRun";

/** Engenharia do produto: cadastros, prévia de materiais e ficha técnica com roteiro. */
export function EngineeringPage() {
  const api = useApi();
  const { notice, run } = useRun();
  const [all, setAll] = useState<Catalog>(emptyCatalog);
  // A chave remonta o painel a cada abertura, com o tipo pedido e campos limpos.
  const [catalog, setCatalog] = useState<{ kind: Kind; key: number } | null>(null);
  const [createdProduct, setCreatedProduct] = useState("");
  const reload = async () => setAll(await loadCatalog(api));
  useEffect(() => {
    void run(reload);
    // Recarrega só quando o cliente da unidade muda.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [api]);
  const save = (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }, reset: () => void) =>
    void run(async () => {
      const saved = await saveItem(api, kind, id, value);
      reset();
      await reload();
      if (kind === "product" && !id) {
        setCreatedProduct(saved.id);
        setCatalog(null);
      }
    });
  const panel = catalog && (
    <CatalogPanel key={catalog.key} all={all} initialKind={catalog.kind} save={save} close={() => setCatalog(null)} />
  );
  return (
    <>
      <p role="status">{notice && <span key={notice}>{notice}</span>}</p>
      <fieldset className="engineering-workspace" disabled={notice === LOADING}>
        <MaterialPreview run={run} catalogs={() => materialCatalogs(api)} />
        <SheetPage
          key={createdProduct}
          initialProduct={createdProduct}
          all={all}
          catalog={panel}
          run={run}
          onCatalog={(kind) => setCatalog({ kind, key: Date.now() })}
        />
      </fieldset>
    </>
  );
}
