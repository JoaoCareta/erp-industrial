export type Part = {
  partId: string;
  name: string;
  perKit: number;
  ready: number;
  reserved: number;
  free: number;
  kits: number;
};
export type Capacity = { kits: number; parts: Part[] };
export type Separation = { id: string; quantity: number; consumed: number; cancelled: boolean };
export type AssemblyOrder = { orderId: string; orderNumber: number; remaining: number; separations: Separation[] };
export type PublishedSheet = { productId: string; version: number; name: string };

/** Componentes que limitam a capacidade: os que montam exatamente a capacidade da ficha. */
export function limitingParts(capacity: Capacity): string[] {
  return capacity.parts.filter((part) => part.kits === capacity.kits).map((part) => part.name);
}

/** Peças que faltariam para separar `kits` kits com o saldo livre atual. */
export function shortages(capacity: Capacity, kits: number): { part: Part; missing: number }[] {
  return capacity.parts
    .filter((p) => p.free < kits * p.perKit)
    .map((part) => ({ part, missing: kits * part.perKit - part.free }));
}

export const missingText = (missing: number) => (missing === 1 ? "Falta 1 peça" : "Faltam " + missing + " peças");

/** Situação de uma separação: saldo liberado ou kits ainda por conferir. */
export function separationState(s: Separation): string {
  return s.cancelled ? "Saldo liberado" : s.quantity - s.consumed + " aguardando conferência";
}
