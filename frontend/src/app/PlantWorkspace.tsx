import React, { useMemo } from "react";
import { plantClient } from "../shared/api/http";
import type { Route } from "../shared/navigation/routes";
import { PlantSessionContext, type PlantSession } from "../shared/session/PlantSession";
import { allowedRoute, menu, menuPage, visibleMenu } from "./menu";
import { PageContent } from "./pages";

export function StationHeader({ controls, children }: { controls: React.ReactNode; children?: React.ReactNode }) {
  return (
    <header className="station-header">
      <div className="station-bar">
        <div className="station-brand">
          <strong>ERP Fábrica</strong>
          <span>Estação de turno</span>
        </div>
        {children}
        {controls}
      </div>
    </header>
  );
}

/** Tela de uma unidade: menu pelas permissões e a rota atual. Cada tela lê a sessão por contexto React. */
export function PlantWorkspace({
  session,
  route,
  controls,
}: {
  session: PlantSession;
  route: Route;
  controls: React.ReactNode;
}) {
  const { plant, api: rootApi, accountId, navigate } = session;
  const api = useMemo(() => plantClient(rootApi, plant.id), [rootApi, plant.id]);
  const value = useMemo(() => ({ plant, accountId, api, navigate }), [plant, accountId, api, navigate]);
  const current = allowedRoute(route, plant);
  const entries = visibleMenu(plant);
  const page = menuPage(current);
  const label = menu.find((entry) => entry.page === page)?.label;
  return (
    <PlantSessionContext.Provider value={value}>
      <StationHeader controls={controls}>
        {entries.length > 1 && (
          <nav className="station-nav" aria-label="Menu principal">
            {entries.map((entry) => (
              <button
                key={entry.page}
                type="button"
                aria-label={entry.label}
                aria-current={entry.page === page ? "page" : undefined}
                onClick={() => navigate({ page: entry.page } as Route)}
              >
                {entry.page === "orders" ? (
                  <>
                    <span className="nav-order-long">{entry.label}</span>
                    <span className="nav-order-short">Ordens</span>
                  </>
                ) : (
                  entry.label
                )}
              </button>
            ))}
          </nav>
        )}
      </StationHeader>
      <main className="workspace-content" key={JSON.stringify(current)}>
        {page !== "orders" && page !== "kanban" && <h1>{label}</h1>}
        <PageContent route={current} />
      </main>
    </PlantSessionContext.Provider>
  );
}
