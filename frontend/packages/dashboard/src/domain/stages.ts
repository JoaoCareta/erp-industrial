import type { components } from "@erp/shared/api/schema";

/** `product`: coluna do roteiro do produto, depois das colunas das peças. */
export type Stage = components["schemas"]["StageTotal"];

/** "pintura" e "Pintura" são a mesma etapa na tela: uma linha só, com a soma e a grafia que veio primeiro. */
export function mergeStages(rows: Stage[]): Stage[] {
  const merged = new Map<string, Stage>();
  for (const row of rows) {
    const key = JSON.stringify([row.stage?.toLocaleLowerCase("pt-BR") ?? null, !!row.product]);
    const same = merged.get(key);
    merged.set(
      key,
      same
        ? {
            ...same,
            cardCount: same.cardCount + row.cardCount,
            quantity: String(BigInt(same.quantity) + BigInt(row.quantity)),
          }
        : row,
    );
  }
  return [...merged.values()];
}
