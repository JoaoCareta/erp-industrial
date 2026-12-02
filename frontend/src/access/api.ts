import { urlPath, type ApiClient } from "../shared/api/http";
import type { components } from "../shared/api/schema";

export type TeamMember = { id: string; name: string; role: string | null };
export type GrantPage = components["schemas"]["GrantPage"];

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
