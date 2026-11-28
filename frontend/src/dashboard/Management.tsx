import React from "react";
import {formatCents,minorUnits} from "../quantity";
import type {RequestApi} from "../Workspace";
import {ReadError} from "../production/WorkDetails";
import {useRead} from "../useRead";

type Posting = {id:string; sourceId:string; dispatchId:string|null; kind:"shipment"|"adjustment"|"release"; date:string; label:string; quantity:number; unitPrice:string; amount:string};
const kinds = {shipment:"Expedição",adjustment:"Estorno comercial",release:"Liberação do lote"};
const money = (amount:string) => "R$ "+formatCents(minorUnits(amount));

export function Management({api,metric,query,refresh,open}:{api:RequestApi;metric:"sales"|"outsourcing";query:string;refresh:number;open:(page:string,id:string,dispatchId?:string)=>void}) {
  const result=useRead<{total:string;entries:Posting[]}>(api,"dashboard/management/"+metric+"?"+query,refresh);
  const sales=metric==="sales";
  const title=sales ? "Valor das vendas expedidas" : "Valor liberado a terceiros";
  return <section className="shift-block" aria-label={title}><h3>{title}</h3>
    {result.value==="error" ? <ReadError retry={result.reload} message="Falha ao atualizar os lançamentos deste indicador."/> : !result.value ? <p>Consultando valores…</p> :
      <details><summary>Total líquido · {money(result.value.total)}</summary>
        <p>{sales ? "Expedições pela data de saída e estornos pela data de reconhecimento." : "Valor integral na data da entrega que completa o lote."}</p>
        {result.value.entries.length ? <ul>{result.value.entries.map(e=><li key={e.sourceId+e.dispatchId+e.kind+e.id}>
          <time dateTime={e.date}>{e.date}</time> · {kinds[e.kind]} · {e.quantity} × {money(e.unitPrice)} · <strong>{money(e.amount)}</strong>
          <button onClick={()=>sales ? open("Vendas",e.sourceId,e.dispatchId ?? undefined) : open("Terceiros",e.sourceId)}>{e.label}</button>
        </li>)}</ul> : <p>Sem lançamentos no período.</p>}
      </details>}
  </section>;
}
