import type { SectorParameter } from "@erp/shared/domain/parameters";
import type { RouteSector, RouteStep, StepParameter } from "./sheet";

/** O valor de um campo do setor, sem o tipo e o nome, que vêm do cadastro do setor. */
export type FieldValue = Omit<StepParameter, "kind" | "name">;

const answers = (field: SectorParameter) => (parameter: StepParameter) =>
  parameter.kind === field.kind && parameter.name === field.name;

/** O parâmetro gravado na etapa que responde ao campo [field] do setor: o mesmo tipo e o mesmo nome. */
export const fieldValue = (step: RouteStep, field: SectorParameter) => step.parameters?.find(answers(field));

/** A etapa com o valor do campo no lugar do anterior; o campo vazio ([value] nulo) não fica gravado. */
export function withField(step: RouteStep, field: SectorParameter, value: FieldValue | undefined): RouteStep {
  const parameters = step.parameters ?? [];
  const next = value && { ...value, kind: field.kind, name: field.name };
  if (!parameters.some(answers(field))) return next ? { ...step, parameters: [...parameters, next] } : step;
  const replaced = parameters.flatMap((parameter) => {
    if (!answers(field)(parameter)) return [parameter];
    return next ? [next] : [];
  });
  return { ...step, parameters: replaced };
}

/** Os parâmetros gravados que o setor da etapa não tem: ficam na ficha até a pessoa remover. */
export const outsideSector = (step: RouteStep, sector: RouteSector | undefined) =>
  (step.parameters ?? []).filter((parameter) => !sector?.parameters.some((field) => answers(field)(parameter)));

/**
 * A etapa no setor [sectorId], com a marca de corte do setor: a etapa do setor de corte a laser leva o cálculo do corte. O
 * setor fora da lista da fábrica mantém a marca gravada.
 */
export function withSector(step: RouteStep, sectorId: string | null, sectors: RouteSector[]): RouteStep {
  const sector = sectors.find((s) => s.id === sectorId);
  const next: RouteStep = { ...step, sectorId };
  if (sector ? sector.cutting : step.cutting) next.cutting = true;
  else delete next.cutting;
  return next;
}
