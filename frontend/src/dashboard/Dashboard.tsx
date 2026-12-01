import React,{useCallback,useEffect,useState} from "react";
import type {RequestApi} from "../Workspace";
import {formatCents,minorUnits} from "../quantity";
import {useRead} from "../useRead";
import {ReadError} from "../production/WorkDetails";
import {CurrentSituation} from "./CurrentSituation";
import {Management} from "./Management";
import {useDashboardChanges} from "./useDashboardChanges";
import "./dashboard.css";

type ShiftEvent={kind:string; sourceId:string; recordId:string; orderId:string|null; label:string; date:string; quantity:string; unit:string};
const labels:Record<string,string>={order:"Ordens criadas",stage:"Peças apontadas nas etapas",finished:"Kits conferidos líquidos",sale:"Kits vendidos",purchase:"Compras líquidas (R$)"};
const grants:Record<string,string>={order:"production.read",stage:"production.read",finished:"production.read",sale:"sales.read",purchase:"purchases.read"};
type Open=(page:string,id?:string,dispatchId?:string)=>void;

export function Dashboard({api,actions,open,timeZone="America/Sao_Paulo",managed=false}:{api:RequestApi;actions:string[];open:Open;timeZone?:string;managed?:boolean}) {
  const today=new Intl.DateTimeFormat("sv-SE",{timeZone}).format(new Date());
  const [from,setFrom]=useState(today);
  const [until,setUntil]=useState(today);
  const [refresh,setRefresh]=useState(0);
  const update=useCallback(()=>setRefresh(value=>value+1),[]);
  const whole = !managed || actions.includes("dashboard.unit");
  useDashboardChanges(api,update,whole);
  useEffect(()=>{
    const visible=()=>{if(document.visibilityState==="visible") update();};
    const timer=window.setInterval(visible,30_000);
    window.addEventListener("focus",visible);
    document.addEventListener("visibilitychange",visible);
    return ()=>{
      window.clearInterval(timer);
      window.removeEventListener("focus",visible);
      document.removeEventListener("visibilitychange",visible);
    };
  },[]);
  const valid=Boolean(from && until && from<=until);
  const query=new URLSearchParams({from,until}).toString();
  const result=useRead<ShiftEvent[]>(api,valid ? "dashboard?"+query : null,refresh);
  const metrics=(["sales","outsourcing"] as const).filter(key=>actions.includes("dashboard.management") && actions.includes(key+".read") &&
    (!managed || whole && actions.includes(key+".unit") && actions.includes("dashboard.data."+(key==="sales"?"prices":"costs"))));
  function showKind(kind:string) {
    if(!managed) return actions.includes(grants[kind]);
    if(kind==="stage") return actions.includes("board.open");
    if(kind==="purchase") return whole && actions.includes("purchases.unit") && actions.includes("dashboard.data.prices");
    return whole && actions.includes(kind==="sale"?"sales.unit":"orders.unit");
  }
  const sources=managed ? [
    ...(actions.includes("board.open")?["production.read"]:[]),
    ...["planning","stock","outsourcing"].filter(key=>whole && actions.includes(key+".unit")).map(key=>key+".read")
  ] : actions;
  return <div className="shift-dashboard">
    <div className="shift-title"><h2>Situação atual</h2><button onClick={update}>Atualizar painel</button></div>
    <CurrentSituation api={api} actions={sources} open={open} refresh={refresh} timeZone={timeZone}/>
    <h2>Movimentos do período</h2>
    <div className="shift-dates">
      <label>Início do período<input type="date" value={from} onInput={e=>setFrom(e.currentTarget.value)} onChange={e=>setFrom(e.target.value)}/></label>
      <label>Fim do período<input type="date" value={until} onInput={e=>setUntil(e.currentTarget.value)} onChange={e=>setUntil(e.target.value)}/></label>
      <span>Calendário da fábrica · {timeZone}</span>
    </div>
    {!valid ? <p>Confira as datas do período.</p> : <>
      {result.value==="error" ? <ReadError retry={result.reload} message="Falha ao atualizar os movimentos do período."/> : !result.value ? <p>Consultando indicadores…</p> :
        <div className="shift-events">{Object.entries(labels).filter(([key])=>showKind(key)).map(([kind,label])=>{
          const rows=(result.value as ShiftEvent[]).filter(e=>e.kind===kind);
          const total=kind==="purchase" ? formatCents(rows.reduce((sum,e)=>sum+minorUnits(e.quantity),0n)) :
            rows.reduce((sum,e)=>sum+BigInt(e.quantity),0n).toLocaleString("pt-BR");
          return <details key={kind}><summary>{label} · {total}{kind==="sale" && " · data da venda"}</summary>
            {kind==="sale" && <p>Quantidade bruta dos pedidos pela data da venda registrada, inclusive pedidos cancelados.</p>}
            {rows.length ? <ul>{rows.map(e=><li key={e.sourceId}>
              <time dateTime={e.date}>{e.date.includes("T") ? new Intl.DateTimeFormat("pt-BR",{timeZone,dateStyle:"short",timeStyle:"short"}).format(new Date(e.date)) : e.date}</time>
              {" · "}{e.label} · {e.quantity} {e.unit}
              {e.orderId ? <button onClick={()=>open("Ordens de produção",e.orderId!)}>Abrir OS</button> :
                <button onClick={()=>open(kind==="sale" ? "Vendas" : "Compras",e.recordId ?? e.sourceId)}>Abrir {kind==="sale" ? "venda" : "compra"}</button>}
            </li>)}</ul> : <p>Sem movimentos no período.</p>}</details>;
        })}</div>}
      {metrics.length>0 && <><h2>Gestão</h2><div className="shift-grid">{metrics.map(metric=>
        <Management key={metric} api={api} metric={metric} query={query} refresh={refresh} open={open}/>)}</div></>}
    </>}
  </div>;
}
