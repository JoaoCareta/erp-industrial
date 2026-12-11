import React, { type ReactNode, useCallback, useEffect, useMemo, useState } from "react";
import { ApiError, createHttpClient, Status } from "@erp/shared/api/http";
import type { Plant } from "@erp/shared/session/PlantSession";
import { forgetPlant, rememberPlant, rememberedPlant } from "./plantPreference";
import { PlantWorkspace, StationHeader } from "./PlantWorkspace";
import { useRoute } from "./navigation";

/** Intervalo da conferência do contexto da sessão, com a aba visível. */
const CONTEXT_CHECK_MS = 10_000;

type Context = { accountId: string; units: Plant[] };

/** O primeiro acesso sem rede (ou com o servidor fora do ar); a conferência seguinte tenta de novo sozinha. */
const OFFLINE = "Sem conexão com o servidor. A tela volta sozinha quando a rede voltar.";

/** Falha de rede, ou do servidor fora do ar: passageira, não diz nada sobre o acesso da pessoa (só 401 e 403 dizem). */
const transient = (error: unknown) =>
  !(error instanceof ApiError) || (error.status !== Status.UNAUTHORIZED && error.status !== Status.FORBIDDEN);

/**
 * Contexto da pessoa: unidades, permissões e unidade escolhida. 401 e 403 fazem o contexto ser relido, e a
 * cada 10 s com a aba visível, no foco e ao voltar à aba ele é relido para aplicar permissões alteradas.
 */
function useAccountContext(token: () => Promise<string>) {
  const [context, setContext] = useState<Context | null>(null);
  const [selected, setSelected] = useState("");
  const [generation, setGeneration] = useState(0);
  const [message, setMessage] = useState("");
  const api = useMemo(
    () =>
      createHttpClient({
        token,
        onAccessLost: (path) => {
          if (path !== "me/context") setGeneration((n) => n + 1);
        },
      }),
    [token],
  );
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let pending = false;
    async function refresh() {
      if (pending) return;
      pending = true;
      // Uma resposta retida no caminho não trava as releituras seguintes: cada uma expira no intervalo da conferência.
      const request = AbortSignal.any([signal, AbortSignal.timeout(CONTEXT_CHECK_MS)]);
      try {
        const next = await api<Context>("me/context", "GET", undefined, request);
        const current = next.units.length === 1 ? next.units[0] : rememberedPlant(next.accountId, next.units);
        setSelected(current?.id ?? "");
        if (!current) forgetPlant(next.accountId);
        setContext(next);
        setMessage("");
      } catch (error) {
        if (request.aborted) return;
        // Dia na fábrica, A2-18: sem rede, a unidade já aberta continua na tela, com o que a pessoa escolheu ou digitou.
        const passing = transient(error);
        setContext((current) => (passing ? current : null));
        setMessage(passing ? OFFLINE : (error as Error).message);
      } finally {
        pending = false;
      }
    }
    const visible = () => {
      if (document.visibilityState === "visible") void refresh();
    };
    void refresh();
    const timer = window.setInterval(visible, CONTEXT_CHECK_MS);
    window.addEventListener("focus", visible);
    document.addEventListener("visibilitychange", visible);
    return () => {
      controller.abort();
      window.clearInterval(timer);
      window.removeEventListener("focus", visible);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [api, generation]);
  const choose = useCallback(
    (id: string) => {
      setSelected(id);
      if (context) rememberPlant(context.accountId, context.units, id);
    },
    [context],
  );
  return { api, context, selected, choose, message };
}

type Picker = { context: Context; selected: string; choose: (id: string) => void };

function UnitPicker({ context, selected, choose }: Readonly<Picker>) {
  return (
    <label className="unit-picker">
      Trocar unidade{" "}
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

function SignOutIcon() {
  return (
    <svg
      aria-hidden="true"
      focusable="false"
      width="16"
      height="16"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.75"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d="M10 4H5v16h5M9 12h12m-5-5 5 5-5 5" />
    </svg>
  );
}

/** Grupo da unidade escolhida (ou da primeira), a unidade e o botão Sair na mesma faixa. */
function Controls({
  context,
  plant,
  picker,
  logout,
}: Readonly<{
  context: Context | null;
  plant?: Plant;
  picker: ReactNode;
  logout: () => void;
}>) {
  const groupName = (plant ?? context?.units[0])?.groupName;
  return (
    <div className="station-controls">
      {groupName !== undefined && (
        <div className="station-context">
          <dl>
            <div>
              <dt>Grupo</dt>
              <dd>{groupName}</dd>
            </div>
            {plant && !picker && (
              <div>
                <dt>Unidade</dt>
                <dd>{plant.name}</dd>
              </div>
            )}
          </dl>
          {plant && picker}
        </div>
      )}
      <button type="button" onClick={logout}>
        <SignOutIcon />
        Sair
      </button>
    </div>
  );
}

/**
 * Uma permissão alterada remonta a unidade: descarta dados, detalhes e rascunhos, mas mantém a rota. A lista de setores
 * não entra: um setor criado ou excluído chega pela sessão sem apagar o que alguém digita.
 */
function accessRevision(plant: Plant): string {
  return plant.accessRevision ?? JSON.stringify(plant.actions);
}

function statusText(message: string, context: Context | null): string {
  if (message) return message;
  if (!context) return "Carregando…";
  return context.units.length ? "Escolha uma unidade" : "Nenhuma unidade liberada";
}

export function AppShell({ token, logout }: Readonly<{ token: () => Promise<string>; logout: () => void }>) {
  const { api, context, selected, choose, message } = useAccountContext(token);
  const { route, navigate, replace } = useRoute();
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
        key={context.accountId + "/" + plant.id + "/" + accessRevision(plant)}
        session={{ plant, accountId: context.accountId, api, navigate }}
        route={route}
        redirect={replace}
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
