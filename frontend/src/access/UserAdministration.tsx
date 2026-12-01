import React, {useRef,useState} from "react";
import type {RequestApi} from "../Workspace";
import {ApiError} from "../ApiError";
import {useRead} from "../useRead";
import {PersonEditor,TeamEditor} from "./AccessEditors";
import {teamMembers,type Directory,type Person,type PersonInput,type Preview,type Team,type TeamInput} from "./types";
import "./administration.css";

const endpoint="user-administration";
type Screen = "people"|"newPerson"|"editPerson"|"deletePerson"|"preview"|"teams"|"newTeam"|"editTeam"|"deleteTeam";

function OperatorPreview({person,api,back}:{person:Person;api:RequestApi;back:()=>void}) {
  const {value,reload}=useRead<Preview>(api,endpoint+"/people/"+encodeURIComponent(person.id)+"/preview");
  return <section className="ua-section" aria-label={"Kanban de "+person.name}>
    <div className="ua-heading"><h2>Visão de {person.name}</h2><button onClick={back}>Voltar à ficha</button></div>
    {value==="error" ? <><p role="status">Prévia indisponível.</p><button onClick={reload}>Tentar novamente</button></> :
      !value ? <p role="status">Consultando o acesso ao Kanban…</p> :
      !value.available ? <p>Esta pessoa não tem acesso ao Kanban.</p> :
      <><h3>Kanban de produção</h3>{!value.lanes.length && <p>Nenhum cartão disponível.</p>}
        <div className="ua-cards">{value.lanes.map((lane,laneIndex)=><section className="ua-card" key={laneIndex}>
          <h3>{lane.name}</h3>{!lane.cards.length && <p>Nenhum cartão nesta etapa.</p>}
          {lane.cards.map((card,cardIndex)=><article className="ua-ticket" key={cardIndex}>
            <strong>{card.order}</strong><p>{card.label}</p><dl>{card.fields.map((field,index)=><div key={index}><dt>{field.label}</dt><dd>{field.value}</dd></div>)}</dl>
          </article>)}</section>)}</div></>}
  </section>;
}

function PersonDetails({person,directory,open}:{person:Person;directory:Directory;open:(screen:Screen)=>void}) {
  const can=directory.capabilities;
  const teams=directory.teams.filter(t=>person.teamIds.includes(t.id));
  return <section className="ua-card ua-detail"><div className="ua-heading"><div>
    <h3>{person.name}</h3><small>{[person.login,person.administrator?"Administrador":"Personalizado"].filter(Boolean).join(" · ")}</small>
  </div>{can.includes("people.write") && <button onClick={()=>open("editPerson")}>Editar usuário</button>}</div>
  <div><h4>Equipes</h4><p>{teams.map(t=>t.name).join(", ") || "Sem equipe"}</p></div>
  <section><h4>Acesso efetivo</h4>{!person.effective ? <p>Resumo de acesso indisponível.</p> :
    !person.effective.length ? <p>Nenhuma permissão concedida.</p> :
      <dl className="ua-effective">{person.effective.map((rule,index)=><div key={index}>
        <dt>{directory.modules.find(module=>module.id===rule.moduleId)?.name ?? rule.moduleId}</dt>
        <dd><svg aria-hidden="true" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.5">
          {rule.access==="Sem acesso" ? <><rect x="3.5" y="8.5" width="13" height="9" rx="2"/><path d="M6.5 8.5v-3a3.5 3.5 0 0 1 7 0v3"/></> :
            <><circle cx="10" cy="10" r="7.5"/><path d="m6.5 10 2.5 2.5 4.5-5"/></>}
        </svg><span>{rule.access}{rule.scope && <small>{rule.scope}</small>}</span></dd>
      </div>)}</dl>}</section>
  <div className="ua-tools">{can.includes("people.preview") && <button onClick={()=>open("preview")}>Ver Kanban como {person.name}</button>}
    {can.includes("people.delete") && <button className="ua-danger" onClick={()=>open("deletePerson")}>Excluir usuário</button>}</div></section>;
}

function TeamDirectory({directory,edit,remove}:{directory:Directory;edit:(t:Team)=>void;remove:(t:Team)=>void}) {
  return <div className="ua-cards">{directory.teams.map(team=><section className="ua-card" key={team.id}>
    <small>{directory.sectors.find(s=>s.id===team.sectorId)?.name}</small><h3>{team.name}</h3>
    <p>{teamMembers(directory,team.id).map(p=>p.name).join(", ") || "Sem integrantes"}</p>
    <div className="ua-tools">{directory.capabilities.includes("teams.write") && <button onClick={()=>edit(team)}>Editar equipe</button>}
      {directory.capabilities.includes("teams.delete") && <button className="ua-danger" onClick={()=>remove(team)}>Excluir equipe</button>}</div>
  </section>)}{!directory.teams.length && <p>Nenhuma equipe cadastrada.</p>}</div>;
}

function focusFeedback(notice:HTMLDivElement|null) {
  notice?.focus();
}

function administrationError(error:unknown,kind:"people"|"teams") {
  if(error instanceof ApiError) {
    if(error.status===503 && kind==="people")return "O servidor não confirmou a operação. Confira o cadastro antes de tentar novamente. Se o problema persistir, peça à administração para verificar o serviço de identidades.";
    if(error.status===409)return "Os dados mudaram ou já existe um cadastro com essas informações. Confira a ficha atual antes de salvar novamente.";
    if(error.status===400)return "Confira os dados informados e tente novamente.";
    if(error.status===401 || error.status===403)return "Acesso negado.";
  }
  return "O servidor não confirmou a operação. Confira os dados antes de reenviar.";
}

/** Every displayed grant and preview field comes from the server for the selected plant and account. */
export function UserAdministration({api}:{api:RequestApi}) {
  const {value,reload}=useRead<Directory>(api,endpoint);
  const [screen,setScreen]=useState<Screen>("people");
  const [personId,setPerson]=useState("");
  const [teamId,setTeam]=useState("");
  const [busy,setBusy]=useState(false);
  const [message,setMessage]=useState("");
  const [fault,setFault]=useState(false);
  const createId=useRef("");
  const pending=useRef(false);
  function open(next:Screen) {
    if(pending.current)return;
    if(next==="newPerson" || next==="newTeam")createId.current=crypto.randomUUID();
    setFault(false);setMessage("");setScreen(next);
  }
  const feedback=message && <div className="ua-feedback" role={fault?"alert":"status"} tabIndex={-1} ref={focusFeedback}>
    {message}{fault && <button disabled={busy} onClick={()=>{open(screen.toLowerCase().includes("team")?"teams":"people");reload();}}>Recarregar cadastros</button>}
  </div>;
  if(value==="error")return <div className="ua-section">{feedback}<p role="status">Administração de usuários indisponível.</p><button onClick={reload}>Tentar novamente</button></div>;
  if(!value)return <div className="ua-section">{feedback}<p role="status">Consultando usuários e equipes…</p></div>;
  const directory=value;
  const person=directory.people.find(p=>p.id===personId) ?? directory.people[0];
  const team=directory.teams.find(t=>t.id===teamId);
  async function submit(kind:"people"|"teams",mode:"create"|"edit"|"delete",data?:PersonInput|TeamInput) {
    if(pending.current)return;
    const item=kind==="people" ? person : team;
    if(mode!=="create" && !item)return;
    const id=mode==="create" ? createId.current : item!.id;
    const url=endpoint+"/"+kind+(mode==="create" ? "" : "/"+encodeURIComponent(id));
    const payload=mode==="create" ? {...data,id} : {...data,revision:item!.revision};
    pending.current=true;setBusy(true);setFault(false);setMessage("");
    try {
      await api(url,mode==="create"?"POST":mode==="delete"?"DELETE":"PUT",payload);
      if(kind==="people")setPerson(mode==="delete"?"":id);
      setMessage(mode==="delete"?"Exclusão confirmada.":"Alterações confirmadas.");
      setScreen(kind==="people"?"people":"teams");
      reload();
    } catch(error) {
      setFault(true);setMessage(administrationError(error,kind));
    } finally {pending.current=false;setBusy(false);}
  }
  let content:React.ReactNode;
  if(screen==="newPerson" || (screen==="editPerson" && person)) {
    content=<PersonEditor key={screen==="newPerson"?"newPerson":person.id} directory={directory} person={screen==="newPerson"?undefined:person}
      busy={busy} onCancel={()=>open("people")} onSave={data=>void submit("people",screen==="newPerson"?"create":"edit",data)}/>;
  } else if(screen==="newTeam" || (screen==="editTeam" && team)) {
    content=<TeamEditor key={screen==="newTeam"?"newTeam":team!.id} directory={directory} team={screen==="newTeam"?undefined:team}
      busy={busy} onCancel={()=>open("teams")} onSave={data=>void submit("teams",screen==="newTeam"?"create":"edit",data)}/>;
  } else if((screen==="deletePerson" && person) || (screen==="deleteTeam" && team)) {
    const deletingPerson=screen==="deletePerson";
    content=<section className="ua-card ua-detail"><h2>Excluir {deletingPerson ? person.name : team!.name}?</h2>
      {deletingPerson ? <><p>A conta perderá o acesso ao ERP. Seus registros manterão a autoria.</p><div>
        <small>Nome nos registros após excluir</small><p><strong>{person.name} (Removido)</strong></p></div></> :
        <p>Os integrantes perderão os acessos concedidos por esta equipe. Suas contas e seus registros serão preservados.</p>}
      <div className="ua-tools"><button className="ua-danger" disabled={busy} onClick={()=>void submit(deletingPerson?"people":"teams","delete")}>Confirmar exclusão</button>
        <button disabled={busy} onClick={()=>open(deletingPerson?"people":"teams")}>Cancelar</button></div></section>;
  } else if(screen==="preview" && person) {
    content=<OperatorPreview api={api} person={person} back={()=>open("people")}/>;
  } else if(screen==="teams") {
    content=<><div className="ua-heading"><h2>Equipes da unidade</h2><div className="ua-tools">
      <button onClick={()=>open("people")}>Voltar às pessoas</button>{directory.capabilities.includes("teams.write") &&
      <button className="ua-primary" onClick={()=>open("newTeam")}>Criar equipe</button>}</div></div>
      <TeamDirectory directory={directory} edit={t=>{setTeam(t.id);open("editTeam");}} remove={t=>{setTeam(t.id);open("deleteTeam");}}/></>;
  } else {
    content=<><div className="ua-heading"><div><h2>Pessoas e acessos</h2><p>Consulte o que cada pessoa pode ver e fazer.</p></div>
      <div className="ua-tools"><button onClick={()=>open("teams")}>Gerenciar equipes</button>
        {directory.capabilities.includes("people.write") && <button className="ua-primary" onClick={()=>open("newPerson")}>Cadastrar usuário</button>}
      </div></div>{person ? <div className="ua-directory"><nav className="ua-card ua-person-list" aria-label="Pessoas">
        <h3>Pessoas · {directory.people.length}</h3>{directory.people.map(p=><button key={p.id} aria-pressed={person.id===p.id}
          onClick={()=>{setPerson(p.id);setMessage("");setFault(false);}}><span className="ua-avatar" aria-hidden="true">{p.name.slice(0,1)}</span>
          <span>{p.name}<small>{p.administrator ? "Administrador" : directory.teams.filter(t=>p.teamIds.includes(t.id)).map(t=>t.name).join(", ") || "Sem equipe"}</small></span>
        </button>)}</nav><PersonDetails person={person} directory={directory} open={open}/></div> : <p>Nenhum usuário cadastrado.</p>}</>;
  }
  return <div className="ua-section">{!fault && feedback}{content}{fault && feedback}</div>;
}
