import { createContext } from "react";

/** Por quanto valem o tempo e o material da etapa: o kit na ficha do produto, a peça ou a unidade do subproduto. */
export type Per = "kit" | "peça" | "unidade";
/** A unidade dos parâmetros e se a etapa aceita material, definidos pelo roteiro que monta os cartões. */
export const StepUnit = createContext<{ per: Per; materials: boolean }>({ per: "kit", materials: true });

/**
 * Os insumos da ficha da peça, para o cartão da etapa: na peça o material não vai na etapa (decisão D1), vai no insumo com
 * "Consumido em". [at] descreve os insumos consumidos na etapa; [add] cria um insumo consumido nela. Fora da ficha da peça,
 * nulo.
 */
export const PartInputs = createContext<{ at: (step: string) => string[]; add: (step: string) => void } | null>(null);
