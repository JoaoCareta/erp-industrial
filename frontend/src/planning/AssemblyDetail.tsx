import React,{useRef,useState} from "react";
import {EntryForm,type ModuleProps} from "../EntryForm";
import {orderNumber} from "../production/execution";
import {ReadError} from "../production/WorkDetails";
import {useRead} from "../useRead";
import "./planning.css";

export type Part={partId:string;name:string;perKit:number;ready:number;reserved:number;free:number;kits:number};
export type Capacity={kits:number;parts:Part[]};
type Separation={id:string;quantity:number;consumed:number;cancelled:boolean};
type Order={orderId:string;orderNumber:number;remaining:number;separations:Separation[]};
const kits=(number:number)=>number+(number===1 ? " kit" : " kits");

function Comparison({before,after}:{before:number;after:number|null}) {
  return <span className="piece-comparison"><span>{before}</span>{after!==null && <>
    <span aria-hidden="true">→</span><span><span className="sr-only">após separar </span>{after}</span></>}</span>;
}

/** A simulação usa os saldos da ficha. Só a confirmação compromete peças e identifica a OS no estoque. */
export function AssemblyDetail({api,scope,version,capacity,canWrite,refresh,summaryOnly,openOrder}:ModuleProps & {
  version:string;capacity:Capacity;canWrite:boolean;refresh:()=>void;summaryOnly:boolean;openOrder?:(id:string)=>void;
}) {
  const [product,revision]=version.split("|");
  const orders=useRead<Order[]>(api,summaryOnly ? null : "planning/products/"+product+"/versions/"+revision+"/orders");
  const [selected,select]=useState("");
  const [count,setCount]=useState("");
  const [simulated,simulate]=useState(0);
  const [notice,notify]=useState("");
  const simulationInput=useRef<HTMLInputElement>(null);
  const selectedOrder=orders.value && orders.value!=="error" ? orders.value.find(o=>o.orderId===selected) : undefined;
  const changes=simulated>0;
  const enough=simulated<=capacity.kits;
  const reload=()=>{refresh();orders.reload();};
  return <section className="assembly-detail" aria-label="Detalhe de montagem">
    <h2>Capacidade de montagem: {kits(capacity.kits)}</h2>
    <p>Componente limitante · {capacity.parts.filter(part=>part.kits===capacity.kits).map(part=>part.name).join(", ")}</p>
    <div className="assembly-work">
      {!summaryOnly && <div>
        {orders.value==="error" ? <ReadError retry={orders.reload}/> : orders.value && <label>OS da montagem{" "}
          <select value={selected} onChange={e=>{select(e.target.value);notify("");}}><option value="">Selecione</option>
            {orders.value.map(o=><option key={o.orderId} value={o.orderId}>{orderNumber(o.orderNumber)} · {kits(o.remaining)} a separar</option>)}</select></label>}
        <form className="assembly-simulation" onSubmit={e=>{e.preventDefault();simulate(Number(count));}}>
          <label>Kits para simular<input ref={simulationInput} type="number" min="1" max="2147483647" step="1" required value={count} onChange={e=>{setCount(e.target.value);simulate(0);}}/></label>
          <button type="submit">Simular separação</button>
        </form>
        {changes && <div role="status"><strong>{kits(Math.max(0,capacity.kits-simulated))} após separar</strong>
          {capacity.parts.filter(p=>p.free<simulated*p.perKit).map(p=>{
            const shortage=simulated*p.perKit-p.free;
            return <p key={p.partId}>{shortage===1 ? "Falta 1 peça" : "Faltam "+shortage+" peças"} de {p.name}.</p>;
          })}
          {selectedOrder && simulated>selectedOrder.remaining && <p>A OS permite separar até {kits(selectedOrder.remaining)}.</p>}
          <button onClick={()=>{simulate(0);setCount("");simulationInput.current?.focus();}}>Limpar simulação</button>
        </div>}
        {selectedOrder && openOrder && <button onClick={()=>openOrder(selected)}>Abrir conferências da OS</button>}
      </div>}
      <table className="component-table"><thead><tr><th scope="col">Componente</th><th scope="col">Reservadas</th><th scope="col">Livres</th></tr></thead>
        <tbody>{capacity.parts.map(p=><tr key={p.partId}>
          <th scope="row">{p.name}<small>Físico {p.ready} · {p.perKit} por kit</small></th>
          <td data-label="Reservadas"><Comparison before={p.reserved} after={changes ? p.reserved+simulated*p.perKit : null}/></td>
          <td data-label="Livres"><Comparison before={p.free} after={changes ? p.free-simulated*p.perKit : null}/></td>
        </tr>)}</tbody></table>
    </div>
    {selectedOrder && <>
      {canWrite && enough && changes && simulated<=selectedOrder.remaining &&
        <EntryForm key={selected+simulated} scope={scope+".separate."+selected+"."+simulated} label="Confirmar separação" fields={[]}
          submit={async key=>{await api("planning/orders/"+selected+"/separations/"+key,"PUT",{quantity:simulated});
            notify("Separação confirmada para "+orderNumber(selectedOrder.orderNumber)+".");simulate(0);setCount("");simulationInput.current?.focus();}} done={reload}/>}
      {selectedOrder.separations.length>0 && <ul>{selectedOrder.separations.map(s=><li key={s.id}>
        Separação de {kits(s.quantity)} · Conferidos {s.consumed} · {s.cancelled ? "Saldo liberado" : (s.quantity-s.consumed)+" aguardando conferência"}
        {canWrite && !s.cancelled && s.quantity>s.consumed && <EntryForm scope={scope+".cancel."+s.id} label="Cancelar separação" fields={[]}
          submit={async()=>{await api("planning/orders/"+selected+"/separations/"+s.id+"/cancellation","PUT");
            notify("Saldo da separação liberado para montagem.");simulationInput.current?.focus();}} done={reload}/>}
      </li>)}</ul>}
    </>}
    {notice && <p role="status">{notice}</p>}
  </section>;
}
