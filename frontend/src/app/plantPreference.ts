/** Última unidade escolhida pela pessoa neste navegador. */
const key = (accountId: string) => "erp.plant." + accountId;

export function rememberedPlant(accountId: string): string | null {
  return localStorage.getItem(key(accountId));
}

export function rememberPlant(accountId: string, plantId: string) {
  localStorage.setItem(key(accountId), plantId);
}

export function forgetPlant(accountId: string) {
  localStorage.removeItem(key(accountId));
}
