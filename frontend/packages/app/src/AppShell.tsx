import React, { type ReactNode, useCallback, useEffect, useMemo, useState } from "react";
import { ApiError, createHttpClient, Status } from "@erp/shared/api/http";
import { withSignals } from "@erp/shared/api/signals";
import type { Plant } from "@erp/shared/session/PlantSession";
import { currentPlant, forgetPlant, keepPlant, rememberPlant, rememberedPlant } from "./plantPreference";
import { PlantWorkspace, StationHeader } from "./PlantWorkspace";
import { allowedRoute } from "./menu";
import { useRoute } from "./navigation";
import { useUnsavedEdits } from "./ReloadGuard";
import { NoUnit, UnitChoices, UnitPicker, type Context } from "./UnitChoice";

/** Intervalo da conferência do contexto da sessão, com a aba visível. */
const CONTEXT_CHECK_MS = 10_000;

/** O primeiro acesso sem rede (ou com o servidor fora do ar); a conferência seguinte tenta de novo sozinha. */
const OFFLINE = "Sem conexão com o servidor. A tela volta sozinha quando a rede voltar.";
/** O mesmo aviso com a unidade aberta: a tela e o que foi digitado ficam. */
const OFFLINE_OPEN = "Sem conexão com o servidor. O que você digitou continua na tela.";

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
      const limit = AbortSignal.timeout(CONTEXT_CHECK_MS);
      try {
        const next = await withSignals([signal, limit], (request) =>
          api<Context>("me/context", "GET", undefined, request),
        );
        setSelected((selected) => currentPlant(selected, next));
        if (!rememberedPlant(next.accountId, next.units)) forgetPlant(next.accountId);
        setContext(next);
        setMessage("");
      } catch (error) {
        if (signal.aborted || limit.aborted) return;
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
  useEffect(() => {
    // Com uma unidade só não há o que lembrar: ela abre direto.
    if (context && context.units.length > 1) keepPlant(context.accountId, context.units, selected);
  }, [context, selected]);
  const choose = useCallback(
    (id: string) => {
      setSelected(id);
      if (context) rememberPlant(context.accountId, context.units, id);
    },
    [context],
  );
  return { api, context, selected, choose, message };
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

type ShellProps = { token: () => Promise<string>; logout: () => void; user?: string };

export function AppShell({ token, logout, user }: Readonly<ShellProps>) {
  const { api, context, selected, choose, message } = useAccountContext(token);
  const edits = useUnsavedEdits();
  const { route, previous, denied, navigate, replace } = useRoute(edits);
  const plant = context?.units.find((p) => p.id === selected);
  /** Outra unidade abre no Painel dela, ou na primeira tela liberada. */
  const pick = (id: string) =>
    edits.ask(() => {
      const unit = context?.units.find((p) => p.id === id);
      choose(id);
      navigate((unit && allowedRoute({ page: "dashboard" }, unit)) ?? { page: "dashboard" });
    });
  const several = context !== null && context.units.length > 1;
  const picker = several && <UnitPicker context={context} selected={selected} choose={pick} />;
  // Sair também pergunta: com algo digitado, o aviso do navegador viria só depois de a sessão começar a encerrar.
  const leave = () => edits.ask(logout);
  const controls = <Controls context={context} plant={plant} picker={picker} logout={leave} />;
  if (context && plant) {
    return (
      <>
        <PlantWorkspace
          key={context.accountId + "/" + plant.id + "/" + accessRevision(plant)}
          session={{ plant, accountId: context.accountId, api, navigate, previous }}
          route={route}
          redirect={replace}
          denied={denied}
          controls={controls}
          edits={edits}
        />
        {edits.dialog}
        <p className="station-offline">
          <output>{message && OFFLINE_OPEN}</output>
        </p>
      </>
    );
  }
  return (
    <>
      <StationHeader controls={controls} />
      <main className="workspace-content">
        <h1 key={message || (context ? "ready" : "loading")} className="workspace-status">
          {statusText(message, context)}
        </h1>
        {several && <UnitChoices context={context} choose={choose} />}
        {context?.units.length === 0 && <NoUnit user={user} logout={logout} />}
      </main>
    </>
  );
}
