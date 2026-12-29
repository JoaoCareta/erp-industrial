/** Última unidade escolhida pela pessoa neste navegador. */
const key = (accountId: string) => "erp.plant." + accountId;

type Unit = { id: string };

/**
 * O navegador guarda só o id de uma unidade liberada pelo servidor, e o valor lido só vale se a unidade
 * ainda estiver liberada: um valor adulterado no armazenamento nunca seleciona uma unidade.
 */
export function rememberedPlant<T extends Unit>(accountId: string, units: readonly T[]): T | undefined {
  const last = localStorage.getItem(key(accountId));
  return units.find((unit) => unit.id === last);
}

/**
 * A unidade da aba (ADR 0040): a já aberta nela, enquanto liberada; senão, a única; senão, a lembrada no navegador; sem
 * nenhuma, "" e a pessoa escolhe.
 */
export function currentPlant(
  selected: string,
  { accountId, units }: { accountId: string; units: readonly Unit[] },
): string {
  if (units.some((unit) => unit.id === selected)) return selected;
  const unit = units.length === 1 ? units[0] : rememberedPlant(accountId, units);
  return unit?.id ?? "";
}

export function rememberPlant(accountId: string, units: readonly Unit[], plantId: string) {
  const unit = units.find((candidate) => candidate.id === plantId);
  if (unit) localStorage.setItem(key(accountId), unit.id);
}

export function forgetPlant(accountId: string) {
  localStorage.removeItem(key(accountId));
}
