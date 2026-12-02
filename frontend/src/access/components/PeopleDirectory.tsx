import React from "react";
import { profileName, teamNames, type Directory, type Person, type Screen } from "../domain/administration";

type Props = { person: Person; directory: Directory; open: (screen: Screen) => void };

function AccessIcon({ denied }: { denied: boolean }) {
  return (
    <svg aria-hidden="true" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.5">
      {denied ? (
        <>
          <rect x="3.5" y="8.5" width="13" height="9" rx="2" />
          <path d="M6.5 8.5v-3a3.5 3.5 0 0 1 7 0v3" />
        </>
      ) : (
        <>
          <circle cx="10" cy="10" r="7.5" />
          <path d="m6.5 10 2.5 2.5 4.5-5" />
        </>
      )}
    </svg>
  );
}

function EffectiveAccess({ person, directory }: { person: Person; directory: Directory }) {
  if (!person.effective) return <p>Resumo de acesso indisponível.</p>;
  if (!person.effective.length) return <p>Nenhuma permissão concedida.</p>;
  return (
    <dl className="ua-effective">
      {person.effective.map((rule, index) => (
        <div key={index}>
          <dt>{directory.modules.find((module) => module.id === rule.moduleId)?.name ?? rule.moduleId}</dt>
          <dd>
            <AccessIcon denied={rule.access === "Sem acesso"} />
            <span>
              {rule.access}
              {rule.scope && <small>{rule.scope}</small>}
            </span>
          </dd>
        </div>
      ))}
    </dl>
  );
}

function PersonDetails({ person, directory, open }: Props) {
  const can = directory.capabilities;
  return (
    <section className="ua-card ua-detail">
      <div className="ua-heading">
        <div>
          <h3>{person.name}</h3>
          <small>
            {[person.login, person.administrator ? "Administrador" : (profileName(directory, person) ?? "Sem perfil")]
              .filter(Boolean)
              .join(" · ")}
          </small>
        </div>
        {can.includes("people.write") && <button onClick={() => open("editPerson")}>Editar usuário</button>}
      </div>
      <div>
        <h4>Equipes</h4>
        <p>{teamNames(directory, person) || "Sem equipe"}</p>
      </div>
      <section>
        <h4>Acesso efetivo</h4>
        <EffectiveAccess person={person} directory={directory} />
      </section>
      <div className="ua-tools">
        {can.includes("people.preview") && (
          <button onClick={() => open("preview")}>Ver Kanban como {person.name}</button>
        )}
        {can.includes("people.delete") && (
          <button className="ua-danger" onClick={() => open("deletePerson")}>
            Excluir usuário
          </button>
        )}
      </div>
    </section>
  );
}

/** Person list beside the selected person's server-computed access summary. */
export function PeopleDirectory({ select, ...props }: Props & { select: (person: Person) => void }) {
  const { person, directory } = props;
  return (
    <div className="ua-directory">
      <nav className="ua-card ua-person-list" aria-label="Pessoas">
        <h3>Pessoas · {directory.people.length}</h3>
        {directory.people.map((p) => (
          <button key={p.id} aria-pressed={person.id === p.id} onClick={() => select(p)}>
            <span className="ua-avatar" aria-hidden="true">
              {p.name.slice(0, 1)}
            </span>
            <span>
              {p.name}
              <small>{p.administrator ? "Administrador" : teamNames(directory, p) || "Sem equipe"}</small>
            </span>
          </button>
        ))}
      </nav>
      <PersonDetails {...props} />
    </div>
  );
}
