import React from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { administrationPaths } from "../api";
import { AccessHistory } from "./AccessHistory";
import type { Directory, Person, Team } from "../domain/administration";
import { DeleteConfirmation } from "./DeleteConfirmation";
import { OperatorPreview } from "./OperatorPreview";
import { PeopleDirectory } from "./PeopleDirectory";
import { PersonEditor } from "./PersonEditor";
import { profileScreen, ProfilesOverview } from "./Profiles";
import { TeamsOverview } from "./TeamDirectory";
import { TeamEditor } from "./TeamEditor";
import { useAdministration, type Administration } from "./useAdministration";
import "../administration.css";

type ScreenProps = { directory: Directory; admin: Administration };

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
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "people", mode: "edit", item: person, data })}
      />
    );
  if (screen === "deletePerson")
    return (
      <DeleteConfirmation
        name={person.name}
        person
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
  if (screen === "newTeam")
    return (
      <TeamEditor
        key="newTeam"
        directory={directory}
        busy={busy}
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
        onCancel={cancel}
        onSave={(data) => void submit({ kind: "teams", mode: "edit", item: team, data })}
      />
    );
  if (screen === "deleteTeam")
    return (
      <DeleteConfirmation
        name={team.name}
        person={false}
        busy={busy}
        confirm={() => void submit({ kind: "teams", mode: "delete", item: team })}
        cancel={cancel}
      />
    );
  return null;
}

function PeopleOverview({ directory, admin, person }: ScreenProps & { person?: Person }) {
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
      {person ? (
        <PeopleDirectory person={person} directory={directory} open={admin.open} select={admin.select} />
      ) : (
        <p>Nenhum usuário cadastrado.</p>
      )}
    </>
  );
}

function AdministrationScreen({ directory, admin }: ScreenProps) {
  const person = directory.people.find((p) => p.id === admin.personId) ?? directory.people.at(0);
  const team = directory.teams.find((t) => t.id === admin.teamId);
  const profile = directory.profiles.find((p) => p.id === admin.profileId);
  return (
    personScreen({ directory, admin, person }) ??
    teamScreen({ directory, admin, team }) ??
    profileScreen({ directory, admin, profile }) ??
    (admin.screen === "history" ? (
      <AccessHistory back={() => admin.open("people")} />
    ) : admin.screen === "teams" ? (
      <TeamsOverview directory={directory} admin={admin} />
    ) : admin.screen === "profiles" ? (
      <ProfilesOverview directory={directory} admin={admin} />
    ) : (
      <PeopleOverview directory={directory} admin={admin} person={person} />
    ))
  );
}

/** Every displayed grant and preview field comes from the server for the selected plant and account. */
export function UserAdministration() {
  const api = useApi();
  const { value, reload, refresh } = useRead<Directory>(api, administrationPaths.directory);
  const admin = useAdministration(api, refresh);
  const { message, fault, busy, screen, open } = admin;
  const feedback = message && (
    <div className="ua-feedback" role={fault ? "alert" : "status"} tabIndex={-1} ref={focusFeedback}>
      {message}
      {fault && (
        <button
          disabled={busy}
          onClick={() => {
            const s = screen.toLowerCase();
            open(s.includes("team") ? "teams" : s.includes("profile") ? "profiles" : "people");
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
        <p role="status">Administração de usuários indisponível.</p>
        <button onClick={reload}>Tentar novamente</button>
      </div>
    );
  if (!value)
    return (
      <div className="ua-section">
        {feedback}
        <p role="status">Consultando usuários e equipes…</p>
      </div>
    );
  return (
    <div className="ua-section">
      {!fault && feedback}
      <AdministrationScreen directory={value} admin={admin} />
      {fault && feedback}
    </div>
  );
}
