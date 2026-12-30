import React, { type ReactElement } from "react";
import { render } from "@testing-library/react";
import { vi } from "vitest";
import type { ApiClient } from "../../packages/shared/src/api/http";
import { PlantSessionContext, type Action, type PlantSession } from "../../packages/shared/src/session/PlantSession";

type Options = {
  api: ApiClient | ((path: string, method?: string, body?: unknown, signal?: AbortSignal) => Promise<unknown>);
  actions?: Action[];
  timeZone?: string;
  accountId?: string;
  plantId?: string;
  /** Unidade com administração de usuários: as ações seguem o perfil por setor. */
  managed?: boolean;
};

/** Renderiza uma tela de contexto dentro de uma unidade, com a navegação espionada. */
export function renderWithPlant(ui: ReactElement, options: Options) {
  const navigate = vi.fn();
  const session: PlantSession = {
    plant: {
      id: options.plantId ?? "plant",
      name: "Fábrica",
      groupName: "Grupo",
      timeZone: options.timeZone,
      actions: options.actions ?? [],
      sectors: [],
      managed: options.managed ?? false,
      accessRevision: "1",
    },
    accountId: options.accountId ?? "account",
    api: options.api as ApiClient,
    navigate,
  };
  const wrap = (node: ReactElement) => <PlantSessionContext value={session}>{node}</PlantSessionContext>;
  const view = render(wrap(ui));
  return { ...view, navigate, rerender: (next: ReactElement) => view.rerender(wrap(next)) };
}
