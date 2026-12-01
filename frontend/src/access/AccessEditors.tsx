import React, {useState} from "react";
import {teamMembers,type Directory,type EditorProps,type Person,type PersonInput,type Rule,type Team,type TeamInput} from "./types";

function selectedIds(current:string[], id:string, checked:boolean) {
  return checked ? [...current,id] : current.filter(item=>item!==id);
}

function Actions({busy,onCancel,label}:{busy:boolean;onCancel:()=>void;label:string}) {
  return <div className="ua-tools"><button className="ua-primary" type="submit" disabled={busy}>{busy ? "Salvando…" : label}</button>
    <button type="button" disabled={busy} onClick={onCancel}>Cancelar</button></div>;
}

function PersonField({label,help,error,...input}:React.ComponentProps<"input">&{label:string;help?:string;error:string}) {
  const [invalid,setInvalid]=useState(false);
  const description=React.useId();
  return <div><label>{label}<input {...input} aria-invalid={invalid || undefined} aria-describedby={description}
    onInvalid={()=>setInvalid(true)} onInput={e=>setInvalid(!e.currentTarget.validity.valid && invalid)}/></label>
    <div id={description}>{help && <small>{help}</small>}{invalid && <span className="ua-field-error" role="alert">{error}</span>}</div>
  </div>;
}

function Rules({directory,rules,change}:{directory:Directory;rules:Rule[];change:(rules:Rule[])=>void}) {
  const [sector,setSector]=useState("");
  function update(key:string,value:string) {
    const sectorId=sector || null;
    const remaining=rules.filter(rule=>rule.key!==key || rule.sectorId!==sectorId);
    if(value==="allow"||value==="deny")remaining.push({key,sectorId,decision:value});
    change(remaining);
  }
  return <section className="ua-block"><div className="ua-heading"><h3>Permissões por módulo</h3>
    <label>Aplicar aos registros de<select value={sector} onChange={e=>setSector(e.target.value)}>
      <option value="">Todos os setores da unidade</option>{directory.sectors.map(s=><option key={s.id} value={s.id}>{s.name}</option>)}
    </select></label></div>
    {directory.modules.filter(module=>module.id!=="admin").map(module=><details key={module.id} open={module.id==="board" || undefined}>
      <summary>{module.name}</summary>
      {([["Ações",module.actions],["Informações visíveis nesta tela",module.fields]] as const).map(([heading,options])=>options.length>0 &&
        <fieldset key={heading}><legend>{heading}</legend>{options.map(option=><label className="ua-rule" key={option.key}>
          <span>{option.label}</span><select aria-label={module.name+" · "+option.label}
            value={rules.find(rule=>rule.key===option.key && rule.sectorId===(sector||null))?.decision ?? ""}
            onChange={e=>update(option.key,e.target.value)}>
            <option value="">Herdar</option><option value="allow">Permitir</option><option value="deny">Bloquear</option>
          </select></label>)}</fieldset>)}
    </details>)}</section>;
}

export function PersonEditor({directory,person,busy,onSave,onCancel}:EditorProps<PersonInput>&{person?:Person}) {
  const [administrator,setAdministrator]=useState(person?.administrator ?? false);
  const [teamIds,setTeamIds]=useState(person?.teamIds ?? []);
  const [rules,setRules]=useState(person?.rules ?? []);
  const canDelegate=directory.capabilities.includes("people.delegate");
  const preserveLogin=person?.login==="";
  return <form className="ua-form" onSubmit={e=>{
    e.preventDefault();
    const data=new FormData(e.currentTarget);
    const temporaryPassword=data.get("password") as string;
    onSave({name:String(data.get("name")).trim(),login:String(data.get("login")).trim(),administrator,teamIds,rules,
      ...(temporaryPassword && {temporaryPassword})});
  }}>
    <fieldset disabled={busy}><legend>{person ? "Editar usuário" : "Cadastrar usuário"}</legend>
      <div className="ua-grid">
        <PersonField label="Nome" name="name" required pattern=".*\S.*" maxLength={64} defaultValue={person?.name}
          error="Informe o nome do usuário."/>
        <PersonField label="Login" name="login" required={!preserveLogin} pattern="\s*\S+\s*" maxLength={64}
          autoCapitalize="none" spellCheck={false} autoComplete="off" defaultValue={person?.login}
          help={preserveLogin ? "Deixe em branco para manter o login atual." : undefined} error="Informe um login sem espaços entre os caracteres."/>
        <PersonField label="Senha temporária" name="password" type="password" autoComplete="new-password" required={!person} minLength={12} maxLength={128}
          help={(person ? "Deixe em branco para manter a senha atual. " : "")+"Use de 12 a 128 caracteres. O usuário deverá trocar a senha temporária no próximo acesso."}
          error="Informe uma senha temporária de 12 a 128 caracteres."/>
      </div>
      <section className="ua-block"><label>Perfil de acesso<select disabled={!canDelegate} value={administrator?"admin":"custom"} onChange={e=>setAdministrator(e.target.value==="admin")}>
        <option value="custom">Personalizado</option><option value="admin">Administrador</option>
      </select></label>
      <fieldset><legend>Equipes</legend>{directory.teams.length ? <div className="ua-checks">{directory.teams.map(t=><label key={t.id}>
        <input type="checkbox" checked={teamIds.includes(t.id)} onChange={e=>setTeamIds(selectedIds(teamIds,t.id,e.target.checked))}/>{t.name}
      </label>)}</div> : <p>Nenhuma equipe cadastrada.</p>}</fieldset></section>
      {!administrator && <Rules directory={directory} rules={rules} change={setRules}/>}
      <section className="ua-block"><h3>Permissões</h3><label className="ua-check">
        <input type="checkbox" checked={administrator} disabled={!canDelegate} onChange={e=>setAdministrator(e.target.checked)}
          aria-describedby="ua-admin-help"/>Administrador</label><small id="ua-admin-help">Concede acesso total ao ERP e permite nomear outros administradores.</small></section>
    </fieldset>
    <Actions busy={busy} onCancel={onCancel} label={person?"Salvar alterações":"Salvar usuário"}/>
  </form>;
}

export function TeamEditor({directory,team,busy,onSave,onCancel}:EditorProps<TeamInput>&{team?:Team}) {
  const [rights,setRights]=useState(team?.rights ?? []);
  const [members,setMembers]=useState(team ? teamMembers(directory,team.id).map(p=>p.id) : []);
  return <form className="ua-form" onSubmit={e=>{
    e.preventDefault();
    const data=new FormData(e.currentTarget);
    onSave({name:String(data.get("name")).trim(),sectorId:String(data.get("sector")),rights,memberIds:members});
  }}><fieldset disabled={busy}><legend>{team?"Editar equipe":"Criar equipe"}</legend>
    <div className="ua-grid"><label>Nome da equipe<input required name="name" pattern=".*\S.*" maxLength={64} defaultValue={team?.name}/></label>
    <label>Setor<select required name="sector" defaultValue={team?.sectorId ?? ""}><option value="">Escolha um setor</option>
      {directory.sectors.map(s=><option key={s.id} value={s.id}>{s.name}</option>)}</select></label></div>
    <fieldset className="ua-block"><legend>Integrantes</legend><div className="ua-checks">{directory.people.map(p=><label key={p.id}>
      <input type="checkbox" checked={members.includes(p.id)} onChange={e=>setMembers(selectedIds(members,p.id,e.target.checked))}/>{p.name}
    </label>)}</div>{!directory.people.length && <p>Nenhum usuário cadastrado.</p>}</fieldset>
    <section className="ua-block"><h3>Acessos da equipe</h3>
    {directory.modules.filter(module=>module.id!=="admin").map(module=><details key={module.id}><summary>{module.name}</summary>
      <div className="ua-checks">{[...module.actions,...module.fields].map(option=><label key={option.key}>
        <input type="checkbox" checked={rights.includes(option.key)} onChange={e=>setRights(selectedIds(rights,option.key,e.target.checked))}/>{option.label}
      </label>)}</div></details>)}</section>
  </fieldset><Actions busy={busy} onCancel={onCancel} label="Salvar equipe"/></form>;
}
