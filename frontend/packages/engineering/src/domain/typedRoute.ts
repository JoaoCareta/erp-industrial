import { TYPED_DECIMALS_REFUSAL, typedNumber } from "@erp/shared/domain/decimal";
import type { RouteStep, StepParameter } from "./sheet";

/** O parâmetro como abre no editor: os minutos, a quantidade e o número com duas casas, meio para cima (ADR 0016). */
function typedParameter(parameter: StepParameter): StepParameter {
  if (parameter.kind === "time" && typeof parameter.minutes === "number")
    return { ...parameter, minutes: typedNumber(parameter.minutes) };
  if (parameter.kind === "material" && typeof parameter.quantity === "number")
    return { ...parameter, quantity: typedNumber(parameter.quantity) };
  if (parameter.kind === "number" && typeof parameter.value === "number")
    return { ...parameter, value: typedNumber(parameter.value) };
  return parameter;
}

/** As etapas salvas como abrem no editor, com os números dos parâmetros em duas casas. */
export const typedSteps = (steps: RouteStep[]): RouteStep[] =>
  steps.map((step) => (step.parameters ? { ...step, parameters: step.parameters.map(typedParameter) } : step));

/** Os números digitados do corte e das etapas, como o servidor os confere antes de salvar o rascunho. */
type TypedRoute = { thicknessMm?: number | null; minutesPerCut?: number | null; steps: RouteStep[] };

/** O corte e as etapas com no máximo duas casas; a recusa é a do servidor (ADR 0016). */
export function requireTypedRoute(route: TypedRoute) {
  const parameters = route.steps.flatMap((step) => step.parameters ?? []);
  const values = [
    route.thicknessMm,
    route.minutesPerCut,
    ...parameters.flatMap((p) => [p.minutes, p.quantity, p.value]),
  ];
  if (values.some((value) => typeof value === "number" && typedNumber(value) !== value))
    throw new Error(TYPED_DECIMALS_REFUSAL);
}

/**
 * A ficha gravada tem algum número com mais de duas casas: ela abre arredondada no editor e o rascunho tem de ser gravado
 * de novo antes de publicar, para a versão publicada ser a que a tela mostra (ADR 0016).
 */
export function hasUntypedNumber(value: unknown): boolean {
  if (typeof value === "number") return typedNumber(value) !== value;
  if (typeof value !== "object" || value === null) return false;
  return Object.values(value).some(hasUntypedNumber);
}
