import React,{useEffect,useId,useRef,useState} from "react";
import {asUnits,decimal,rateKeys,rateLabels,type Channel,type RateKey,type WriteChannel} from "./pricing";

export type Setting=RateKey|"rates"|"ref"|"fixedOverride";
const labels={...rateLabels,rates:"Taxas e imposto",ref:"Preço de referência",fixedOverride:"Taxa fixa específica"};
type EditorProps={id?:string;channel:Channel;setting:Setting;write:WriteChannel;close:()=>void};

/** Rendered immediately after its activating row, so editing a missing rate keeps the commercial context visible. */
export function ChannelEditor({id,channel,setting,write,close}:EditorProps) {
  const productSetting=setting==="ref" || setting==="fixedOverride";
  const keys=setting==="rates"?rateKeys:[setting] as const;
  const [error,setError]=useState("");
  const [busy,setBusy]=useState(false);
  return <form id={id} className="price-editor" aria-label={"Editar "+labels[setting]} onSubmit={async event=>{
    event.preventDefault();
    const values=new FormData(event.currentTarget);
    const fields:Partial<Record<Exclude<Setting,"rates">,number|null>>={};
    for(const key of keys) {
      const raw=String(values.get(key));
      const isPercent=key==="commission" || key==="payment" || key==="tax";
      const value=asUnits(raw,isPercent?10000:undefined);
      if(raw!=="" && (value===null || (key==="ref" && value===0))) {
        setError("Confira o valor e use até duas casas decimais.");return;
      }
      const previous=key==="ref"||key==="fixedOverride"?channel[key]:channel.rates[key];
      if(value!==previous)fields[key]=value;
    }
    if(Object.keys(fields).length===0){close();return;}
    setBusy(true);setError("");
    try {
      await write(channel.id,productSetting?fields:{rates:fields},productSetting);
      close();
    } catch {setError("Não foi possível salvar. Confira os valores e tente novamente.");}
    finally {setBusy(false);}
  }}>
    <p>{productSetting?"Este produto em "+channel.name:"Padrão de "+channel.name+" para os produtos da unidade"}.</p>
    <div className="price-fields">{keys.map((key,i)=>{
      const isPercent=key==="commission"||key==="payment"||key==="tax";
      const value=key==="ref"||key==="fixedOverride"?channel[key]:channel.rates[key as RateKey];
      return <label key={key}>{labels[key]} ({isPercent?"%":"R$"})
        <input autoFocus={i===0} type="number" name={key} min={key==="ref"?"0.01":"0"} max={isPercent?"100":"9999999999999.99"} step="0.01"
          defaultValue={value===null?"":decimal(value)} disabled={busy}/></label>;
    })}</div>
    <p className="price-note">{setting==="fixedOverride"?"Deixe em branco para usar a taxa fixa padrão do canal.":setting==="ref"?"O preço de referência é por unidade.":"Os percentuais incidem sobre o preço final. A taxa fixa é em reais por unidade. Em branco fica pendente. Use zero se a taxa não se aplicar."}</p>
    {error && <p role="alert">{error}</p>}
    <div className="price-actions"><button type="submit" disabled={busy}>Salvar</button><button type="button" disabled={busy} onClick={close}>Cancelar</button></div>
  </form>;
}

export function ChannelSettings({channels,write,busy}:{channels:Channel[];write:WriteChannel;busy:boolean}) {
  const [edit,setEdit]=useState("");
  const [name,setName]=useState("");
  const [error,setError]=useState("");
  const [newId,setNewId]=useState(()=>crypto.randomUUID());
  const prefix=useId();
  const opener=useRef<{button:HTMLButtonElement|null;fallback:string}|null>(null);
  function toggle(id:string,button:HTMLButtonElement) {
    opener.current={button,fallback:prefix+id+"-trigger"};
    setEdit(edit===id?"":id);setError("");
  }
  useEffect(()=>{
    if(edit || !opener.current)return;
    const {button,fallback}=opener.current;
    (button?.isConnected?button:document.getElementById(fallback))?.focus();
    opener.current=null;
  },[edit]);
  return <><h2>Canais de venda</h2><p>Habilite os canais usados pela unidade e defina as taxas padrão.</p>
    <div className="channel-list">{channels.map(c=>{
      const pending=rateKeys.some(key=>c.rates[key]===null);
      const opened=edit===c.id;
      const expand=(e:React.MouseEvent<HTMLButtonElement>)=>toggle(c.id,e.currentTarget);
      return <div key={c.id}><div className="channel-row">
        <div><strong>{c.name}</strong><small>{pending?<button type="button" className="price-link" disabled={busy} aria-label={"Configurar taxas de "+c.name} aria-controls={opened?prefix+c.id:undefined} aria-expanded={opened} onClick={expand}>Taxas a configurar</button>:"Taxas definidas"}</small></div>
        <button id={prefix+c.id+"-trigger"} type="button" disabled={busy} aria-controls={opened?prefix+c.id:undefined} aria-expanded={opened} onClick={expand} aria-label={"Taxas de "+c.name}>Taxas</button>
        <label className="channel-toggle"><input type="checkbox" checked={c.active} disabled={busy} aria-label={"Habilitar "+c.name} onChange={async()=>{
          setError("");
          try {await write(c.id,{active:!c.active});} catch {setError("Não foi possível alterar o canal "+c.name+".");}
        }}/>{c.active?"Habilitado":"Desabilitado"}</label>
      </div>{opened && <ChannelEditor id={prefix+c.id} setting="rates" channel={c} write={write} close={()=>setEdit("")}/>}</div>;
    })}</div>
    <button type="button" aria-expanded={edit==="new"} aria-controls={edit==="new"?prefix+"-new":undefined} disabled={busy} onClick={e=>toggle("new",e.currentTarget)}>Adicionar canal</button>
    {edit==="new" && <form id={prefix+"-new"} className="price-editor" aria-label="Adicionar canal" onSubmit={async e=>{
      e.preventDefault();const trimmed=name.trim();
      if(!trimmed || channels.some(c=>c.name.toLocaleLowerCase("pt-BR")===trimmed.toLocaleLowerCase("pt-BR"))) {setError("Informe um nome de canal único.");return;}
      setError("");
      try {
        await write(newId,{name:trimmed,active:true});
        opener.current={button:null,fallback:prefix+newId+"-trigger"};
        setName("");setNewId(crypto.randomUUID());setEdit("");
      }
      catch {setError("Não foi possível adicionar o canal.");}
    }}><label htmlFor={prefix}>Nome do canal</label><input autoFocus id={prefix} maxLength={70} required value={name} disabled={busy} onChange={e=>setName(e.target.value)}/>
      <div className="price-actions"><button type="submit" disabled={busy}>Adicionar e habilitar</button><button type="button" disabled={busy} onClick={()=>setEdit("")}>Cancelar</button></div></form>}
    {error&&<p role="alert">{error}</p>}
  </>;
}
