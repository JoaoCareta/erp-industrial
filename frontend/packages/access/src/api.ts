import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";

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
  history: (filter: HistoryFilter = {}, before?: number) => {
    const chosen = Object.entries({ ...filter, before: before?.toString() }).filter((pair): pair is [string, string] =>
      Boolean(pair[1]),
    );
    return urlPath(administration, "history") + (chosen.length ? "?" + new URLSearchParams(chosen).toString() : "");
  },
};

/** Quem fez e o período (dias da fábrica, os dois inclusive); o vazio não filtra. */
export type HistoryFilter = { person?: string; from?: string; until?: string };

/**
 * Creates (POST with the client id), updates (PUT with the revision in the body) or deletes (DELETE with the revision in
 * the URL: a proxy may drop the body of a DELETE; the deletion of a sector sends none).
 */
export function saveDirectoryEntry(
  api: ApiClient,
  command: {
    kind: "people" | "teams" | "profiles" | "sectors";
    mode: "create" | "edit" | "delete";
    id: string;
    body?: object;
    revision?: number;
  },
) {
  const { kind, mode, id, body, revision } = command;
  if (mode === "create") return api(urlPath(administration, kind), "POST", { ...body, id });
  const path = urlPath(administration, kind, id);
  if (mode === "delete") return api(revision === undefined ? path : `${path}?revision=${revision}`, "DELETE");
  return api(path, "PUT", body);
}
