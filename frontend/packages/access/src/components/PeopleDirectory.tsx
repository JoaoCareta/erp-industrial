import React, { useEffect, useState } from "react";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { profileName, teamNames, type Directory, type Person, type PersonEntry } from "../domain/administration";
import { initials } from "../domain/initials";
import { CreateButton } from "./CreateButton";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { RefusedReason } from "./EditorParts";
import { EffectiveAccess } from "./EffectiveAccess";
import type { Administration } from "./useAdministration";
import { usePeopleSearch } from "./usePeopleSearch";

/** A ficha da pessoa escolhida, que o servidor manda à parte da lista. */
export type PersonRead = { value?: Person; failed: boolean; retry: () => void };
type Props = { directory: Directory; admin: Administration };

function PersonDetails({ person, directory, admin }: Readonly<Props & { person: Person }>) {
  const can = directory.capabilities;
  const { arrival, busy, open, submit } = admin;
  const [removing, setRemoving] = useState(false);
  const refusal = admin.refusal("people");
  return (
    <section className="ua-card ua-detail">
      <div className="ua-heading">
        <div>
          {/* No celular a ficha fica abaixo da lista: a escolha leva até ela. */}
          <h3 key={arrival.visit} tabIndex={-1} ref={arrival.id === person.id ? goTo : undefined}>
            {person.name}
          </h3>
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
          <button
            className="danger"
            disabled={busy}
            aria-describedby={refusal.fields.includes("administrator") ? "ua-removal-refusal" : undefined}
            onClick={() => setRemoving(true)}
          >
            Excluir usuário
          </button>
        )}
      </div>
      <RefusedReason refusal={refusal} name="administrator" id="ua-removal-refusal" />
      {removing && (
        <DeleteConfirmation
          name={person.name}
          kind="people"
          confirm={() => void submit({ kind: "people", mode: "delete", item: person })}
          close={() => setRemoving(false)}
        />
      )}
    </section>
  );
}

type ListProps = Props & {
  person: PersonRead;
  people: PersonEntry[] | "error" | null;
  retry: () => void;
  /** Busca recusada pelo servidor: o motivo vem no [nav], no lugar de "Nenhuma pessoa encontrada". */
  refused: boolean;
  nav: React.ReactNode;
  search: string;
  setSearch: (search: string) => void;
};

/** Lista paginada de pessoas, com busca, ao lado do resumo de acesso calculado pelo servidor para a selecionada. */
function PeopleDirectory({ people, retry, refused, nav, search, setSearch, person, ...props }: Readonly<ListProps>) {
  const { directory, admin } = props;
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
        {people === "error" && <ReadError retry={retry} message="Não foi possível carregar a lista de pessoas." />}
        {people === null && <output>Consultando pessoas…</output>}
        {Array.isArray(people) && !people.length && !refused && <p>Nenhuma pessoa encontrada.</p>}
        {Array.isArray(people) &&
          people.map((p) => (
            <button key={p.id} aria-pressed={person.value?.id === p.id} onClick={() => admin.select(p.id)}>
              <span className="team-initials" aria-hidden="true">
                {initials(p.name)}
              </span>
              <span>
                {p.name}
                <small>{p.administrator ? "Administrador" : teamNames(directory, p) || "Sem equipe"}</small>
              </span>
            </button>
          ))}
        {nav}
      </nav>
      {person.value && <PersonDetails {...props} person={person.value} />}
      {person.failed && <ReadError retry={person.retry} message="Não foi possível carregar a ficha da pessoa." />}
      {!person.value && !person.failed && <output>Consultando a pessoa…</output>}
    </div>
  );
}

export function PeopleOverview({
  directory,
  admin,
  person,
  version,
}: Readonly<Props & { person: PersonRead; version: number }>) {
  const { search, setSearch, list } = usePeopleSearch(version);
  const first = Array.isArray(list.items) ? list.items[0]?.id : undefined;
  const { personId, setPerson } = admin;
  // Sem pessoa escolhida, a primeira da lista aparece no detalhe. O valor atual decide, não o desta renderização: um
  // clique feito antes de o efeito rodar já escolheu outra pessoa, e ela fica.
  useEffect(() => {
    if (!personId && first) setPerson((current) => current || first);
  }, [personId, first, setPerson]);
  return (
    <>
      <div className="page-actions">
        <h2>Pessoas e acessos</h2>
        {directory.capabilities.includes("people.write") && (
          <CreateButton admin={admin} screen="newPerson">
            Cadastrar usuário
          </CreateButton>
        )}
      </div>
      {!search && Array.isArray(list.items) && !list.items.length ? (
        <p>Nenhum usuário cadastrado.</p>
      ) : (
        <PeopleDirectory
          people={list.items}
          retry={list.reload}
          refused={list.refusal !== null}
          nav={list.nav}
          search={search}
          setSearch={setSearch}
          person={person}
          directory={directory}
          admin={admin}
        />
      )}
    </>
  );
}
