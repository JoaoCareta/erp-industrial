import React,{useEffect,useRef,useState} from "react";
import {EntryForm,type ModuleProps} from "../EntryForm";
import {useRead} from "../useRead";
import {ReadError} from "../production/WorkDetails";
import {orderNumber} from "../production/execution";
import {formatCents,minorUnits} from "../quantity";
import "./lots.css";

/** ISO weeks belong to the year of their Thursday. Shipment dates are civil dates. */
function shipmentWeek(date:string) {
  const thursday = new Date(date + "T00:00:00Z");
  const weekday = thursday.getUTCDay() || 7;
  thursday.setUTCDate(thursday.getUTCDate() + 4 - weekday);
  const year = thursday.getUTCFullYear();
  const firstDay = new Date(thursday);
  firstDay.setUTCMonth(0, 1);
  const week = 1 + Math.floor((thursday.getTime() - firstDay.getTime()) / (7 * 86400000));
  return week + "/" + year;
}

type Source={id:string;number:number;productName:string;pieces:{name:string}[]};
type Shipment={id:string;number:number;lotNumber:number;piece:string;partner:string;date:string;quantity:number;unitPrice:string|null;
  contractUnit:"piece"|"kit";delivered:number;pending:number;withPartner:number;releaseOnCompletion:boolean;releasedOn:string|null;
  serviceOnReturned:string|null;deliveries:{id:string;date:string;returned:number;lost:number;note:string}[];
  supplements:{id:string;date:string;quantity:number;note:string}[]};
const units={piece:"peças",kit:"kits"};

export function Outsourcing({api,scope,canWrite,initialId}:ModuleProps & {canWrite:boolean;initialId?:string}) {
  const orders=useRead<Source[]>(api,canWrite ? "outsourcing/orders" : null);
  const shipments=useRead<Shipment[]>(api,"outsourcing");
  const [query,search]=useState("");
  const [selected,select]=useState(initialId);
  const [confirmation,announce]=useState("");
  const focusDetail=useRef(false);
  const heading=useRef<HTMLHeadingElement>(null);
  useEffect(()=>{
    if(focusDetail.current && shipments.value && shipments.value!=="error"){
      heading.current?.focus();
      focusDetail.current=false;
    }
  },[shipments.value]);
  const confirmed=(message:string)=>{announce(message);focusDetail.current=true;};
  if(orders.value==="error" || shipments.value==="error") return <ReadError retry={()=>{orders.reload();shipments.reload();}}/>;
  if(!shipments.value) return <p>Consultando remessas…</p>;
  const lots=shipments.value;
  const options=(orders.value ?? []).flatMap(o=>{
    const order=orderNumber(o.number)+" · "+o.productName;
    return [{value:o.id+"|kit",label:order+" · Montagem por kit"},...o.pieces.map((p,i)=>({
      value:o.id+"|"+i,label:order+" · "+p.name+" por peça"}))];
  });
  const rows=lots.filter(s=>[orderNumber(s.number),s.lotNumber,s.piece,s.partner].join(" ").toLocaleLowerCase().includes(query.toLocaleLowerCase()));
  const lot=rows.find(s=>s.id===selected) ?? rows[0];
  return <>
    <div className="lot-overview"><h2>Serviços de terceiros</h2>
      {(["kit","piece"] as const).map(unit=>{
        const group=lots.filter(s=>s.contractUnit===unit);
        if(!group.length) return null;
        return <dl className="lot-numbers" key={unit}><div><dt>Lotes por {unit==="kit" ? "kit" : "peça"}</dt><dd>{group.length}</dd></div>
          <LotQuantities unit={units[unit]} planned={group.reduce((n,s)=>n+s.quantity,0)}
            delivered={group.reduce((n,s)=>n+s.delivered,0)} pending={group.reduce((n,s)=>n+s.pending,0)}/></dl>;
      })}
      {lots.length===0 && <p>Nenhuma remessa registrada.</p>}
    </div>
    <section className="lot-section"><h2 ref={heading} tabIndex={-1}>Detalhe do lote</h2>
      {confirmation && <p role="status">{confirmation}</p>}
      <label>Pesquisar OS, peça ou terceiro<input value={query} onChange={e=>search(e.target.value)}/></label>
      <div className="lot-layout"><nav aria-label="Lotes de terceiros">{rows.map(s=>
        <button type="button" key={s.id} aria-pressed={lot?.id===s.id} onClick={()=>{select(s.id);announce("");}}>
          <strong>Lote {s.lotNumber}</strong><span>{s.piece} · {s.partner}</span></button>)}</nav>
        {lot ? <LotDetail key={lot.id} api={api} scope={scope} lot={lot} canWrite={canWrite} refresh={shipments.reload} confirmed={confirmed}/> :
          <p>Nenhum lote encontrado.</p>}</div>
    </section>
    {canWrite && <details><summary>Nova remessa</summary><EntryForm scope={scope+".dispatch"} label="Registrar remessa" fields={[
      {name:"piece",label:"OS e serviço",options},{name:"partner",label:"Terceiro",maxLength:160},{name:"date",label:"Data de envio",type:"date"},
      {name:"quantity",label:"Quantidade enviada",type:"number",min:"1",step:"1"},{name:"unitPrice",label:"Valor unitário do serviço",type:"number",min:"0",step:"0.01"}]}
      submit={async(id,{piece,quantity,...v})=>{
        const [orderId,index]=piece.split("|");
        const service=index==="kit" ? {contractUnit:"kit"} : {pieceIndex:Number(index)};
        await api("outsourcing/"+id,"PUT",{...v,orderId,...service,quantity:Number(quantity)});
        select(id); search(""); confirmed("Remessa registrada.");
      }} done={shipments.reload}/></details>}
  </>;
}

function LotQuantities({unit,planned,delivered,pending}:{unit:string;planned:number;delivered:number;pending:number}) {
  return <><div><dt>Planejado</dt><dd>{planned} <small>{unit}</small></dd></div>
    <div><dt>Entregue</dt><dd>{delivered} <small>{unit}</small></dd></div>
    <div><dt>A entregar</dt><dd>{pending} <small>{unit}</small></dd></div></>;
}

function LotDetail({api,scope,lot,canWrite,refresh,confirmed}:ModuleProps & {lot:Shipment;canWrite:boolean;refresh:()=>void;confirmed:(message:string)=>void}) {
  const unit=units[lot.contractUnit];
  const remainingLoss=lot.pending-lot.withPartner;
  const path="outsourcing/"+encodeURIComponent(lot.id);
  const percentage=(100*lot.delivered/lot.quantity).toLocaleString("pt-BR",{maximumFractionDigits:1});
  return <article className="lot-detail">
    <header><div><p>Lote {lot.lotNumber} · {lot.partner} · {orderNumber(lot.number)}</p><h3>{lot.piece}</h3>
      <p>Envio em {lot.date}{lot.unitPrice!=null && <> · R$ {formatCents(minorUnits(lot.unitPrice))}/{lot.contractUnit==="kit" ? "kit" : "peça"}</>}</p>
      <p>Semana ISO do envio · {shipmentWeek(lot.date)}</p></div>
      <strong>{percentage}% concluído</strong></header>
    <dl className="lot-numbers"><LotQuantities unit={unit} planned={lot.quantity} delivered={lot.delivered} pending={lot.pending}/></dl>
    <h3>Entregas recebidas</h3>
    {lot.deliveries.length ? <ul className="lot-history">{lot.deliveries.map(r=><li key={r.id}>
      <span><time>{r.date}</time> · {r.note}</span><strong>{r.returned} {unit} · {r.lost} perdas</strong></li>)}</ul> : <p>Nenhuma entrega recebida.</p>}
    {lot.supplements.length>0 && <><h3>Complementos enviados</h3><ul className="lot-history">{lot.supplements.map(r=><li key={r.id}>
      <span>{r.date} · {r.note}</span><strong>{r.quantity} {unit}</strong></li>)}</ul></>}
    {lot.releasedOn ? <p className="lot-payment">{lot.unitPrice!=null ?
      "R$ "+formatCents(minorUnits(lot.unitPrice)*BigInt(lot.quantity))+" liberados" : "Serviço liberado"} em {lot.releasedOn}</p> :
      lot.releaseOnCompletion ? <p className="lot-payment">A liberação aguarda a conclusão do lote.</p> :
      lot.serviceOnReturned!=null && <p className="lot-payment">Serviço sobre peças devolvidas · R$ {formatCents(minorUnits(lot.serviceOnReturned))}</p>}
    {canWrite && lot.withPartner>0 && <details><summary>Receber lote {lot.lotNumber} · {lot.withPartner} {unit} com o terceiro</summary>
      <EntryForm scope={scope+"."+lot.id+".return"} label="Registrar retorno ou perda" fields={[
        {name:"date",label:"Data do retorno",type:"date"},{name:"returned",label:"Devolvidas",type:"number",min:"0",step:"1"},
        {name:"lost",label:"Perda confirmada",type:"number",min:"0",step:"1"},{name:"note",label:"Observação",maxLength:500}]}
        submit={async(id,v)=>{await api(path+"/returns/"+id,"PUT",{...v,returned:Number(v.returned),lost:Number(v.lost)});
          confirmed("Retorno do lote "+lot.lotNumber+" registrado.");}} done={refresh}/></details>}
    {canWrite && remainingLoss>0 && <details><summary>Repor perdas do lote {lot.lotNumber}</summary>
      <EntryForm scope={scope+"."+lot.id+".supplement"} label="Registrar complemento" fields={[
        {name:"date",label:"Data do complemento",type:"date"},{name:"quantity",label:"Quantidade de reposição",type:"number",min:"1",max:String(remainingLoss),step:"1"},
        {name:"note",label:"Motivo do complemento",maxLength:500}]}
        submit={async(id,v)=>{await api(path+"/supplements/"+id,"PUT",{...v,quantity:Number(v.quantity)});
          confirmed("Complemento do lote "+lot.lotNumber+" registrado.");}} done={refresh}/></details>}
  </article>;
}
