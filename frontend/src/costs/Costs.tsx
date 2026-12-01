import React,{useRef,useState} from "react";
import type {RequestApi} from "../Workspace";
import {useRead} from "../useRead";
import {ReadError} from "../production/WorkDetails";
import {minorUnits} from "../quantity";
import {ChannelSettings} from "./ChannelEditors";
import {ChannelPricing} from "./ChannelPricing";
import {currency,percent,rateLabels,rateKeys,type CostFields,type Channel,type CostInputs,type PreparedSale,type Quote,type WriteChannel} from "./pricing";
import "./costs.css";

export type {PreparedSale} from "./pricing";
type Props={api:RequestApi;canManage?:boolean;canSimulate?:boolean;onPrepareSale?:(draft:PreparedSale)=>void};
type Product={productId:string;name:string;version:number;visibleFields?:CostFields};

export function Costs({api,canManage=false,canSimulate=true,onPrepareSale}:Props) {
  const products=useRead<Product[]>(api,"costs/products");
  const [selection,select]=useState("");
  const product=Array.isArray(products.value)?products.value.find(p=>p.productId+"|"+p.version===selection):undefined;
  return <div className="cost-ficha">{products.value==="error"?<ReadError message="Não foi possível carregar os produtos." retry={products.reload}/>:
    <label>Produto e versão<select value={selection} onChange={e=>select(e.target.value)}><option value="">Selecione</option>
      {products.value?.map(p=><option key={p.productId+"|"+p.version} value={p.productId+"|"+p.version}>{p.name} · V{p.version}</option>)}</select></label>}
    <ProductSheet key={selection} api={api} product={product} canManage={canManage} canSimulate={canSimulate} onPrepareSale={onPrepareSale}/>
  </div>;
}

function ProductSheet({api,product,canManage=false,canSimulate=true,onPrepareSale}:Props & {product?:Product}) {
  const [tab,setTab]=useState<"cost"|"price">("cost");
  const [settings,configure]=useState(false);
  const [requested,requestChannels]=useState(false);
  const [cost,setCost]=useState<{quote:Quote;inputs:CostInputs}|null>(null);
  const [busy,setBusy]=useState(false);
  const locked=useRef(false);
  const fields=product?.visibleFields;
  const canSeeCosts=fields?.costs!==false;
  const channelsPath=product?"costs/channels?productId="+encodeURIComponent(product.productId):"costs/channels";
  const channels=useRead<Channel[]>(api,requested?channelsPath:null);
  const partial=Array.isArray(channels.value) && channels.value.some(channel=>{
    const visible=channel.visibleFields;
    return visible && !(visible.costs && visible.prices && visible.margin);
  });
  const base=product?"costs/products/"+encodeURIComponent(product.productId)+"/versions/"+product.version:"";
  const write:WriteChannel=async(id,patch,productSetting=false)=>{
    if(locked.current || !Array.isArray(channels.value))throw Error("Canal indisponível");
    locked.current=true;setBusy(true);
    try {
      const path=(productSetting?"costs/products/"+encodeURIComponent(product!.productId)+"/channels/":"costs/channels/")+encodeURIComponent(id);
      const saved=await api<Channel>(path,"PATCH",patch);
      const previous=channels.value.find(c=>c.id===id);
      const updated=previous && !productSetting?{...saved,ref:previous.ref,fixedOverride:previous.fixedOverride}:saved;
      channels.setValue(previous?channels.value.map(c=>c.id===id?updated:c):[...channels.value,updated]);
    } finally {locked.current=false;setBusy(false);}
  };
  const loadState=channels.value==="error"?<ReadError retry={channels.reload} message="Não foi possível carregar os canais de venda."/>:!channels.value?<p>Consultando canais…</p>:null;
  return <>
    {canManage && <button className="configure-channels" type="button" aria-expanded={settings} disabled={busy} onClick={()=>{requestChannels(true);configure(!settings);}}>
      {settings?"Voltar à ficha":"Configurar canais"}</button>}
    <div hidden={settings}>
      {product && <><div className="cost-tabs" role="group" aria-label="Seções da ficha">
        <button type="button" aria-pressed={tab==="cost"} onClick={()=>setTab("cost")}>{canSeeCosts?"Custo do produto":"Roteiro do produto"}</button>
        <button type="button" aria-pressed={tab==="price"} onClick={()=>{requestChannels(true);setTab("price");}}>Preços por canal</button>
      </div>
      <div hidden={tab!=="cost"}>{canSeeCosts && canSimulate ? <CostForm api={api} base={base} quote={cost?.quote??null} onCost={setCost}/> :
        <ProductRoute api={api} base={base}/>}</div>
      <div hidden={tab!=="price"}>{loadState}{Array.isArray(channels.value) && (partial ? <VisibleChannels channels={channels.value}/> : <ChannelPricing api={api} channels={channels.value} write={write}
        productId={product.productId} productName={product.name} direct={cost?.quote.direct??null} inputs={cost?.inputs??null}
        base={base} canManage={canManage} busy={busy} onPrepareSale={onPrepareSale}/>)}</div></>}
    </div>
    {settings&&<div className="cost-config">{loadState}{Array.isArray(channels.value) && (partial ? <VisibleChannels channels={channels.value}/> : <ChannelSettings channels={channels.value} write={write} busy={busy}/>)}</div>}
  </>;
}

/** A partially visible channel has no derived net or margin based on hidden inputs. */
function VisibleChannels({channels}:{channels:Channel[]}) {
  return <section><h3>Canais de venda</h3>{channels.filter(c=>c.active).map(channel=><article key={channel.id}>
    <h4>{channel.name}</h4><dl>
      {channel.visibleFields?.prices && channel.ref!=null && <div><dt>Preço de referência</dt><dd>{currency(channel.ref)}</dd></div>}
      {channel.visibleFields?.margin && rateKeys.map(key=>{
        const amount=channel.rates[key];
        return amount!=null && <div key={key}><dt>{rateLabels[key]}</dt><dd>{key==="fixed"?currency(amount):percent(amount)}</dd></div>;
      })}
      {channel.visibleFields?.margin && channel.fixedOverride!=null && <div><dt>Taxa fixa do produto</dt><dd>{currency(channel.fixedOverride)}</dd></div>}
    </dl></article>)}{!channels.some(c=>c.active) && <p>Nenhum canal ativo.</p>}</section>;
}

function ProductRoute({api,base}:{api:RequestApi;base:string}) {
  const stages=useRead<string[]>(api,base+"/stages");
  if(stages.value==="error")return <ReadError retry={stages.reload} message="Não foi possível carregar o roteiro."/>;
  if(!stages.value)return <p>Consultando roteiro…</p>;
  return <section><h3>Roteiro do produto</h3><ol>{stages.value.map(stage=><li key={stage}>{stage}</li>)}</ol></section>;
}

function CostForm({api,base,quote,onCost}:{api:RequestApi;base:string;quote:Quote|null;onCost:(value:{inputs:CostInputs;quote:Quote}|null)=>void}) {
  const stages=useRead<string[]>(api,base+"/stages");
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState(false);
  if(stages.value==="error")return <ReadError retry={stages.reload} message="Não foi possível carregar o roteiro."/>;
  if(!stages.value)return <p>Consultando roteiro…</p>;
  const names=stages.value;
  return <><form onChange={()=>{onCost(null);setError(false);}} onSubmit={async e=>{
    e.preventDefault();const data=new FormData(e.currentTarget);
    const inputs={method:String(data.get("method")),external:String(data.get("external")),stages:names.map((name,i)=>({name,rate:String(data.get("r"+i))}))};
    setBusy(true);setError(false);onCost(null);
    try {const value=await api<Quote>(base+"/simulation","POST",inputs);onCost({inputs,quote:value});}
    catch {setError(true);} finally {setBusy(false);}
  }}><fieldset disabled={busy}><legend>Custo por kit</legend>
    <label>Custo dos materiais<select name="method"><option value="average">Média ponderada</option><option value="last">Última compra</option></select></label>
    {names.map((name,i)=><fieldset key={name}><legend>{name}</legend><label>R$/hora em {name}<input name={"r"+i} type="number" min="0" step="0.000001" required/></label></fieldset>)}
    <div className="row pricing-fields"><label>Serviço externo por kit (R$)<input name="external" type="number" min="0" step="0.000001" defaultValue="0" required/></label>
      <button type="submit">Calcular custo</button></div></fieldset></form>
    {error&&<p role="alert">Não foi possível calcular o custo. Confira os valores e tente novamente.</p>}
    {quote && <section><h2>Custo direto por kit</h2><strong className="price-result">{quote.direct===null?"Pendente":currency(minorUnits(quote.direct))}</strong>
      <ul>{quote.materials.map((m,i)=><li key={i}>{m.name} · {m.quantity} {m.unit} × {m.unitCost??"sem compra"} = {m.amount??"pendente"}</li>)}
      {quote.stages.map(s=><li key={s.name}>{s.name} · {s.minutes} min × R$ {s.rate}/h ÷ 60 = R$ {s.amount}</li>)}</ul>
      <p>Materiais: {quote.materialTotal??"pendente"} · Mão de obra: {quote.labor} · Serviço externo: {quote.external}</p>
      <p>Os totais somam os valores antes do arredondamento para centavos.</p></section>}
  </>;
}
