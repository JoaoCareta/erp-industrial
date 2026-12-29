/**
 * A unidade aberta nesta aba fica no `sessionStorage`: recarregar a aba não troca de unidade. A última escolhida no navegador
 * fica no `localStorage` e só vale para a aba que ainda não tem a sua.
 */
const key = (accountId: string) => "erp.plant." + accountId;

type Unit = { id: string };

/** A unidade liberada com o id pedido: é o id dela, e nunca o recebido, que se guarda no navegador. */
const released = <T extends Unit>(units: readonly T[], id: string | null) => units.find((unit) => unit.id === id);

/**
 * O navegador guarda só o id de uma unidade liberada pelo servidor, e o valor lido só vale se a unidade
 * ainda estiver liberada: um valor adulterado no armazenamento nunca seleciona uma unidade.
 */
export function rememberedPlant<T extends Unit>(accountId: string, units: readonly T[]): T | undefined {
  return (
    released(units, sessionStorage.getItem(key(accountId))) ?? released(units, localStorage.getItem(key(accountId)))
  );
}

/** A unidade aberta passa a ser a desta aba. */
export function keepPlant(accountId: string, units: readonly Unit[], plantId: string) {
  const unit = released(units, plantId);
  if (unit) sessionStorage.setItem(key(accountId), unit.id);
}

/**
 * A unidade da aba (ADR 0040): a já aberta nela, enquanto liberada; senão, a única; senão, a lembrada; sem nenhuma, "" e a
 * pessoa escolhe.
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
  const unit = released(units, plantId);
  if (unit) localStorage.setItem(key(accountId), unit.id);
}

export function forgetPlant(accountId: string) {
  sessionStorage.removeItem(key(accountId));
  localStorage.removeItem(key(accountId));
}
