import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, it } from "vitest";
import { textLimits } from "@erp/shared/domain/textLimits";

type Schema = { maxLength?: number; properties?: Record<string, Schema> };
type Contract = {
  paths: Record<string, { get: { parameters: { name: string; schema: Schema }[] } }>;
  components: { schemas: Record<string, Schema> };
};
const contract = JSON.parse(readFileSync(resolve(import.meta.dirname, "../../docs/openapi.json"), "utf8")) as Contract;
const field = (schema: string, name: string) => contract.components.schemas[schema]?.properties?.[name]?.maxLength;

/** O `TextLimitsTest` confere todos os campos do contrato contra o servidor; aqui basta um campo de cada limite. */
it("os limites de texto das telas são os do contrato", () => {
  const people = contract.paths["/api/units/{plant}/user-administration/people"].get.parameters;
  expect(textLimits).toEqual({
    note: field("Reason", "reason"),
    name: field("ItemInput", "name"),
    recordName: field("CreateDirectoryPerson", "name"),
    description: field("CreateDirectoryProfile", "description"),
    login: field("CreateDirectoryPerson", "login"),
    email: field("CreateDirectoryPerson", "email"),
    password: field("CreateDirectoryPerson", "temporaryPassword"),
    stepName: field("RouteStep", "name"),
    stepText: field("StepParameter", "text"),
    code: field("ItemInput", "code"),
    channelName: field("ChannelChange", "name"),
    search: people.find((parameter) => parameter.name === "q")?.schema.maxLength,
  });
});
