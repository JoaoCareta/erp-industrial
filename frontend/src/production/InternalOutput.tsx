import React from "react";
import type {RequestApi} from "../Workspace";
import {EntryForm} from "../EntryForm";
import {displayQuantity,formatCents,minorUnits} from "../quantity";
import {useRead} from "../useRead";
import {ReadError} from "./WorkDetails";
import {dateFormat} from "./execution";

export type OutputMaterial = {materialId:string;materialCode:string;materialName:string;unitId:string;unitCode:string};
type Checked = {received:number;remaining:number;lost:number;stock:number};
type Line = {id:string;quantity:number;lost:number;actor:string;receivedAt:string};
type Valuation = {estimatedUnitCost:string|null;estimateSource:string|null;finalTotal:string|null;finalUnitCost:string|null;
  provisionalValue:string;remainingQuantity:string;remainingValue:string;adjustment:string;lossValue:string;
  consumptions:{orderId:string;reportId:string;movementId:string;quantity:string;value:string;adjustment:string}[]};
const money = (value:string) => "R$ "+formatCents(minorUnits(value));

export function InternalReceipt({api,path,scope,output,canReceive,refresh}: {
  api:RequestApi;path:string;scope:string;output:OutputMaterial;canReceive:boolean;refresh:()=>void;
}) {
  const balance=useRead<Checked>(api,path+"/finished-receipts");
  const lines=useRead<Line[]>(api,path+"/receipt-lines");
  const reload=()=>{balance.reload();lines.reload();refresh();};
  return <section className="internal-output no-print">
    <h2>Conferência do intermediário</h2><p>{output.materialCode} · {output.materialName} ({output.unitCode})</p>
    {lines.value==="error" || balance.value==="error" ? <ReadError retry={reload}/> :
      !balance.value || !lines.value ? <p role="status">Consultando conferências…</p> : <>
        <dl className="order-log">
          <div><dt>Aprovadas</dt><dd>{displayQuantity(String(balance.value.received),output.unitCode)}</dd></div>
          <div><dt>Perdas</dt><dd>{displayQuantity(String(balance.value.lost),output.unitCode)}</dd></div>
          <div><dt>Restantes no lote</dt><dd>{displayQuantity(String(balance.value.remaining),output.unitCode)}</dd></div>
          <div><dt>Disponível na fábrica</dt><dd>{displayQuantity(String(balance.value.stock),output.unitCode)}</dd></div>
        </dl>
        {canReceive && balance.value.remaining>0 && <EntryForm scope={scope+".internal"} label="Confirmar conferência"
          fields={[{name:"quantity",label:"Unidades aprovadas",type:"number",min:"0",max:String(balance.value.remaining),step:"1"},
            {name:"lost",label:"Unidades com avaria",type:"number",min:"0",max:String(balance.value.remaining),step:"1",defaultValue:"0"}]}
          submit={(key,v)=>api(path+"/finished-receipts/"+key,"PUT",{quantity:Number(v.quantity),lost:Number(v.lost)})} done={reload}/>}
        {lines.value.length>0 && <details><summary>Conferências registradas</summary><ul>{lines.value.map(l=><li key={l.id}>
          <time dateTime={l.receivedAt}>{dateFormat.format(new Date(l.receivedAt))}</time> · {l.actor} · {l.quantity} aprovadas · {l.lost} perdas · {l.id}
        </li>)}</ul></details>}
      </>}
  </section>;
}

/** A diferença do fechamento alcança os consumos já vinculados e o valor do saldo remanescente. */
export function InternalCosts({api,id,scope,output,canEstimate,revision}: {
  api:RequestApi;id:string;scope:string;output:OutputMaterial;canEstimate:boolean;revision:number;
}) {
  const path="costs/internal-orders/"+encodeURIComponent(id);
  const result=useRead<Valuation>(api,path,revision);
  const cost=result.value;
  return <section className="internal-output no-print"><h2>Custeio da produção interna</h2>
    {cost==="error" ? <ReadError retry={result.reload}/> : !cost ? <p role="status">Consultando custos…</p> :
      cost.estimatedUnitCost===null ? <>
        <p>Estimativa aguardando registro.</p>
        {canEstimate && <EntryForm scope={scope+".estimate"} label="Registrar estimativa"
          fields={[{name:"unitCost",label:"Custo provisório por unidade (R$)",type:"number",min:"0",step:"0.000001"},
            {name:"source",label:"Origem da estimativa",maxLength:500}]} submit={(_,v)=>api(path+"/estimate","PUT",v)} done={result.reload}/>}
      </> : <>
        <dl className="order-log">
          <div><dt>Origem da estimativa</dt><dd>{cost.estimateSource}</dd></div>
          <div><dt>Estimativa por {output.unitCode}</dt><dd>R$ {displayQuantity(cost.estimatedUnitCost,"").trim()}</dd></div>
          <div><dt>Valor provisório das entradas</dt><dd>{money(cost.provisionalValue)}</dd></div>
          {cost.finalTotal!==null && <>
            <div><dt>Custo total apurado</dt><dd>{money(cost.finalTotal)}</dd></div>
            {cost.finalUnitCost!==null && <div><dt>Custo final por {output.unitCode}</dt><dd>R$ {displayQuantity(cost.finalUnitCost,"").trim()}</dd></div>}
            <div><dt>Diferença no encerramento</dt><dd>{money(cost.adjustment)}</dd></div>
            {minorUnits(cost.lossValue)!==0n && <div><dt>Custo das perdas</dt><dd>{money(cost.lossValue)}</dd></div>}
          </>}
          <div><dt>Valor em estoque · {displayQuantity(cost.remainingQuantity,output.unitCode)}</dt><dd>{money(cost.remainingValue)}</dd></div>
        </dl>
        {cost.consumptions.length>0 && <details><summary>Custos dos consumos vinculados</summary>
          <ul>{cost.consumptions.map(c=><li key={c.movementId}>OS {c.orderId} · Apontamento {c.reportId}
            {" · "+displayQuantity(c.quantity,output.unitCode)+" · "+money(c.value)+" · Ajuste "+money(c.adjustment)}</li>)}</ul></details>}
      </>}
  </section>;
}
