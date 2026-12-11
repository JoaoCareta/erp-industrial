import {
  SHEET_QUANTITY_DIGITS,
  SHEET_QUANTITY_REFUSAL,
  TYPED_DECIMALS_REFUSAL,
  typedNumber,
} from "@erp/shared/domain/decimal";
import type { RouteStep, StepParameter } from "./sheet";

/**
 * O parâmetro como abre no editor, meio para cima: os minutos e o número com duas casas (ADR 0016), a quantidade de
 * material com quatro (ADR 0018).
 */
function typedParameter(parameter: StepParameter): StepParameter {
  if (parameter.kind === "time" && typeof parameter.minutes === "number")
    return { ...parameter, minutes: typedNumber(parameter.minutes) };
  if (parameter.kind === "material" && typeof parameter.quantity === "number")
    return { ...parameter, quantity: typedNumber(parameter.quantity, SHEET_QUANTITY_DIGITS) };
  if (parameter.kind === "number" && typeof parameter.value === "number")
    return { ...parameter, value: typedNumber(parameter.value) };
  return parameter;
}

/** As etapas salvas como abrem no editor, com os números dos parâmetros nas casas do campo. */
export const typedSteps = (steps: RouteStep[]): RouteStep[] =>
  steps.map((step) => (step.parameters ? { ...step, parameters: step.parameters.map(typedParameter) } : step));

/** Os números digitados do corte e das etapas, como o servidor os confere antes de salvar o rascunho. */
type TypedRoute = { thicknessMm?: number | null; minutesPerCut?: number | null; steps: RouteStep[] };

/** O número tem mais casas que [places]. */
const untyped = (value: unknown, places?: number) => typeof value === "number" && typedNumber(value, places) !== value;

/**
 * O corte e as etapas com no máximo duas casas e a quantidade de material da etapa com quatro; as recusas são as do
 * servidor (ADR 0016 e 0018).
 */
export function requireTypedRoute(route: TypedRoute) {
  const parameters = route.steps.flatMap((step) => step.parameters ?? []);
  const values = [route.thicknessMm, route.minutesPerCut, ...parameters.flatMap((p) => [p.minutes, p.value])];
  if (values.some((value) => untyped(value))) throw new Error(TYPED_DECIMALS_REFUSAL);
  if (parameters.some((p) => untyped(p.quantity, SHEET_QUANTITY_DIGITS))) throw new Error(SHEET_QUANTITY_REFUSAL);
}

/** As chaves da quantidade de matéria-prima nas três fichas, com quatro casas (ADR 0018). */
const SHEET_QUANTITIES = new Set(["quantity", "perPiece", "perUnit"]);

/**
 * A ficha gravada tem algum número com mais casas que o campo (duas; quatro na quantidade de matéria-prima): ela abre
 * arredondada no editor e o rascunho tem de ser gravado de novo antes de publicar, para a versão publicada ser a que a tela
 * mostra (ADR 0016 e 0018).
 */
export function hasUntypedNumber(value: unknown, places?: number): boolean {
  if (typeof value === "number") return untyped(value, places);
  if (typeof value !== "object" || value === null) return false;
  return Object.entries(value).some(([key, inner]) =>
    SHEET_QUANTITIES.has(key) ? hasUntypedNumber(inner, SHEET_QUANTITY_DIGITS) : hasUntypedNumber(inner),
  );
}
