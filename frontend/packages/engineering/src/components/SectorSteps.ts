import { createContext } from "react";
import type { RouteSector } from "../domain/sheet";

/** Setores-etapa da fábrica, lidos uma vez pela página e oferecidos em todo roteiro, das peças e do produto. */
export const SectorSteps = createContext<RouteSector[]>([]);
