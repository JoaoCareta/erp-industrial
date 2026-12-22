export type AssemblyCapacity = {
  productId: string;
  productName: string;
  version: number;
  kits: number;
  limitingParts: string[];
};

/** A lista do Painel: o que dá para montar agora à vista; o zerado e as versões antigas, recolhidos. */
export type CapacityGroups = { ready: AssemblyCapacity[]; empty: AssemblyCapacity[]; older: AssemblyCapacity[] };

/** A versão em uso de cada produto é a mais nova publicada; as outras são as antigas. */
export function capacityGroups(rows: AssemblyCapacity[]): CapacityGroups {
  const newest = new Map<string, number>();
  for (const { productId, version } of rows) newest.set(productId, Math.max(version, newest.get(productId) ?? 0));
  const inUse = rows.filter((row) => row.version === newest.get(row.productId));
  return {
    ready: inUse.filter((row) => row.kits > 0),
    empty: inUse.filter((row) => row.kits <= 0),
    older: rows.filter((row) => row.version !== newest.get(row.productId)),
  };
}

/** A planilha identifica a montagem final com um nome entre colchetes na ficha publicada. */
const isFinalAssembly = (name: string) => /^\s*\[\s*montagem\s+final\s*\]\s*$/iu.test(name);

/** As peças que limitam a montagem, numa linha. */
export const limitingText = (names: string[]) =>
  names.map((name) => (isFinalAssembly(name) ? "Montagem final" : name)).join(", ") || "—";
