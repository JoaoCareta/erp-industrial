import React, { useState } from "react";
import { flushSync } from "react-dom";
import { useRead } from "@erp/shared/reads/useRead";
import { CatalogRegistration } from "@erp/engineering";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Tabs } from "@erp/shared/ui/Tabs";
import { stockPaths, type PartStockRow, type StockProduct } from "../api";
import { itemLabels, stockTabs } from "../domain/categories";
import type { StockCategory, StockMaterial } from "../domain/movements";
import "../stock.css";
import { openerId } from "./BalanceTable";
import { MaterialStock } from "./MaterialStock";
import { PartStock } from "./PartStock";
import { ProductStock } from "./ProductStock";
import { StockList, type StockReads } from "./StockList";

const PANEL = "stock-category-panel";

/** Tipo inicial do cadastro da Engenharia aberto em cada aba. */
const registrationKinds = {
  raw: "material",
  intermediateProduct: "intermediateProduct",
  product: "product",
  part: "part",
} as const;

type Registered = { id: string; kind: string; value: { isIntermediateProduct?: boolean | null } };

/** Aba do item recém-cadastrado; outros tipos de cadastro não aparecem no Estoque. */
export function registeredTab(item: Registered): StockCategory | null {
  if (item.kind === "product" || item.kind === "part") return item.kind;
  if (item.kind !== "material") return null;
  return item.value.isIntermediateProduct ? "intermediateProduct" : "raw";
}

const pick = <T extends { id: string }>(list: T[] | "error" | null, id: string) =>
  Array.isArray(list) ? list.find((item) => item.id === id) : undefined;

/** O item aberto; nulo enquanto a lista não o traz: a leitura, a falha e a lista continuam à vista. */
function openedItem(tab: StockCategory, reads: StockReads, selected: string, changed: () => void) {
  if (!selected) return null;
  if (tab === "part") return <PartStock partId={selected} changed={changed} />;
  if (tab === "product") {
    const product = pick(reads.products, selected);
    return product ? <ProductStock item={product} changed={changed} /> : null;
  }
  const material = pick(reads.materials, selected);
  return material ? <MaterialStock material={material} changed={changed} /> : null;
}

/** Os produtos e as peças são lidos só enquanto a aba deles está aberta; os materiais dizem a aba do item do endereço. */
function useStockReads(materialId: string) {
  const api = useApi();
  const [selected, setSelected] = useState(materialId);
  const [chosen, setChosen] = useState<StockCategory | null>(null);
  const materials = useRead<StockMaterial[]>(api, stockPaths.materials);
  // Um material aberto pelo painel do turno pertence à categoria devolvida pela Engenharia.
  const tab = chosen ?? pick(materials.value, selected)?.category ?? "raw";
  const products = useRead<StockProduct[]>(api, tab === "product" ? stockPaths.products : null);
  const parts = useRead<PartStockRow[]>(api, tab === "part" ? stockPaths.parts : null);
  const all = [materials, products, parts];
  return {
    tab,
    selected,
    select: setSelected,
    open(next: StockCategory, id = "") {
      setChosen(next);
      setSelected(id);
    },
    reads: { materials: materials.value, products: products.value, parts: parts.value },
    refresh: () => all.forEach((read) => read.refresh()),
    retry: { raw: materials, intermediateProduct: materials, product: products, part: parts }[tab].reload,
  };
}

/** Estoque por categoria: a tabela de saldos da aba e, no lugar dela, o item aberto. */
export function StockPage({ materialId = "" }: Readonly<{ materialId?: string }>) {
  const { tab, selected, select, open, reads, refresh, retry } = useStockReads(materialId);
  // Cadastrar grava no catálogo da Engenharia, que exige `engineering.edit`.
  const canRegister = usePermission("engineering.edit");
  const [registering, setRegistering] = useState(false);
  const [notice, setNotice] = useState("");
  /** Relê as listas e abre o item recém-gravado na aba da sua categoria. */
  function registered(item: Registered, text: string) {
    setNotice(text);
    setRegistering(false);
    refresh();
    const next = registeredTab(item);
    if (next) open(next, item.id);
  }
  function choose(next: StockCategory) {
    setRegistering(false);
    setNotice("");
    if (next !== tab) open(next);
  }
  /** O foco volta ao item na tabela, que precisa estar à vista de novo para o receber. */
  function back() {
    flushSync(() => select(""));
    document.getElementById(openerId(selected))?.focus();
  }
  const opened = openedItem(tab, reads, selected, refresh);
  return (
    <>
      <Tabs label="Categoria de estoque" tabs={stockTabs} current={tab} choose={choose} panel={PANEL} />
      <div id={PANEL} role="tabpanel" aria-labelledby={PANEL + "-tab-" + tab}>
        {registering ? (
          <CatalogRegistration
            initialKind={registrationKinds[tab]}
            onSaved={registered}
            onChanged={refresh}
            close={() => setRegistering(false)}
          />
        ) : (
          <>
            <StatusLine>{notice}</StatusLine>
            {/* Escondida, e não desmontada: a busca e o filtro continuam na volta. */}
            <div hidden={opened !== null}>
              <StockList key={tab} tab={tab} reads={reads} retry={retry} select={select}>
                {canRegister && (
                  <button
                    type="button"
                    onClick={() => {
                      setNotice("");
                      setRegistering(true);
                    }}
                  >
                    Cadastrar {itemLabels[tab].toLocaleLowerCase("pt-BR")}
                  </button>
                )}
              </StockList>
            </div>
            {opened && (
              <div key={selected} className="stock-opened">
                <button type="button" onClick={back}>
                  Voltar à lista
                </button>
                {opened}
              </div>
            )}
          </>
        )}
      </div>
    </>
  );
}
