import { createContext } from "react";

/** Setores-etapa da fábrica, lidos uma vez pela página e oferecidos em todo roteiro de peça. */
export const SectorSteps = createContext<string[]>([]);
