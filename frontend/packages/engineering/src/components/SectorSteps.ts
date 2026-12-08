import { createContext } from "react";

/** Setores-etapa da fábrica, lidos uma vez pela página e oferecidos em todo roteiro de peça. */
export const SectorSteps = createContext<string[]>([]);

/**
 * Etapas novas digitadas em qualquer roteiro da página, oferecidas também nos outros: as de uma peça do kit aparecem nas
 * demais peças e nas fichas de outras peças.
 */
export const TypedSteps = createContext<{ steps: string[]; add: (step: string) => void }>({
  steps: [],
  add: () => undefined,
});
