import React, { useEffect, useRef, useState } from "react";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi, usePlantSession } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import { AccessHistory } from "./AccessHistory";
import type { Directory, Person, Team } from "../domain/administration";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { OperatorPreview } from "./OperatorPreview";
import { PeopleOverview } from "./PeopleDirectory";
import { PersonEditor } from "./PersonEditor";
import { profileScreen, ProfilesOverview } from "./Profiles";
import { TeamsOverview } from "./TeamDirectory";
import { TeamEditor } from "./TeamEditor";
import { useAdministration, type Administration } from "./useAdministration";
import "../administration.css";

type ScreenProps = { directory: Directory; admin: Administration };
type Versioned = ScreenProps & { version: number };

function focusFeedback(notice: HTMLDivElement | null) {
  notice?.focus();
}

function personScreen({ directory, admin, person }: ScreenProps & { person?: Person }) {
  const { screen, busy, open, submit } = admin;
  const cancel = () => open("people");
  if (screen === "newPerson")
    return (
      <PersonEditor
        key="newPerson"
        directory={directory}
        busy={busy}
        refusal={admin.refusal("people")}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "people", mode: "create", data })}
      />
    );
  if (!person) return null;
  if (screen === "editPerson")
    return (
      <PersonEditor
        key={person.id}
        directory={directory}
        person={person}
        busy={busy}
        refusal={admin.refusal("people")}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "people", mode: "edit", item: person, data })}
      />
    );
  if (screen === "deletePerson")
    return (
      <DeleteConfirmation
        name={person.name}
        kind="people"
        busy={busy}
        confirm={() => void submit({ kind: "people", mode: "delete", item: person })}
        cancel={cancel}
      />
    );
  if (screen === "preview") return <OperatorPreview person={person} back={cancel} />;
  return null;
}

function teamScreen({ directory, admin, team }: ScreenProps & { team?: Team }) {
  const { screen, busy, open, submit } = admin;
  const cancel = () => open("teams");
  const naming = { refused: admin.refusedName === "teams", edited: () => admin.edited("teams") };
  if (screen === "newTeam")
    return (
      <TeamEditor
        key="newTeam"
        directory={directory}
        busy={busy}
        naming={naming}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "teams", mode: "create", data })}
      />
    );
  if (!team) return null;
  if (screen === "editTeam")
    return (
      <TeamEditor
        key={team.id}
        directory={directory}
        team={team}
        busy={busy}
        naming={naming}
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "teams", mode: "edit", item: team, data })}
      />
    );
  if (screen === "deleteTeam")
    return (
      <DeleteConfirmation
        name={team.name}
        kind="teams"
        busy={busy}
        users={team.memberIds.length}
        confirm={() => void submit({ kind: "teams", mode: "delete", item: team })}
        cancel={cancel}
      />
    );
  return null;
}

function overviewScreen({ directory, admin, person, version }: Versioned & { person?: Person }) {
  if (admin.screen === "history") return <AccessHistory back={() => admin.open("people")} directory={directory} />;
  if (admin.screen === "teams") return <TeamsOverview directory={directory} admin={admin} />;
  if (admin.screen === "profiles") return <ProfilesOverview directory={directory} admin={admin} />;
  return <PeopleOverview directory={directory} admin={admin} person={person} version={version} />;
}

/** Tela da lista que o erro deixa recarregar: equipes, perfis ou pessoas. */
function listScreen(screen: string) {
  const s = screen.toLowerCase();
  if (s.includes("team")) return "teams";
  if (s.includes("profile")) return "profiles";
  return "people";
}

function AdministrationScreen({ directory, admin, version }: Readonly<Versioned>) {
  const api = useApi();
  const detail = useRead<Person>(api, admin.personId ? administrationPaths.person(admin.personId) : null, version);
  const read = loaded(detail.value);
  const person = read?.id === admin.personId ? read : undefined;
  const team = directory.teams.find((t) => t.id === admin.teamId);
  const profile = directory.profiles.find((p) => p.id === admin.profileId);
  return (
    personScreen({ directory, admin, person }) ??
    teamScreen({ directory, admin, team }) ??
    profileScreen({ directory, admin, profile }) ??
    overviewScreen({ directory, admin, person, version })
  );
}

/** Every displayed grant and preview field comes from the server for the selected plant and account. */
export function UserAdministration() {
  const api = useApi();
  const { value, reload, refresh } = useRead<Directory>(api, administrationPaths.directory);
  useSectorsRefresh(refresh);
  // Cada comando confirmado relê o diretório, a lista de pessoas e a ficha aberta.
  const [version, setVersion] = useState(0);
  const admin = useAdministration(api, () => {
    refresh();
    setVersion((n) => n + 1);
  });
  const { message, fault, reloadable, busy, screen, open } = admin;
  const feedback = message && (
    <div className="ua-feedback" role={fault ? "alert" : "status"} tabIndex={-1} ref={focusFeedback}>
      {message}
      {reloadable && (
        <button
          disabled={busy}
          onClick={() => {
            open(listScreen(screen));
            reload();
          }}
        >
          Recarregar cadastros
        </button>
      )}
    </div>
  );
  if (value === "error")
    return (
      <div className="ua-section">
        {feedback}
        <StatusLine>Administração de usuários indisponível.</StatusLine>
        <button onClick={reload}>Tentar novamente</button>
      </div>
    );
  if (!value)
    return (
      <div className="ua-section">
        {feedback}
        <StatusLine>Consultando usuários e equipes…</StatusLine>
      </div>
    );
  return (
    <div className="ua-section">
      {!fault && feedback}
      <AdministrationScreen directory={value} admin={admin} version={version} />
      {fault && feedback}
    </div>
  );
}

/**
 * Os setores da sessão mudam quando outra sessão cria ou exclui um (V01: a tela não remonta): relê o diretório mantendo o
 * que está na tela, então listas e o select "Setor" acompanham sem perder o rascunho (revalidação RAN02).
 */
function useSectorsRefresh(refresh: () => void) {
  const sectors = usePlantSession()
    .plant.sectors.map((s) => s.id + ":" + s.name)
    .join("|");
  const seen = useRef(sectors);
  useEffect(() => {
    if (seen.current === sectors) return;
    seen.current = sectors;
    refresh();
  }, [sectors, refresh]);
}
