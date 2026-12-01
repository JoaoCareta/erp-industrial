import React,{useEffect,useState} from "react";
import type {ModuleProps} from "../EntryForm";
import {EntryForm} from "../EntryForm";
import {useRead,useSnapshotExpiry} from "../useRead";
import {ReadError} from "../production/WorkDetails";
import {AssemblyDetail,type Capacity} from "./AssemblyDetail";
import {displayQuantity} from "../quantity";

type Product={productId:string;version:number;name:string};
type Move={id:string;partId:string;kind:string;quantity:number;reason:string;origin:string|null};
const kinds:Record<string,string>={opening:"Inventário inicial",reserve:"Reserva",release:"Liberar reserva",assembly:"Montagem",
  assembleReserved:"Montar peças reservadas",loss:"Perda confirmada",reversal:"Estorno"};
export function Planning({api,scope,canWrite,canStock,summaryOnly=false,initialVersion="",openOrder,timeZone="America/Sao_Paulo"}:ModuleProps &
  {canWrite:boolean;canStock:boolean;summaryOnly?:boolean;initialVersion?:string;openOrder?:(id:string)=>void;timeZone?:string}) {
  const products=useRead<Product[]>(api,"planning/products");
  const [version,select]=useState(initialVersion);
  const [generation,update]=useState(0);
  const [product,rev]=version.split("|");
  const capacity=useRead<Capacity>(api,version ? "planning/products/"+product+"/versions/"+rev+"/capacity" : null,generation);
  const moves=useRead<Move[]>(api,summaryOnly ? null : "planning/movements");
  const reload=()=>{update(n=>n+1);moves.reload();};
  const available=capacity.value && capacity.value!=="error" ? capacity.value : null;
  return <>{products.value==="error" ? <ReadError retry={products.reload}/> : <label>Ficha publicada<select value={version} onChange={e=>select(e.target.value)}>
    <option value="">Selecione</option>{products.value?.map(p=><option key={p.productId+p.version} value={p.productId+"|"+p.version}>{p.name} · V{p.version}</option>)}</select></label>}
    {capacity.value==="error" && <ReadError retry={capacity.reload}/>}
    {version && !capacity.value && <p role="status">Consultando componentes da ficha…</p>}
    {version && available && <><AssemblyDetail key={version} api={api} scope={scope} version={version} capacity={available} canWrite={canWrite} refresh={reload} summaryOnly={summaryOnly} openOrder={openOrder}/>
      {canWrite && !summaryOnly && <EntryForm scope={scope+".pieces"} label="Movimentar peças" fields={[
        {name:"partId",label:"Peça",options:available.parts.map(p=>({value:p.partId,label:p.name}))},
        {name:"kind",label:"Operação",options:Object.entries(kinds).filter(([k])=>k!=="reversal").map(([value,label])=>({value,label}))},
        {name:"quantity",label:"Quantidade de peças",type:"number",min:"1",step:"1"},{name:"reason",label:"Motivo",maxLength:500}]}
        submit={(id,v)=>api("planning/movements/"+id,"PUT",{...v,quantity:Number(v.quantity)})} done={reload}/>}</>}
    {moves.value==="error" ? <ReadError retry={moves.reload}/> : moves.value && <ul>{moves.value.map(m=><li key={m.id}>{kinds[m.kind]} · {m.quantity} · {m.reason}
      {canWrite && m.kind!=="reversal" && !(moves.value as Move[]).some(row=>row.origin===m.id) && <details><summary>Estornar movimento</summary>
        <EntryForm scope={scope+m.id} label="Confirmar estorno" fields={[{name:"reason",label:"Motivo do estorno",maxLength:500}]}
          submit={(id,v)=>api("planning/movements/"+id,"PUT",{...v,partId:m.partId,kind:"reversal",quantity:m.quantity,origin:m.id})} done={reload}/></details>}</li>)}</ul>}
    {canStock && <><WeeklyReplenishment api={api} timeZone={timeZone}/><Replenishment api={api}/></>}</>;
}
type Material={materialId:string;name:string;unit:string;physical:string;reserved:string;available:string;consumed:string;reorder:boolean};
function WeeklyReplenishment({api,timeZone}:Pick<ModuleProps,"api"> & {timeZone:string}) {
  const [generation,update]=useState(0);
  const week=useRead<{asOf:string;expiresAt?:string|null;rows:Material[]}>(api,"planning/weekly",generation);
  const snapshot=week.value && week.value!=="error" ? week.value : null;
  useSnapshotExpiry(snapshot,week.reload);
  useEffect(()=>{
    const refresh=()=>update(n=>n+1);
    const timer=window.setInterval(refresh,60000);
    window.addEventListener("focus",refresh);
    return ()=>{window.clearInterval(timer);window.removeEventListener("focus",refresh);};
  },[]);
  return <section className="planning-week"><header><h2>Resumo semanal de reposição</h2>
    <button type="button" onClick={week.reload}>Atualizar resumo</button></header>
    {week.value==="error" ? <ReadError retry={week.reload}/> : !week.value ? <p>Consultando consumo…</p> : <>
      <p>Últimas 168 horas · <time dateTime={week.value.asOf}>{new Date(week.value.asOf).toLocaleString("pt-BR",{timeZone})}</time></p>
      {week.value.rows.length===0 ? <p>0 materiais nesta fábrica.</p> :
        <table className="weekly-table"><thead><tr>{["Material","Físico","Reservado","Livre","Consumo"].map(label=><th key={label} scope="col">{label}</th>)}</tr></thead>
          <tbody>{week.value.rows.map(m=><tr key={m.materialId}><th scope="row"><span>{m.name}</span><small>{m.reorder ? "Repor" : "Saldo suficiente"}</small></th>
            <td data-label="Físico">{displayQuantity(m.physical,m.unit)}</td><td data-label="Reservado">{displayQuantity(m.reserved,m.unit)}</td>
            <td data-label="Livre">{displayQuantity(m.available,m.unit)}</td><td data-label="Consumo">{displayQuantity(m.consumed,m.unit)}</td>
          </tr>)}</tbody></table>}
    </>}</section>;
}
/** O simulador conserva os limites de datas editáveis da planilha. O alerta semanal usa uma janela móvel. */
function currentWeek() {
  const today = new Intl.DateTimeFormat("sv-SE",{timeZone:"America/Sao_Paulo"}).format(new Date());
  const end = new Date(today+"T00:00:00Z");
  const start = new Date(end);
  start.setUTCDate(end.getUTCDate() - end.getUTCDay());
  const localDate = (date: Date) => date.toISOString().slice(0,10);
  return {from:localDate(start),until:localDate(end)};
}
function Replenishment({api}:Pick<ModuleProps,"api">) {
  const materials=useRead<{id:string;name:string}[]>(api,"stock/materials");
  const [path,setPath]=useState<string|null>(null);
  const result=useRead<{consumed:string;physical:string;available:string;unit:string;reorder:boolean}>(api,path);
  return <section><h2>Reposição de matéria-prima</h2><form className="replenishment-form" onSubmit={e=>{e.preventDefault();
    const query=new URLSearchParams(Array.from(new FormData(e.currentTarget),([k,v])=>[k,String(v)]));
    if (!query.get("threshold")) query.delete("threshold");
    setPath("planning/replenishment?"+query);}}>
    <label>Material<select name="material" required><option value="">Selecione</option>{materials.value && materials.value!=="error" &&
      materials.value.map(m=><option key={m.id} value={m.id}>{m.name}</option>)}</select></label>
    <label>De<input name="from" defaultValue={currentWeek().from} type="date" required/></label><label>Até<input name="until" defaultValue={currentWeek().until} type="date" required/></label>
    <label>Saldo de referência<select name="basis" defaultValue="physical"><option value="available">Disponível</option><option value="physical">Físico</option></select></label>
    <label>Limite na unidade do material<input name="threshold" type="number" step="any" min="0" placeholder="Consumo do período"/></label><button type="submit">Simular reposição</button></form>
    {materials.value==="error" && <ReadError retry={materials.reload}/>}
    {result.value==="error" ? <ReadError retry={result.reload}/> : result.value && <p>Consumo no período: {result.value.consumed} {result.value.unit} · Físico: {result.value.physical} · Disponível: {result.value.available} · {result.value.reorder ? "Repor" : "Acima do limite"}</p>}</section>;
}
