import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, it } from "vitest";
import { numberLimits } from "@erp/shared/domain/numberLimits";
import { UNIT_PRICE_CENTS, WHOLE_BPS } from "@erp/shared/format/money";
import { KITS_MAX } from "@erp/shared/format/quantity";

type Schema = { maximum?: number; maxItems?: number; properties?: Record<string, Schema> };
type Contract = {
  paths: Record<string, { put: { requestBody: { content: { "application/json": { schema: Schema } } } } }>;
  components: { schemas: Record<string, Schema> };
};
const contract = JSON.parse(readFileSync(resolve(import.meta.dirname, "../../docs/openapi.json"), "utf8")) as Contract;
const field = (schema: string, name: string) => contract.components.schemas[schema]?.properties?.[name]?.maximum;

/** O `TextLimitsTest` confere os números de todos os pedidos do contrato contra o servidor; aqui basta um campo de cada limite. */
it("os limites numéricos das telas são os do contrato", () => {
  const sector = contract.paths["/api/units/{plant}/user-administration/sectors/{id}"].put.requestBody;
  const rates = contract.components.schemas["ChannelChange"]?.properties?.["rates"]?.properties;
  expect({ ...numberLimits, kits: KITS_MAX, unitPriceCents: UNIT_PRICE_CENTS, wholeBps: WHOLE_BPS }).toEqual({
    sectorParameters: sector.content["application/json"].schema.properties?.["parameters"]?.maxItems,
    stations: field("TeamSchedule", "stations"),
    breakMinutes: field("TeamShift", "breakMinutes"),
    piecesPerKit: field("PieceLine", "quantity"),
    perCycle: field("StepParameter", "every"),
    workedMinutes: field("ReportStageInput", "minutes"),
    kits: field("CreateOrder", "quantity"),
    unitPriceCents: rates?.["fixed"]?.maximum,
    wholeBps: rates?.["commission"]?.maximum,
  });
});
