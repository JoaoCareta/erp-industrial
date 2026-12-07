import React, { useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { CatalogRegistration } from "@erp/engineering";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { stockPaths, type PartStockRow } from "../api";
import { categoryList, categoryLabels, itemLabels } from "../domain/categories";
import { STOCK_READ_ERROR, type StockCategory, type StockItem, type StockMaterial } from "../domain/movements";
import "../stock.css";
import { MaterialStock } from "./MaterialStock";
import { PartStock } from "./PartStock";
import { PartTable } from "./PartTable";
import { ProductStock } from "./ProductStock";
import { StockTabs } from "./StockTabs";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Reading<T> = { value: T | "error" | null; reload: () => void };

type Picker = {
  tab: StockCategory;
  list: StockItem[] | "error" | null;
  retry: () => void;
  selected: string;
  select: (id: string) => void;
};

function ItemPicker({ tab, list, retry, selected, select }: Readonly<Picker>) {
  const label = itemLabels[tab];
  const lower = label.toLocaleLowerCase("pt-BR");
  if (!list) return <StatusLine>Carregando {categoryLabels[tab].toLocaleLowerCase("pt-BR")}…</StatusLine>;
  if (list === "error") return <ReadError retry={retry} message={STOCK_READ_ERROR} />;
  if (!list.length) return <p>Nenhum {lower} disponível para esta unidade.</p>;
  return (
    <label className="stock-picker">
      {label}
      <select value={selected} onChange={(e) => select(e.target.value)}>
        <option value="">Escolha um {lower}</option>
        {list.map((item) => (
          <option key={item.id} value={item.id}>
            {item.code} · {item.name}
          </option>
        ))}
      </select>
    </label>
  );
}

function Chooser({ parts, ...picker }: Readonly<Picker & { parts: Reading<PartStockRow[]> }>) {
  if (picker.tab !== "part") return <ItemPicker {...picker} />;
  return <PartTable rows={parts.value} retry={parts.reload} selected={picker.selected} select={picker.select} />;
}

function ItemDetail({
  tab,
  list,
  selected,
  material,
  changed,
}: Readonly<Pick<Picker, "tab" | "list" | "selected"> & { material?: StockMaterial; changed: () => void }>) {
  if (tab === "part") return selected ? <PartStock key={selected} partId={selected} changed={changed} /> : null;
  if (tab !== "product") return material ? <MaterialStock key={material.id} material={material} /> : null;
  const product = Array.isArray(list) ? list.find((item) => item.id === selected) : undefined;
  return product ? <ProductStock key={product.id} item={product} /> : null;
}

/** Tipo inicial do cadastro da Engenharia aberto em cada aba. */
const registrationKinds = { raw: "material", subproduct: "subproduct", product: "product", part: "part" } as const;

/** Estoque por categoria: matéria-prima, subprodutos e produtos acabados. */
type Registered = { id: string; kind: string; value: { isSubproduct?: boolean } };

/** Aba do item recém-cadastrado; outros tipos de cadastro não aparecem no Estoque. */
export function registeredTab(item: Registered): StockCategory | null {
  if (item.kind === "product" || item.kind === "part") return item.kind;
  if (item.kind !== "material") return null;
  return item.value.isSubproduct ? "subproduct" : "raw";
}

/** Saldo das peças, lido só enquanto a aba Peças está aberta. */
function usePartRows(tab: StockCategory) {
  return useRead<PartStockRow[]>(useApi(), tab === "part" ? stockPaths.parts : null);
}

export function StockPage({ materialId = "" }: Readonly<{ materialId?: string }>) {
  const api = useApi();
  const materials = useRead<StockMaterial[]>(api, stockPaths.materials);
  const [selected, setSelected] = useState(materialId);
  const [chosenTab, setChosenTab] = useState<StockCategory | null>(null);
  // Cadastrar grava no catálogo da Engenharia, que exige `engineering.edit`.
  const canRegister = usePermission("engineering.edit");
  const [registering, setRegistering] = useState(false);
  const loaded = Array.isArray(materials.value) ? materials.value : null;
  const material = loaded?.find((item) => item.id === selected);
  // Um material aberto pelo painel do turno pertence à categoria devolvida pela Engenharia.
  const tab = chosenTab ?? material?.category ?? "raw";
  const products = useRead<StockItem[]>(api, tab === "product" ? stockPaths.products : null);
  const parts = usePartRows(tab);
  const catalog = tab === "product" ? products : materials;
  const list = categoryList(tab, loaded, catalog.value);
  const picker = { tab, list, retry: catalog.reload, selected, select: setSelected };
  function choose(next: StockCategory) {
    if (next === tab) return;
    setSelected("");
    setChosenTab(next);
    setRegistering(false);
  }
  /** Relê as listas e abre o item recém-gravado na aba da sua categoria. */
  function registered(item: Registered) {
    materials.refresh();
    products.refresh();
    parts.refresh();
    const tab = registeredTab(item);
    if (!tab) return;
    setChosenTab(tab);
    setSelected(item.id);
  }
  return (
    <>
      <StockTabs tab={tab} choose={choose} />
      <div id="stock-category-panel" role="tabpanel" aria-labelledby={"stock-tab-" + tab}>
        <div className="stock-toolbar">
          <Chooser {...picker} parts={parts} />
          {canRegister && !registering && (
            <button type="button" onClick={() => setRegistering(true)}>
              Cadastrar {itemLabels[tab].toLocaleLowerCase("pt-BR")}
            </button>
          )}
        </div>
        {registering && (
          <CatalogRegistration
            initialKind={registrationKinds[tab]}
            onSaved={registered}
            onRemoved={() => {
              materials.refresh();
              products.refresh();
              parts.refresh();
            }}
            close={() => setRegistering(false)}
          />
        )}
        <ItemDetail tab={tab} list={list} selected={selected} material={material} changed={parts.refresh} />
      </div>
    </>
  );
}
