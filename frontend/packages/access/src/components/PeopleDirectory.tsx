import React, { useEffect, useState } from "react";
import { byName, useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import {
  profileName,
  teamNames,
  type Directory,
  type Person,
  type PersonEntry,
  type Screen,
} from "../domain/administration";
import type { Administration } from "./useAdministration";

type Props = { person?: Person; directory: Directory; open: (screen: Screen) => void };

function AccessIcon({ denied }: Readonly<{ denied: boolean }>) {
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

/**
 * O acesso por módulo: o servidor manda uma linha por conjunto de setores onde as ações valem, então a negação num setor
 * aparece como uma ação com menos setores (dia na fábrica, A1-14); as linhas do mesmo módulo ficam sob o nome dele.
 */
function EffectiveAccess({ person, directory }: Readonly<{ person: Person; directory: Directory }>) {
  const effective = person.effective;
  if (!effective) return <p>Resumo de acesso indisponível.</p>;
  if (!effective.length) return <p>Nenhuma permissão concedida.</p>;
  return (
    <dl className="ua-effective">
      {[...new Set(effective.map((rule) => rule.moduleId))].map((moduleId) => (
        <div key={moduleId}>
          <dt>{directory.modules.find((module) => module.id === moduleId)?.name ?? moduleId}</dt>
          {effective
            .filter((rule) => rule.moduleId === moduleId)
            .map((rule) => (
              <dd key={rule.scope}>
                <AccessIcon denied={rule.access === "Sem acesso"} />
                <span>
                  {rule.access}
                  {rule.scope && <small>{rule.scope}</small>}
                </span>
              </dd>
            ))}
        </div>
      ))}
    </dl>
  );
}

function PersonDetails({ person, directory, open }: Readonly<Props & { person: Person }>) {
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

type ListProps = Props & {
  people: PersonEntry[] | "error" | null;
  /** Busca recusada pelo servidor: o motivo vem no [nav], no lugar de "Nenhuma pessoa encontrada". */
  refused: boolean;
  nav: React.ReactNode;
  search: string;
  setSearch: (search: string) => void;
  select: (id: string) => void;
};

/** Lista paginada de pessoas, com busca, ao lado do resumo de acesso calculado pelo servidor para a selecionada. */
export function PeopleDirectory({ people, refused, nav, search, setSearch, select, ...props }: Readonly<ListProps>) {
  const { person, directory } = props;
  return (
    <div className="ua-directory">
      <nav className="ua-card ua-person-list" aria-label="Pessoas">
        <h3>Pessoas</h3>
        <input
          type="search"
          aria-label="Buscar pessoa"
          aria-invalid={refused || undefined}
          placeholder="Buscar por nome ou login"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        {people === "error" && <output>Lista de pessoas indisponível.</output>}
        {people === null && <output>Consultando pessoas…</output>}
        {Array.isArray(people) && !people.length && !refused && <p>Nenhuma pessoa encontrada.</p>}
        {Array.isArray(people) &&
          people.map((p) => (
            <button key={p.id} aria-pressed={person?.id === p.id} onClick={() => select(p.id)}>
              <span className="ua-avatar" aria-hidden="true">
                {p.name.slice(0, 1)}
              </span>
              <span>
                {p.name}
                <small>{p.administrator ? "Administrador" : teamNames(directory, p) || "Sem equipe"}</small>
              </span>
            </button>
          ))}
        {nav}
      </nav>
      {person ? <PersonDetails {...props} person={person} /> : <output>Consultando a pessoa…</output>}
    </div>
  );
}

export function PeopleOverview({
  directory,
  admin,
  person,
  version,
}: Readonly<{
  directory: Directory;
  admin: Administration;
  person?: Person;
  version: number;
}>) {
  const api = useApi();
  const [search, setSearch] = useState("");
  const list = usePagedRead<PersonEntry>(api, administrationPaths.people(useDebounced(search)), version, byName);
  const first = Array.isArray(list.items) ? list.items[0]?.id : undefined;
  const { personId, setPerson } = admin;
  // Sem pessoa escolhida, a primeira da lista aparece no detalhe. O valor atual decide, não o desta renderização: um
  // clique feito antes de o efeito rodar já escolheu outra pessoa, e ela fica.
  useEffect(() => {
    if (!personId && first) setPerson((current) => current || first);
  }, [personId, first, setPerson]);
  return (
    <>
      <div className="ua-heading">
        <div>
          <h2>Pessoas e acessos</h2>
          <p>Consulte o que cada pessoa pode ver e fazer.</p>
        </div>
        <div className="ua-tools">
          <button onClick={() => admin.open("history")}>Histórico de acessos</button>
          <button onClick={() => admin.open("profiles")}>Gerenciar perfis</button>
          <button onClick={() => admin.open("teams")}>Gerenciar equipes</button>
          {directory.capabilities.includes("people.write") && (
            <button className="ua-primary" onClick={() => admin.open("newPerson")}>
              Cadastrar usuário
            </button>
          )}
        </div>
      </div>
      {!search && Array.isArray(list.items) && !list.items.length ? (
        <p>Nenhum usuário cadastrado.</p>
      ) : (
        <PeopleDirectory
          people={list.items}
          refused={list.refusal !== null}
          nav={list.nav}
          search={search}
          setSearch={setSearch}
          person={person}
          directory={directory}
          open={admin.open}
          select={admin.select}
        />
      )}
    </>
  );
}
