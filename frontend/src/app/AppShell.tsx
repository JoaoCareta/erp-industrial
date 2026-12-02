import React, { type ReactNode, useCallback, useEffect, useMemo, useState } from "react";
import { createHttpClient } from "../shared/api/http";
import type { Plant } from "../shared/session/PlantSession";
import { forgetPlant, rememberPlant, rememberedPlant } from "./plantPreference";
import { PlantWorkspace, StationHeader } from "./PlantWorkspace";
import { useRoute } from "./navigation";

type Context = { accountId: string; units: Plant[] };

/** Contexto da pessoa: unidades, permissões e unidade escolhida. 401 e 403 fazem o contexto ser relido. */
function useAccountContext(token: () => Promise<string>) {
  const [context, setContext] = useState<Context | null>(null);
  const [selected, select] = useState("");
  const [generation, reload] = useState(0);
  const [message, notify] = useState("");
  const api = useMemo(
    () =>
      createHttpClient({
        token,
        onAccessLost: (path) => {
          if (path !== "me/context") reload((n) => n + 1);
        },
      }),
    [token],
  );
  useEffect(() => {
    let active = true;
    api<Context>("me/context").then(
      (next) => {
        if (!active) return;
        const last = rememberedPlant(next.accountId);
        const current = next.units.length === 1 ? next.units[0] : next.units.find((p) => p.id === last);
        select(current?.id ?? "");
        if (!current) forgetPlant(next.accountId);
        setContext(next);
        notify("");
      },
      (error: Error) => {
        if (!active) return;
        setContext(null);
        notify(error.message);
      },
    );
    return () => {
      active = false;
    };
  }, [api, generation]);
  const choose = useCallback(
    (id: string) => {
      select(id);
      if (context) rememberPlant(context.accountId, id);
    },
    [context],
  );
  return { api, context, selected, choose, message };
}

type Picker = { context: Context; selected: string; choose: (id: string) => void };

function UnitPicker({ context, selected, choose }: Picker) {
  return (
    <label className="unit-picker">
      Trocar unidade
      <select value={selected} onChange={(e) => choose(e.target.value)}>
        <option value="" disabled>
          Escolha uma unidade
        </option>
        {context.units.map((p) => (
          <option key={p.id} value={p.id}>
            {p.name}
          </option>
        ))}
      </select>
    </label>
  );
}

function Controls({
  context,
  plant,
  picker,
  logout,
}: {
  context: Context | null;
  plant?: Plant;
  picker: ReactNode;
  logout: () => void;
}) {
  return (
    <div className="station-controls">
      <div className="station-context">
        {context && context.units.length > 0 && <span>Grupo: {context.units[0].groupName}</span>}
        {plant && !picker && <span>Unidade: {plant.name}</span>}
      </div>
      {plant && picker}
      <button type="button" onClick={logout}>
        Sair
      </button>
    </div>
  );
}

function statusText(message: string, context: Context | null): string {
  if (message) return message;
  if (!context) return "Carregando…";
  return context.units.length ? "Escolha uma unidade" : "Nenhuma unidade liberada";
}

export function AppShell({ token, logout }: { token: () => Promise<string>; logout: () => void }) {
  const { api, context, selected, choose, message } = useAccountContext(token);
  const { route, navigate } = useRoute();
  const plant = context?.units.find((p) => p.id === selected);
  const picker = context && context.units.length > 1 && (
    <UnitPicker
      context={context}
      selected={selected}
      choose={(id) => {
        choose(id);
        navigate({ page: "team" });
      }}
    />
  );
  const controls = <Controls context={context} plant={plant} picker={picker} logout={logout} />;
  if (context && plant) {
    return (
      <PlantWorkspace
        key={plant.id}
        session={{ plant, accountId: context.accountId, api, navigate }}
        route={route}
        controls={controls}
      />
    );
  }
  return (
    <>
      <StationHeader controls={controls} />
      <main className="workspace-content">
        <h1 key={message || (context ? "ready" : "loading")} className="workspace-status">
          {statusText(message, context)}
        </h1>
        {picker}
        {context?.units.length === 0 && <p>Fale com o administrador para solicitar acesso.</p>}
      </main>
    </>
  );
}
