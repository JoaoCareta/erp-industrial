/**
 * Aviso das peças com saldo negativo na pronta (A2-30): os kits e as separações usaram mais peças do que o estoque registra.
 * Vazio sem nenhuma.
 */
export function negativePartsWarning(parts: readonly { name: string; physical: number; free: number }[]): string {
  const names = parts.filter((part) => part.physical < 0 || part.free < 0).map((part) => part.name);
  if (!names.length) return "";
  return "Saldo negativo em " + names.join(", ") + ". Confira as conferências, as separações e as perdas.";
}
