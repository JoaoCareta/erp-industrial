import React,{useEffect,useId,useRef,useState} from "react";
import type {RequestApi} from "../Workspace";
import {minorUnits} from "../quantity";
import {ChannelEditor,type Setting} from "./ChannelEditors";
import {actualRate,asUnits,currency,decimal,feeAt,percent,percentageOf,portion,rateKeys,rateLabels,type Channel,type CostInputs,type PreparedSale,type Quote,type WriteChannel} from "./pricing";

type Offer={mode:"price"|"discount"|"margin";input?:string;converted?:{reference:number;price:number}};
type Props={channels:Channel[];productId:string;productName:string;direct:string|null;inputs:CostInputs|null;api:RequestApi;base:string;
  canManage:boolean;busy:boolean;write:WriteChannel;onPrepareSale?:(draft:PreparedSale)=>void};
export function ChannelPricing(props:Props) {
  const [id,select]=useState("");
  const [offers,setOffers]=useState<Record<string,Offer>>({});
  const enabled=props.channels.filter(c=>c.active);
  const channel=enabled.find(c=>c.id===id);
  return <><label>Canal de venda<select value={channel?.id??""} onChange={e=>select(e.target.value)}>
    <option value="">Selecione o canal</option>{enabled.map(c=><option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
    {enabled.length===0 && <p>Nenhum canal habilitado para esta unidade.</p>}
    {channel && <Negotiation key={channel.id} {...props} channel={channel} offer={offers[id]??{mode:"price"}}
      changeOffer={offer=>setOffers(current=>({...current,[id]:offer}))}/>}
  </>;
}

type NegotiationProps=Props & {channel:Channel;offer:Offer;changeOffer:(o:Offer)=>void};
function Negotiation({channel,productId,productName,direct,inputs,api,base,canManage,busy,write,onPrepareSale,offer,changeOffer}:NegotiationProps) {
  const [editor,edit]=useState<Setting|null>(null);
  const [target,setTarget]=useState<{key:string;price:number|null}|null>(null);
  const [calculating,setCalculating]=useState(false);
  const [error,setError]=useState("");
  const editorId=useId();
  const opener=useRef<HTMLButtonElement|null>(null);
  useEffect(()=>{if(!editor && opener.current){opener.current.focus();opener.current=null;}},[editor]);
  const {ref,rates}=channel;
  const {mode}=offer;
  const input=offer.input??(mode==="price" && ref!==null?decimal(ref):"");
  const driver=asUnits(input,mode==="price"?undefined:10000);
  const rateValues=rateKeys.map(key=>actualRate(channel,key));
  const complete=rateValues.every(v=>v!==null);
  const fixed=actualRate(channel,"fixed");
  const targetKey=JSON.stringify([inputs,channel.id,rateValues,input]);
  let price=driver;
  if(mode==="discount") {
    price=driver!==null && ref!==null?portion(ref,10000-driver):null;
    if(offer.converted && offer.converted.reference===ref)price=offer.converted.price;
  }
  if(mode==="margin")price=target?.key===targetKey?target.price:null;
  const amounts=rateKeys.map(key=>feeAt(channel,key,price));
  const fees=amounts.every(v=>v!==null)?amounts.reduce((sum,v)=>sum+BigInt(v),0n):null;
  const net=price!==null && direct!==null && fees!==null?BigInt(price)-minorUnits(direct)-fees:null;
  const difference=price!==null && ref!==null?ref-price:null;
  const margin=net!==null && price!==null && price>0?percentageOf(net,price):null;

  function closeEditor() {edit(null);}
  function changeMode(next:Offer["mode"]) {
    setError("");
    if(next==="discount" && ref!==null && price!==null && price<=ref) {
      // A displayed percentage has only two decimals. Preserve the negotiated cents until the discount is edited.
      const discount=Number(percentageOf(BigInt(ref-price),ref));
      changeOffer({mode:next,input:decimal(discount),converted:{reference:ref,price}});
    } else {
      changeOffer({mode:next,input:next==="price" && price!==null?decimal(price):next==="discount"?"0":undefined});
    }
  }
  function editAction(key:Setting,name:string,missing=false) {
    if(!canManage)return missing?<span>Pendente</span>:null;
    return <button type="button" className="price-link" aria-label={"Editar "+name} disabled={busy} aria-expanded={editor===key}
      aria-controls={editor===key?editorId:undefined} onClick={e=>{opener.current=e.currentTarget;edit(editor===key?null:key);}}>{missing?"A configurar":"Editar"}</button>;
  }
  function editorAfter(key:Setting) {
    return editor===key && <ChannelEditor key={key} id={editorId} setting={key} channel={channel} write={write} close={closeEditor}/>;
  }
  async function calculateTarget() {
    if(!inputs || driver===null || !complete || rates.commission===null || rates.payment===null || rates.tax===null || fixed===null)return;
    setError("");setCalculating(true);setTarget(null);
    try {
      const result=await api<Quote>(base+"/simulation","POST",{...inputs,channel:channel.name,commission:decimal(rates.commission+rates.payment),
        tax:decimal(rates.tax),margin:decimal(driver),fixedFee:decimal(fixed)});
      setTarget({key:targetKey,price:result.price===null?null:asUnits(result.price)});
    } catch {setError("Confira a margem desejada. A soma dos percentuais precisa ficar abaixo de 100%.");}
    finally {setCalculating(false);}
  }
  return <div className="cost-columns"><section><h3>Condições da venda</h3>
    <div className="price-row"><span>Preço de referência do canal</span><span>{ref!==null&&<strong>{currency(ref)}</strong>} {editAction("ref","Preço de referência",ref===null)}</span></div>
    {editorAfter("ref")}
    <div className="price-fields"><label>Ajustar por<select value={mode} onChange={e=>changeMode(e.target.value as Offer["mode"])}>
      <option value="price">Preço final</option><option value="discount" disabled={ref===null}>Desconto em %</option><option value="margin">Margem desejada</option></select></label>
      <label>{mode==="price"?"Preço final (R$)":mode==="discount"?"Desconto (%)":"Margem desejada (%)"}
        <input type="number" min="0" step="0.01" max={mode==="price"?undefined:"100"} value={input}
          onChange={e=>{changeOffer({mode,input:e.target.value});setError("");}}/></label>
      {mode==="margin" && <button type="button" disabled={calculating || !inputs || driver===null || !complete} onClick={calculateTarget}>Calcular preço</button>}
    </div>
    {input && driver===null && <p role="alert">Informe um valor válido com até duas casas decimais.</p>}
    {mode==="margin" && (!inputs || !complete) && <p>Calcule o custo do produto e preencha as taxas do canal para sugerir um preço.</p>}
    {error && <p role="alert">{error}</p>}
    <div className="price-row"><span>{difference!==null&&difference<0?"Acréscimo desta venda":"Desconto desta venda"}</span>
      <strong>{difference===null || ref===null?"—":currency(Math.abs(difference))+" · "+percent(percentageOf(BigInt(Math.abs(difference)),ref))}</strong></div>
    {onPrepareSale && <button className="price-use" type="button" disabled={price===null} onClick={()=>{
      if(price!==null)onPrepareSale({productId,channelId:channel.id,channel:channel.name,unitPrice:decimal(price),referencePrice:ref===null?null:decimal(ref)});
    }}>Usar nesta venda</button>}
  </section><section aria-label="Resumo por unidade"><h3>Resultado estimado por unidade</h3>
    <div aria-live="polite"><strong className="price-result">{net===null?"—":currency(net)}</strong>
      <p>{margin!==null?percent(margin)+" de margem sobre a venda":
        net!==null?"Margem indisponível com preço zero.":"Informe o preço, o custo e as taxas para estimar o resultado."}</p></div>
    <div className="price-row"><span>Preço final</span><strong>{price===null?"—":currency(price)}</strong></div>
    <div className="price-row"><span>Custo do produto</span><strong>{direct===null?"Pendente":currency(minorUnits(direct))}</strong></div>
    <div className="price-row"><span>Taxas e imposto estimados <small>Total calculado por unidade</small></span><span>{fees!==null&&<strong>{currency(fees)}</strong>} {editAction("rates","Taxas e imposto",!complete)}</span></div>
    {editorAfter("rates")}
    <details><summary>Composição das taxas</summary>{rateKeys.map((key,i)=>{
      const value=channel.rates[key],amount=amounts[i];
      const label=rateLabels[key];
      return <React.Fragment key={key}><div className="price-row"><span>{label}<small>{key==="fixed"?"Padrão em R$ por unidade":"Percentual sobre o preço final"}</small></span>
        <span>{value!==null&&<strong>{key==="fixed"?currency(value):percent(value)+(amount===null?"":" · "+currency(amount))}</strong>} {editAction(key,label,value===null)}</span></div>
        {editorAfter(key)}</React.Fragment>;
    })}
    <div className="price-row"><span>Taxa fixa específica de {productName}</span><span>{channel.fixedOverride===null?"Padrão do canal":currency(channel.fixedOverride)} {editAction("fixedOverride","Taxa fixa específica")}</span></div>
    {editorAfter("fixedOverride")}</details>
  </section></div>;
}
