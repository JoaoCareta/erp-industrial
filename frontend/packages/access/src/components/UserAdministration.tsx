import React, { useEffect, useRef, useState } from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { Tabs } from "@erp/shared/ui/Tabs";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi, usePlantSession } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import { AccessHistory } from "./AccessHistory";
import type { Directory, Person, Team } from "../domain/administration";
import { OperatorPreview } from "./OperatorPreview";
import { PeopleOverview, type PersonRead } from "./PeopleDirectory";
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
  const cancel = () => open("people", person?.id ?? "new");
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
  if (screen === "preview") return <OperatorPreview person={person} back={cancel} />;
  return null;
}

function teamScreen({ directory, admin, team }: ScreenProps & { team?: Team }) {
  const { screen, busy, open, submit } = admin;
  const cancel = () => open("teams", team?.id ?? "new");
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
  return null;
}

const tabs = [
  { id: "people", label: "Pessoas" },
  { id: "profiles", label: "Perfis" },
  { id: "teams", label: "Equipes e setores" },
  { id: "history", label: "Histórico" },
] as const;
const PANEL = "ua-panel";

type OverviewProps = Versioned & { person: PersonRead };

function overviewTab({ directory, admin, person, version }: OverviewProps) {
  if (admin.screen === "history") return <AccessHistory directory={directory} />;
  if (admin.screen === "teams") return <TeamsOverview directory={directory} admin={admin} />;
  if (admin.screen === "profiles") return <ProfilesOverview directory={directory} admin={admin} />;
  return <PeopleOverview directory={directory} admin={admin} person={person} version={version} />;
}

/** As quatro listas de Permissões, uma por aba; o cadastro aberto e a prévia ocupam a tela inteira. */
function Overview(props: Readonly<OverviewProps>) {
  const { admin } = props;
  const current = tabs.find((tab) => tab.id === admin.screen)?.id ?? "people";
  return (
    <>
      <Tabs label="Permissões" tabs={tabs} current={current} choose={admin.open} panel={PANEL} />
      <div id={PANEL} className="ua-section" role="tabpanel" aria-labelledby={PANEL + "-tab-" + current}>
        {overviewTab(props)}
      </div>
    </>
  );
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
  const shown = { value: person, failed: detail.value === "error", retry: detail.reload };
  const team = directory.teams.find((t) => t.id === admin.teamId);
  const profile = directory.profiles.find((p) => p.id === admin.profileId);
  return (
    personScreen({ directory, admin, person }) ??
    teamScreen({ directory, admin, team }) ??
    profileScreen({ directory, admin, profile }) ?? (
      <Overview directory={directory} admin={admin} person={shown} version={version} />
    )
  );
}

/** Every displayed grant and preview field comes from the server for the selected plant and account. */
export function UserAdministration({ tab }: Readonly<{ tab?: "teams" }>) {
  const api = useApi();
  const { value, reload, refresh } = useRead<Directory>(api, administrationPaths.directory);
  useSectorsRefresh(refresh);
  // Cada comando confirmado relê o diretório, a lista de pessoas e a ficha aberta.
  const [version, setVersion] = useState(0);
  const changed = () => {
    refresh();
    setVersion((n) => n + 1);
  };
  const admin = useAdministration(api, changed, tab);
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
        <ReadError retry={reload} message="Não foi possível carregar os usuários e as equipes." />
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
