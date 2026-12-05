import { urlPath, type ApiClient } from "../shared/api/http";
import type { components } from "../shared/api/schema";

export type TeamMember = { id: string; name: string; role: string | null };
export type GrantPage = components["schemas"]["GrantPage"];
export type AuditPage = components["schemas"]["AuditPage"];

export const accessPaths = {
  team: (sector: string) => urlPath("sectors", sector, "team"),
  grants: "operational-access",
};

export function decideGrant(
  api: ApiClient,
  decision: { account: string; action: string; requestId: string; enabled: boolean; reason: string },
) {
  const { account, action, ...body } = decision;
  return api(urlPath("operational-access", account, action), "PUT", body);
}

const administration = "user-administration";

export const administrationPaths = {
  directory: administration,
  people: (search: string) =>
    urlPath(administration, "people") + (search.trim() ? `?q=${encodeURIComponent(search.trim())}` : ""),
  person: (id: string) => urlPath(administration, "people", id),
  preview: (person: string) => urlPath(administration, "people", person, "preview"),
  history: (before?: number) => urlPath(administration, "history") + (before === undefined ? "" : `?before=${before}`),
};

/** Creates (POST with the client id), updates (PUT) or deletes (DELETE) with the confirmed revision. */
export function saveDirectoryEntry(
  api: ApiClient,
  command: {
    kind: "people" | "teams" | "profiles" | "sectors";
    mode: "create" | "edit" | "delete";
    id: string;
    body?: object;
  },
) {
  const { kind, mode, id, body } = command;
  if (mode === "create") return api(urlPath(administration, kind), "POST", { ...body, id });
  const path = urlPath(administration, kind, id);
  if (body === undefined) return api(path, "DELETE");
  return api(path, mode === "delete" ? "DELETE" : "PUT", body);
}
