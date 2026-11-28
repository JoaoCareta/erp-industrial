import React, {type ReactNode} from "react";
import type {RequestApi} from "../Workspace";
import {displayQuantity} from "../quantity";
import {orderNumber,stageFilter} from "../production/execution";
import {ReadError} from "../production/WorkDetails";
import {useRead,useSnapshotExpiry} from "../useRead";

type Snapshot<T> = {asOf:string; expiresAt?:string|null; rows:T[]};
type Material = {materialId:string; name:string; unit:string; physical:string; reserved:string; available:string; consumed:string};
type Stage = {stage:string|null; cardCount:number; quantity:string};
type Capacity = {productId:string; productName:string; version:number; kits:number; limitingParts:string[]};
type Lot = {shipmentId:string; lotNumber:number; orderNumber:number; quantity:number; pending:number};
type Service = {partner:string; unit:string; openLots:number; pending:number; lots:Lot[]};
type Props = {api:RequestApi; actions:string[]; refresh:number; timeZone:string; open:(page:string,id:string)=>void};

function Block<T>({title, source, empty, api, refresh, timeZone, children}: Pick<Props,"api"|"refresh"|"timeZone"> & {
  title:string; source:string; empty:string; children:(rows:T[])=>ReactNode;
}) {
  const result=useRead<Snapshot<T>>(api,"dashboard/current/"+source,refresh);
  const value=result.value;
  useSnapshotExpiry(value==="error" ? null : value,result.reload);
  return <section className={"shift-block shift-"+source} aria-label={title}>
    <h3>{title}</h3>
    {value==="error" ? <ReadError retry={result.reload} message={"Falha ao atualizar "+title.toLocaleLowerCase("pt-BR")+"."}/> : value===null ? <p role="status">Consultando…</p> : <>
      <p className="shift-stamp">Última atualização <time dateTime={value.asOf}>{new Intl.DateTimeFormat("pt-BR",{
        timeZone, dateStyle:"short", timeStyle:"medium"
      }).format(new Date(value.asOf))}</time></p>
      {value.rows.length ? children(value.rows) : <p>{empty}</p>}
    </>}
  </section>;
}

type TableRow = {id:string; cells:ReactNode[]};
function Grid({columns,rows}:{columns:string[];rows:TableRow[]}) {
  return <table className="shift-table"><thead><tr>{columns.map(label=><th scope="col" key={label}>{label}</th>)}</tr></thead>
    <tbody>{rows.map(row=><tr key={row.id}>{row.cells.map((cell,i)=><td key={columns[i]} data-label={columns[i]}>{cell}</td>)}</tr>)}</tbody></table>;
}

export function CurrentSituation({api,actions,refresh,timeZone,open}:Props) {
  const shared={api,refresh,timeZone};
  return <div className="shift-grid">
    {actions.includes("planning.read") && actions.includes("stock.read") &&
      <Block<Material> {...shared} title="Materiais a repor" source="materials" empty="0 materiais a repor.">
        {rows=><Grid columns={["Material","Físico","Reservado","Livre","Consumo em 168 h"]} rows={rows.map(m=>({
          id:m.materialId,cells:[<button key="material" onClick={()=>open("Estoque",m.materialId)}>{m.name}</button>,
            ...[m.physical,m.reserved,m.available,m.consumed].map(n=>displayQuantity(n,m.unit))]
        }))}/>}
      </Block>}
    {actions.includes("production.read") &&
      <Block<Stage> {...shared} title="Produção por etapa" source="stages" empty="0 etapas com ordens liberadas.">
        {rows=><Grid columns={["Etapa","Cartões","Peças"]} rows={rows.map(s=>({
          id:JSON.stringify(s.stage),cells:[<button key="stage" onClick={()=>open("Kanban",stageFilter(s.stage))}>{s.stage ?? "Concluídas"}</button>,s.cardCount,BigInt(s.quantity).toLocaleString("pt-BR")]
        }))}/>}
      </Block>}
    {actions.includes("planning.read") &&
      <Block<Capacity> {...shared} title="Capacidade de montagem" source="assembly" empty="0 fichas de montagem.">
        {rows=><><Grid columns={["Produto e ficha","Kits","Componente limitante"]} rows={rows.map(r=>({
          id:r.productId+"|"+r.version,cells:[<button key="product" onClick={()=>open("Planejamento",r.productId+"|"+r.version)}>{r.productName} · V{r.version}</button>,r.kits,r.limitingParts.join(", ") || "—"]
        }))}/><p className="shift-note">Cada capacidade considera o uso do estoque livre pelo produto selecionado.</p></>}
      </Block>}
    {actions.includes("outsourcing.read") &&
      <Block<Service> {...shared} title="Serviços de terceiros" source="outsourcing" empty="0 lotes em aberto.">
        {rows=><Grid columns={["Terceiro e lotes","Lotes abertos","A entregar"]} rows={rows.map(r=>({
          id:JSON.stringify([r.partner,r.unit]),cells:[<details key="lots"><summary>{r.partner}</summary><ul>{r.lots.map(l=>
            <li key={l.shipmentId}><button onClick={()=>open("Terceiros",l.shipmentId)}>Lote {l.lotNumber} · {orderNumber(l.orderNumber)}</button>
              <small>{l.pending} de {l.quantity} {r.unit}{l.quantity!==1 && "s"} a entregar</small></li>)}</ul></details>,r.openLots,r.pending+" "+r.unit+(r.pending===1 ? "" : "s")]
        }))}/>}
      </Block>}
  </div>;
}
