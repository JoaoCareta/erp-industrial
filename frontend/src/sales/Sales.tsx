import React, {useState} from "react";
import {EntryForm,type ModuleProps} from "../EntryForm";
import {formatCents,minorUnits} from "../quantity";
import {useRead} from "../useRead";
import {ReadError} from "../production/WorkDetails";
import {ApiError} from "../ApiError";
import type {PreparedSale} from "../costs/Costs";
type Product = {productId:string; name:string; balance:{opening:number;produced:number;sold:number;physical:number;reserved:number;available:number;returned:number}};
type Sale = {id:string;productId:string;date:string;channel:string;channelId?:string|null;referencePrice?:string|null;quantity:number;unitPrice:string|null;total:string|null;
  status:"confirmed"|"shipped"|"cancelled"|"legacy";shipped:number;adjusted:number;inspected:number};
type Dispatch = {id:string;date:string;quantity:number;adjusted:number;inspected:number};
const money = (value:string) => "R$ "+formatCents(minorUnits(value));
const statuses={confirmed:"Confirmada",shipped:"Expedida",cancelled:"Cancelada",legacy:"Venda histórica"};

type DraftProps={initialDraft?:PreparedSale;onDraftConsumed?:()=>void};
export function Sales({api,scope,canSell,canOpen,initialId,initialDispatch,initialDraft,onDraftConsumed}:ModuleProps & DraftProps & {canSell:boolean;canOpen:boolean;initialId?:string;initialDispatch?:string}) {
  const products = useRead<Product[]>(api,"sales/products");
  const sales = useRead<Sale[]>(api,"sales");
  const [query,filter] = useState("");
  const [selected,select] = useState(initialId);
  const refresh=()=>{products.reload();sales.reload();};
  if(products.value==="error" || sales.value==="error") return <ReadError retry={refresh}/>;
  if(!products.value || !sales.value) return <p>Consultando vendas…</p>;
  const options=products.value.map(p=>({value:p.productId,label:p.name}));
  const product={name:"productId",label:"Produto",options};
  const names=new Map(products.value.map(p=>[p.productId,p.name]));
  const detail=sales.value.find(s=>s.id===selected);
  return <><div className="industrial-table"><table><caption>Estoque de acabados</caption><thead><tr>
    {["Produto","Inicial","Produzido líquido","Expedido","Devolvido aproveitável","Físico","Reservado à venda","Disponível"].map(h=><th key={h}>{h}</th>)}</tr></thead>
    <tbody>{products.value.map(p=><tr key={p.productId}><th>{p.name}</th><td>{p.balance.opening}</td><td>{p.balance.produced}</td>
      <td>{p.balance.sold}</td><td>{p.balance.returned}</td><td>{p.balance.physical}</td><td>{p.balance.reserved}</td>
      <td>{p.balance.available}</td></tr>)}</tbody></table></div>
    {canSell && <RegisterSale api={api} scope={scope+".sale"} products={options} initialDraft={initialDraft}
      onDraftConsumed={onDraftConsumed} refresh={refresh}/>}
    {canOpen && <details><summary>Inventário inicial de acabados</summary><EntryForm scope={scope+".opening"} label="Registrar inventário"
      fields={[{...product,label:"Produto do inventário"},{name:"quantity",label:"Saldo inicial",type:"number",min:"0",step:"1"}]}
      submit={(id,v)=>api("sales/products/"+encodeURIComponent(v.productId)+"/opening/"+id,"PUT",{quantity:Number(v.quantity)})} done={refresh}/></details>}
    <h2>Histórico de vendas</h2><label>Filtrar por produto, canal ou data<input value={query} onChange={e=>filter(e.target.value)}/></label>
    <ul>{sales.value.filter(s=>[names.get(s.productId),s.date,s.channel].join(" ").toLocaleLowerCase().includes(query.toLocaleLowerCase())).map(s=>
      <li key={s.id}><button type="button" aria-pressed={s.id===selected} onClick={()=>select(s.id)}>
        {s.date} · {names.get(s.productId)} · {s.channel} · {s.quantity}{s.unitPrice!=null && s.total!=null ? <> × {money(s.unitPrice)} = {money(s.total)}</> : " kits"}</button></li>)}</ul>
    {detail && <section aria-label="Venda selecionada"><h2>{names.get(detail.productId)} · {statuses[detail.status]}</h2>
      <p>{detail.channel} · {detail.date} · {detail.quantity} kits{detail.total!=null && <> · {money(detail.total)}</>}</p>
      {detail.referencePrice!=null && detail.unitPrice!=null && <p>Preço de referência por unidade {money(detail.referencePrice)} · Preço final por unidade {money(detail.unitPrice)}</p>}
      {detail.status==="legacy" ? <p>Saída física registrada no histórico. A data de expedição não foi informada.</p> :
        <SaleOperations key={detail.id} api={api} scope={scope+"."+detail.id} sale={detail} initialDispatch={detail.id===initialId ? initialDispatch : undefined} canSell={canSell} canInspect={canOpen} refresh={refresh}/>}</section>}
  </>;
}

/** Freeze the channel and price snapshot when the operator confirms. Retries replay that snapshot even after a channel change. */
function RegisterSale({api,scope,products,initialDraft,onDraftConsumed,refresh}:ModuleProps & DraftProps & {
  products:{value:string;label:string}[];refresh:()=>void;
}) {
  const channels=useRead<{id:string;name:string}[]>(api,"sales/channels");
  if(channels.value==="error")return <ReadError message="Não foi possível carregar os canais de venda." retry={channels.reload}/>;
  if(!channels.value)return <p>Consultando canais de venda…</p>;
  const active=channels.value;
  const draft=initialDraft && products.some(p=>p.value===initialDraft.productId) && active.some(c=>c.id===initialDraft.channelId)
    ? initialDraft : undefined;
  const referenceFor=(values:Record<string,string>)=>draft && (values.productId ?? draft.productId)===draft.productId &&
    (values.channel ?? draft.channelId)===draft.channelId ? draft.referencePrice : null;
  return <>{!active.length && <p>Habilite um canal de venda em Custos e preços para registrar novas vendas.</p>}
    <EntryForm scope={scope} label="Registrar venda" fields={[
      {name:"productId",label:"Produto",options:products,defaultValue:draft?.productId},
      {name:"date",label:"Data",type:"date"},
      {name:"channel",label:"Canal",options:active.map(c=>({value:c.id,label:c.name})),defaultValue:draft?.channelId},
      {name:"quantity",label:"Quantidade",type:"number",min:"1",step:"1"},
      {name:"unitPrice",label:"Preço unitário (R$)",type:"number",min:"0",step:"0.01",defaultValue:draft?.unitPrice,clearWhen:["productId","channel"]}]}
      capture={values=>{
        const channel=active.find(c=>c.id===values.channel);
        if(!channel)throw new ApiError(400);
        const payload={...values,channel:channel.name,channelId:channel.id};
        const referencePrice=referenceFor(values);
        return referencePrice!=null ? {...payload,referencePrice} : payload;
      }}
      preview={(values,submitted)=>{
        const reference=submitted ? submitted.referencePrice : referenceFor(values);
        return reference!=null ? "Preço de referência por unidade "+money(reference) : "";
      }}
      submit={(id,v)=>api("sales/"+id,"PUT",{...v,quantity:Number(v.quantity)})}
      draftKey={initialDraft && JSON.stringify([initialDraft.productId,initialDraft.channelId,initialDraft.unitPrice,initialDraft.referencePrice])}
      onDraftConfirmed={onDraftConsumed} done={refresh}/>
  </>;
}

function SaleOperations({api,scope,sale,canSell,canInspect,refresh,initialDispatch}:ModuleProps & {
  sale:Sale;canSell:boolean;canInspect:boolean;refresh:()=>void;initialDispatch?:string;
}) {
  const path="sales/"+encodeURIComponent(sale.id);
  const shipments=useRead<Dispatch[]>(api,path+"/dispatches");
  const [active,select]=useState(initialDispatch ?? "");
  const form=(name:string,label:string,min="0",max?:number)=>({name,label,type:"number" as const,min,step:"1",max:max?.toString()});
  const date=(label:string)=>({name:"date",label,type:"date" as const});
  const reason=(label:string)=>({name:"reason",label,maxLength:500});
  if(shipments.value==="error") return <ReadError retry={shipments.reload}/>;
  if(!shipments.value) return <p>Consultando expedições…</p>;
  const dispatch=shipments.value.find(d=>d.id===active) ?? shipments.value[0];
  const remaining=sale.quantity-sale.shipped;
  const done=()=>{shipments.reload();refresh();};
  return <>
    {canSell && sale.status==="confirmed" && <><EntryForm scope={scope+".ship"} label="Registrar expedição"
      fields={[date("Data da expedição"),form("quantity","Kits a expedir","1",remaining)]}
      submit={(id,v)=>api(path+"/dispatches/"+id,"PUT",{date:v.date,quantity:Number(v.quantity)})} done={done}/>
      {sale.shipped===0 && <details><summary>Cancelar venda antes da expedição</summary>
        <EntryForm scope={scope+".cancel"} label="Confirmar cancelamento" fields={[date("Data do cancelamento")]}
          submit={(_,v)=>api(path+"/cancellation","PUT",v)} done={done}/></details>}</>}
    {dispatch && <><label>Expedição<select value={dispatch.id} onChange={e=>select(e.target.value)}>
      {shipments.value.map(d=><option value={d.id} key={d.id}>{d.date} · {d.quantity} kits · {d.id}</option>)}</select></label>
      <p>{dispatch.quantity} expedidos · {dispatch.adjusted} estornados · {dispatch.inspected} inspecionados</p>
      {canSell && dispatch.adjusted<dispatch.quantity && <details><summary>Estorno comercial</summary>
        <EntryForm key={dispatch.id} scope={scope+".adjust."+dispatch.id} label="Reconhecer estorno"
          fields={[date("Data do estorno"),form("quantity","Kits estornados","1",dispatch.quantity-dispatch.adjusted),reason("Motivo do estorno")]}
          submit={(id,v)=>api(path+"/dispatches/"+dispatch.id+"/adjustments/"+id,"PUT",{...v,quantity:Number(v.quantity)})} done={done}/></details>}
      {canInspect && dispatch.inspected<dispatch.quantity && <details><summary>Inspeção física da devolução</summary>
        <EntryForm key={dispatch.id} scope={scope+".inspect."+dispatch.id} label="Registrar inspeção"
          fields={[date("Data da inspeção"),form("good","Aproveitáveis"),form("damaged","Avariados"),reason("Motivo da inspeção")]}
          submit={(id,v)=>api(path+"/dispatches/"+dispatch.id+"/inspections/"+id,"PUT",{...v,good:Number(v.good),damaged:Number(v.damaged)})} done={done}/></details>}</>}
  </>;
}
