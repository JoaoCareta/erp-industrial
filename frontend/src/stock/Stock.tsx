import React, { useEffect, useRef, useState } from "react";
import { ApiError } from "../ApiError";
import type { RequestApi } from "../Workspace";
import { useRead } from "../useRead";
import { displayQuantity as display } from "../quantity";
import "./stock.css";

type Item = { id: string; code: string; name: string };
type Category = "raw" | "subproduct" | "product";
type Material = Item & { unitId: string; unitCode: string; canReceive: boolean; category: "raw" | "subproduct"; parents: Item[]; subproducts: Item[] };
type KitBalance = { physical: number; reserved: number; available: number; disputed: number; subproducts: Item[] };
type Kind = "opening" | "receipt" | "reversal" | "consumption" | "internal";
type Movement = { requestId: string; kind: Kind; sourceId: string | null; quantity: string; occurredAt: string;
  orderId?:string; receiptId?:string; actorName?:string };
type Balance = { physical: string; reserved: string; available: string; unitCode: string; movements: Movement[]; releases?: {orderId:string;quantity:string}[] };
type Operation =
  | { kind: "opening" | "receipt"; quantity: string; unitId: string }
  | { kind: "reversal"; sourceId: string };
type Intent = Operation & { requestId: string };

const titles = { opening: "Inventário inicial", receipt: "Entrada", reversal: "Estorno", consumption: "Consumo da produção", internal:"Produção interna" };
const routes = { opening: "opening", receipt: "receipts", reversal: "reversals" };
const dateFormat = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short", timeStyle: "short" });
const categories: Category[] = ["raw", "subproduct", "product"];
const categoryLabels = { raw: "Matéria-prima", subproduct: "Subprodutos", product: "Produtos" };
const itemLabels = { raw: "Material", subproduct: "Subproduto", product: "Produto" };

function ReadError({ retry }: { retry: () => void }) {
  return <div role="alert"><p>Não foi possível consultar o estoque.</p>
    <button type="button" onClick={retry}>Tentar novamente</button></div>;
}

export function Stock({ api, canWrite, accountId, plantId, initialMaterial="" }: {
  api: RequestApi; canWrite: boolean; accountId: string; plantId: string; initialMaterial?:string;
}) {
  const materials = useRead<Material[]>(api, "stock/materials");
  const [selected, selectItem] = useState(initialMaterial);
  const [chosenTab, setTab] = useState<Category | null>(null);
  const material = Array.isArray(materials.value) ? materials.value.find(item => item.id === selected) : undefined;
  // A material opened from the shift panel belongs to the category returned by Engineering.
  const tab = chosenTab ?? material?.category ?? "raw";
  const products = useRead<Item[]>(api, tab === "product" ? "stock/products" : null);
  const catalog = tab === "product" ? products : materials;
  const list = tab !== "product" && Array.isArray(materials.value)
    ? materials.value.filter(item => item.category === tab) : catalog.value;
  const product = tab === "product" && Array.isArray(list) && list.find(item => item.id === selected);
  function chooseTab(next: Category) {
    if (next === tab) return;
    selectItem("");
    setTab(next);
  }
  function navigateTabs(event: React.KeyboardEvent<HTMLButtonElement>) {
    const active = categories.indexOf(tab);
    const last = categories.length - 1;
    const next = { ArrowLeft: (active + last) % categories.length, ArrowRight: (active + 1) % categories.length,
      Home: 0, End: last }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    chooseTab(categories[next]);
    (event.currentTarget.parentElement!.children[next] as HTMLButtonElement).focus();
  }
  return <>
    <div className="stock-tabs" role="tablist" aria-label="Categoria de estoque">
      {categories.map(category => <button type="button" role="tab" id={"stock-tab-" + category}
        key={category} aria-selected={category === tab} aria-controls="stock-category-panel" tabIndex={category === tab ? 0 : -1}
        onClick={() => chooseTab(category)} onKeyDown={navigateTabs}>{categoryLabels[category]}</button>)}
    </div>
    <div id="stock-category-panel" role="tabpanel" aria-labelledby={"stock-tab-" + tab}>
      {!list ? <p role="status">Carregando {categoryLabels[tab].toLocaleLowerCase("pt-BR")}…</p>
        : list === "error" ? <ReadError retry={catalog.reload} />
        : !list.length ? <p>Nenhum {itemLabels[tab].toLocaleLowerCase("pt-BR")} disponível para esta unidade.</p>
        : <label className="stock-picker">{itemLabels[tab]}
          <select value={selected} onChange={e => selectItem(e.target.value)}>
            <option value="">Escolha um {itemLabels[tab].toLocaleLowerCase("pt-BR")}</option>
            {list.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
          </select>
        </label>}
      {tab !== "product" && material && <MaterialStock key={material.id} api={api} canWrite={canWrite} material={material}
        storageKey={"erp.stock." + JSON.stringify([accountId, plantId, material.id])} />}
      {product && <ProductStock key={product.id} api={api} item={product} />}
    </div>
  </>;
}

const iconPaths: Record<Category, string> = {
  raw: "M2 8l10-5 10 5-10 5z M2 12l10 5 10-5 M2 16l10 5 10-5",
  subproduct: "M2 11l9-5 11 6-9 5z M2 11v3l11 6 9-5v-3 M13 17v3",
  product: "M3 7l9-5 9 5v10l-9 5-9-5z M3 7l9 5 9-5 M12 12v10 M7.5 4.5l9 5",
};

function ItemPhoto({ api, item, category }: { api: RequestApi; item: Item; category: Category }) {
  const photo = useRead<{ dataUrl: string | null }>(api, "stock/items/" + encodeURIComponent(item.id) + "/photo");
  if (photo.value === "error") return <div className="stock-photo"><span>Foto indisponível</span>
    <button type="button" onClick={photo.reload}>Recarregar foto</button></div>;
  return <div className="stock-photo">{photo.value?.dataUrl
    ? <img src={photo.value.dataUrl} alt={"Foto de " + item.name} />
    : <svg viewBox="0 0 24 24" width="40" height="40" fill="none" stroke="currentColor" strokeWidth="1.25"
        strokeLinejoin="round" strokeLinecap="round" aria-hidden="true"><path d={iconPaths[category]} /></svg>}
  </div>;
}

function StockSummary({ api, item, category, physical, reserved, available }: {
  api: RequestApi; item: Item; category: Category; physical: string; reserved: string; available: string;
}) {
  return <div className="stock-summary">
    <ItemPhoto api={api} item={item} category={category} />
    <div className="stock-identity"><small>{item.code}</small><h2>{item.name}</h2>
      <dl className="stock-summary-balances" aria-label="Saldos do item">
        <div><dt>Físico</dt><dd>{physical}</dd></div>
        <div><dt>Reservado</dt><dd>{reserved}</dd></div>
        <div><dt>Disponível</dt><dd>{available}</dd></div>
      </dl>
    </div>
  </div>;
}

function RelatedItems({ category, items }: { category: Category; items: Item[] }) {
  const labels = {
    raw: ["Utilizada nos subprodutos", "Nenhuma ficha vigente usa esta matéria-prima para produzir um subproduto."],
    subproduct: ["Produtos pai que utilizam este subproduto", "Nenhum produto pai utiliza este subproduto na ficha vigente."],
    product: ["Subprodutos utilizados", "Nenhum subproduto vinculado a este produto nas fichas vigentes."],
  };
  const [title, emptyMessage] = labels[category];
  return <section className="stock-relations" aria-labelledby="stock-relations-title">
    <h3 id="stock-relations-title">{title}</h3>
    {items.length ? <ul>{items.map(item => <li key={item.id}>{item.code} · {item.name}</li>)}</ul> : <p>{emptyMessage}</p>}
  </section>;
}

function ProductStock({ api, item }: { api: RequestApi; item: Item }) {
  const stock = useRead<KitBalance>(api, "stock/products/" + encodeURIComponent(item.id));
  if (!stock.value) return <p role="status">Consultando saldo…</p>;
  if (stock.value === "error") return <ReadError retry={stock.reload} />;
  const { physical, reserved, available, disputed, subproducts } = stock.value;
  const kits = (amount: number) => display(String(amount), amount === 1 ? "kit" : "kits");
  return <div className="stock-detail">
    <StockSummary api={api} item={item} category="product"
      physical={kits(physical)} reserved={kits(reserved)} available={kits(available)} />
    {disputed > 0 && <p>{kits(disputed)} em disputa por recontagem.</p>}
    <RelatedItems category="product" items={subproducts} />
  </div>;
}

function QuantityForm({ kind, unit, submit }: {
  kind: "opening" | "receipt"; unit: string; submit: (quantity: string) => void;
}) {
  const [input, change] = useState("");
  const [error, showError] = useState(false);
  const opening = kind === "opening";
  function save(e: React.FormEvent) {
    e.preventDefault();
    const decimal = input.trim().replace(",", ".");
    if (!/^\d{1,12}(?:\.\d{1,6})?$/.test(decimal) || !/[1-9]/.test(decimal)) {
      showError(true);
      return;
    }
    submit(decimal);
  }
  return <form className="stock-form" onSubmit={save}>
    <label>{opening ? "Quantidade inicial" : "Quantidade de entrada"}
      <input type="text" inputMode="decimal" required value={input} aria-invalid={error}
        onChange={e => { change(e.target.value); showError(false); }} />
    </label>
    <span>{unit}</span>
    <button type="submit">{opening ? "Registrar inventário" : "Registrar entrada"}</button>
    {error && <p role="alert">Informe uma quantidade positiva com até 12 dígitos inteiros e 6 casas decimais.</p>}
  </form>;
}

function MaterialStock({ api, canWrite, material, storageKey }: {
  api: RequestApi; canWrite: boolean; material: Material; storageKey: string;
}) {
  const path = "stock/materials/" + encodeURIComponent(material.id);
  const stock = useRead<Balance>(api, path);
  const [pending, setPending] = useState<Intent | null>(() => JSON.parse(sessionStorage.getItem(storageKey) || "null"));
  const busy = useRef(false);
  const [sending, setSending] = useState(false);
  const [notice, notify] = useState("");
  const [source, confirm] = useState<Movement | null>(null);
  const confirmed = pending && stock.value && stock.value !== "error" &&
    stock.value.movements.some(movement => movement.requestId === pending.requestId);
  function forget(intent: Intent) {
    if (sessionStorage.getItem(storageKey) === JSON.stringify(intent)) sessionStorage.removeItem(storageKey);
    setPending(null);
  }
  useEffect(() => {
    if (pending && confirmed) forget(pending);
  }, [confirmed, pending, storageKey]);

  async function send(operation: Operation) {
    if (busy.current) return;
    const intent = pending ?? { ...operation, requestId: crypto.randomUUID() };
    busy.current = true;
    setSending(true);
    notify("");
    try {
      // Retain the exact payload and key across reloads if a response is lost at this terminal.
      sessionStorage.setItem(storageKey, JSON.stringify(intent));
      setPending(intent);
      const body = intent.kind === "reversal" ? { sourceId: intent.sourceId } :
        { quantity: intent.quantity, unitId: intent.unitId };
      const next = await api<Balance>(path + "/" + routes[intent.kind] + "/" + intent.requestId, "PUT", body);
      stock.setValue(next);
      forget(intent);
      confirm(null);
      notify("Movimento registrado.");
    } catch (error) {
      if (error instanceof ApiError && [400, 404, 409, 422].includes(error.status)) {
        forget(intent);
        confirm(null);
        stock.reload();
        notify("O estoque mudou ou o lançamento foi recusado. Confira o extrato atualizado.");
      } else {
        notify("Não foi possível confirmar o lançamento. Reenvie para verificar o resultado.");
      }
    } finally {
      busy.current = false;
      setSending(false);
    }
  }
  if (!stock.value) return <p role="status">Consultando saldo…</p>;
  if (stock.value === "error") return <ReadError retry={stock.reload} />;
  const { physical, reserved, available, movements, unitCode } = stock.value;
  const reversed = new Set(movements.map(m => m.sourceId));
  const originLabels = new Map(movements.map(m => [m.requestId, titles[m.kind] + " · " + dateFormat.format(new Date(m.occurredAt))]));
  const receive = (kind: "opening" | "receipt", quantity: string) => void send({ kind, quantity, unitId: material.unitId });
  return <div className="stock-detail">
    <StockSummary api={api} item={material} category={material.category} physical={display(physical, unitCode)}
      reserved={display(reserved, unitCode)} available={display(available, unitCode)} />
    <RelatedItems category={material.category} items={material.category === "subproduct" ? material.parents : material.subproducts} />
    {notice && <p role="status">{notice}</p>}
    {canWrite && <section key={pending?.requestId ?? source?.requestId ?? "entry"} aria-label="Lançamentos de estoque">
      {pending && !confirmed ? <>
        <h2>{titles[pending.kind]}</h2>
        <p>{pending.kind === "reversal" ? originLabels.get(pending.sourceId) : display(pending.quantity, unitCode)}</p>
        <button type="button" disabled={sending} onClick={() => void send(pending)}>
          {sending ? "Enviando…" : "Reenviar lançamento"}
        </button>
      </> : source ? <>
        <h2>Estornar {display(source.quantity, unitCode)}?</h2>
        <p>{titles[source.kind]} · {dateFormat.format(new Date(source.occurredAt))}</p>
        <div className="row">
          <button type="button" onClick={() => void send({ kind: "reversal", sourceId: source.requestId })}>Confirmar estorno</button>
          <button type="button" autoFocus onClick={() => confirm(null)}>Cancelar</button>
        </div>
      </> : material.canReceive ? <>
        <h2>{movements.length ? "Entrada de material" : "Inventário inicial"}</h2>
        {movements.length ? <QuantityForm key={movements.length} kind="receipt" unit={unitCode} submit={q => receive("receipt", q)} /> : <>
          <QuantityForm kind="opening" unit={unitCode} submit={q => receive("opening", q)} />
          <details><summary>Começar por uma entrada</summary>
            <QuantityForm kind="receipt" unit={unitCode} submit={q => receive("receipt", q)} />
          </details>
        </>}
      </> : <p>Novas entradas indisponíveis para este material.</p>}
    </section>}
    {!!stock.value.releases?.length && <section><h2>Reservas liberadas por encerramento</h2>
      <ul>{stock.value.releases.map(r=><li key={r.orderId}>OS {r.orderId} · {display(r.quantity,unitCode)} liberadas</li>)}</ul></section>}
    {movements.length ? <div className="stock-ledger">
      <table><caption>Extrato de movimentos</caption><thead><tr>
        <th>Data e hora</th><th>Movimento</th><th>Quantidade</th>{canWrite && <th>Ação</th>}
      </tr></thead><tbody>{movements.map(m => <tr key={m.requestId} id={"movement-" + m.requestId}>
        <td><time dateTime={m.occurredAt}>{dateFormat.format(new Date(m.occurredAt))}</time></td>
        <td>{titles[m.kind]}{m.sourceId && <small><a href={"#movement-" + m.sourceId}>Origem: {originLabels.get(m.sourceId)}</a></small>}
          {m.kind === "internal" && <small>OS {m.orderId} · Conferência {m.receiptId}{m.actorName && <> · {m.actorName}</>}</small>}</td>
        <td>{display(m.quantity, unitCode)}</td>
        {canWrite && <td>{(m.kind === "opening" || m.kind === "receipt") && !reversed.has(m.requestId) &&
          <button type="button" disabled={!!pending} onClick={() => confirm(m)}>Estornar</button>}</td>}
      </tr>)}</tbody></table>
    </div> : <p>Sem movimentos para este material.</p>}
  </div>;
}
