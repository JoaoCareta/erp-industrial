import type { components } from "@erp/shared/api/schema";
import { displayInteger } from "@erp/shared/format/quantity";

export type Part = components["schemas"]["PartCapacity"];
/** [bundle]: a capacidade do kit de produtos (ADR 0028), em que os componentes são produtos acabados, contados em unidades. */
export type Capacity = components["schemas"]["Capacity"];
export type Separation = components["schemas"]["Separation"];
/** As prontas do estoque que a OS guarda, por peça cadastrada. */
export type Held = AssemblyOrder["held"];
export type AssemblyOrder = components["schemas"]["AssemblyOrder"];
/** [removed]: a versão já foi excluída na Engenharia e fica enquanto uma OS liberada a usa (ADR 0020). */
export type PublishedSheet = components["schemas"]["PlannedProduct"];

/** Componentes que limitam a capacidade: os que montam exatamente a capacidade da ficha. */
export function limitingParts(capacity: Capacity): string[] {
  return capacity.parts.filter((part) => part.kits === capacity.kits).map((part) => part.name);
}

/** Peças livres que a separação de `kits` tira do componente: antes delas vão as que a OS guarda (`held`). */
export function fromFree(part: Part, kits: number, held: Held = {}): number {
  return Math.max(0, kits * part.perKit - (held[part.partId] ?? 0));
}

/**
 * Peças que faltariam para separar `kits` kits com as que a OS guarda e o saldo livre atual, como o servidor confere. As livres
 * negativas (ADR 0055) são o que falta às OS, e descontam das guardadas.
 */
export function shortages(capacity: Capacity, kits: number, held: Held = {}): { part: Part; missing: number }[] {
  return capacity.parts
    .map((part) => ({ part, missing: kits * part.perKit - (held[part.partId] ?? 0) - part.free }))
    .filter(({ missing }) => missing > 0);
}

/** Kits montáveis com o livre que sobra depois de separar `kits`: é a capacidade que a ficha mostra depois de confirmar. */
export function capacityAfter(capacity: Capacity, kits: number, held: Held = {}): number {
  return Math.max(0, Math.min(...capacity.parts.map((p) => Math.floor((p.free - fromFree(p, kits, held)) / p.perKit))));
}

/**
 * `Faltam 4.000.000 peças`: os números com separador de milhar, como o resto do sistema mostra. No kit de
 * produtos ([bundle]) faltam unidades do produto.
 */
export function missingText(missing: number, bundle = false) {
  const [one, many] = bundle ? ["unidade", "unidades"] : ["peça", "peças"];
  return missing === 1 ? "Falta 1 " + one : "Faltam " + displayInteger(missing) + " " + many;
}

/** Unidades conferidas de uma separação e as perdidas no roteiro do produto, que ela dá por consumidas. */
export function separationChecks(s: Separation): string {
  const checked = "Conferidas " + displayInteger(s.consumed - s.lost);
  return s.lost ? checked + " · Perdidas no roteiro " + displayInteger(s.lost) : checked;
}

/** Situação de uma separação: saldo liberado ou unidades ainda por conferir. */
export function separationState(s: Separation): string {
  return s.cancelled ? "Saldo liberado" : displayInteger(s.quantity - s.consumed) + " aguardando conferência";
}
