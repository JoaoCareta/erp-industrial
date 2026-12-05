import { urlPath, type ApiClient } from "../shared/api/http";
import type { components } from "../shared/api/schema";

export type TeamMember = { id: string; name: string; role: string | null };
export type AuditPage = components["schemas"]["AuditPage"];

export const accessPaths = {
  team: (sector: string) => urlPath("sectors", sector, "team"),
};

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
