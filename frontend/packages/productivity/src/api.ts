import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { EntryValues } from "@erp/shared/ui/entryValues";
import { maintenanceBody } from "./domain/machines";
import type { Period } from "./domain/productivity";

const machine = (id: string) => urlPath("productivity", "machines", id);
const preventive = (machineId: string, id: string) => machine(machineId) + "/" + urlPath("preventives", id);
const maintenance = (id: string) => urlPath("productivity", "maintenance", id);

export const productivityPaths = {
  report: (period: Period) => "productivity?" + new URLSearchParams(period),
  /** Os apontamentos de uma pessoa; com [sector], só os dele. */
  personReports: (id: string, period: Period, sector: string) =>
    urlPath("productivity", "people", id, "reports") +
    "?" +
    new URLSearchParams({ ...period, ...(sector && { sector }) }),
  machines: "productivity/machines",
  maintenance: (period: Period) => "productivity/maintenance?" + new URLSearchParams(period),
};

export const saveMachine = (api: ApiClient, id: string, body: unknown) => api(machine(id), "PUT", body);

export const removeMachine = (api: ApiClient, id: string) => api(machine(id), "DELETE");

export const savePreventive = (api: ApiClient, machineId: string, id: string, body: unknown) =>
  api(preventive(machineId, id), "PUT", body);

export const removePreventive = (api: ApiClient, machineId: string, id: string) =>
  api(preventive(machineId, id), "DELETE");

export const recordMaintenance = (api: ApiClient, id: string, values: EntryValues) =>
  api(maintenance(id), "PUT", maintenanceBody(values));

export const reverseMaintenance = (api: ApiClient, id: string) => api(maintenance(id) + "/reversal", "PUT");
