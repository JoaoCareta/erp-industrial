import { createContext } from "react";
import type { RouteSector } from "../domain/sheet";

/** A pessoa pediu para publicar: a etapa sem setor marca o "Setor" e diz o que falta (dia na fábrica, R2-01). */
export const SectorCheck = createContext(false);

/** Setores-etapa da fábrica, lidos uma vez pela página e oferecidos em todo roteiro, das peças e do produto. */
export const SectorSteps = createContext<RouteSector[]>([]);

/**
 * Etapas novas digitadas em qualquer roteiro da página, oferecidas também nos outros: as de uma peça do kit aparecem nas
 * demais peças e nas fichas de outras peças. A etapa digitada que sai de um roteiro sai também da lista.
 */
export const TypedSteps = createContext<{
  steps: string[];
  add: (step: string) => void;
  remove: (step: string) => void;
}>({
  steps: [],
  add: () => undefined,
  remove: () => undefined,
});
