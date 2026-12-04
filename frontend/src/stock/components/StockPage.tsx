import React, { useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { CatalogRegistration } from "../../engineering";
import { useApi, usePermission } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { stockPaths } from "../api";
import { categoryList, categoryLabels, itemLabels } from "../domain/categories";
import { STOCK_READ_ERROR, type StockCategory, type StockItem, type StockMaterial } from "../domain/movements";
import "../stock.css";
import { MaterialStock } from "./MaterialStock";
import { ProductStock } from "./ProductStock";
import { StockTabs } from "./StockTabs";
import { StatusLine } from "../../shared/ui/StatusLine";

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

function ItemDetail({
  tab,
  list,
  selected,
  material,
}: Readonly<Pick<Picker, "tab" | "list" | "selected"> & { material?: StockMaterial }>) {
  if (tab !== "product") return material ? <MaterialStock key={material.id} material={material} /> : null;
  const product = Array.isArray(list) ? list.find((item) => item.id === selected) : undefined;
  return product ? <ProductStock key={product.id} item={product} /> : null;
}

/** Tipo inicial do cadastro da Engenharia aberto em cada aba. */
const registrationKinds = { raw: "material", subproduct: "subproduct", product: "product" } as const;

/** Estoque por categoria: matéria-prima, subprodutos e produtos acabados. */
type Registered = { id: string; kind: string; value: { isSubproduct?: boolean } };

/** Aba do item recém-cadastrado; peças e outros tipos não aparecem no Estoque. */
export function registeredTab(item: Registered): "product" | "subproduct" | "raw" | null {
  if (item.kind === "product") return "product";
  if (item.kind !== "material") return null;
  return item.value.isSubproduct ? "subproduct" : "raw";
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
  const catalog = tab === "product" ? products : materials;
  const list = categoryList(tab, loaded, catalog.value);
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
          <ItemPicker tab={tab} list={list} retry={catalog.reload} selected={selected} select={setSelected} />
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
            }}
            close={() => setRegistering(false)}
          />
        )}
        <ItemDetail tab={tab} list={list} selected={selected} material={material} />
      </div>
    </>
  );
}
