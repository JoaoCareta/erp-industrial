/**
 * Chave de lista tirada do conteúdo, para listas sem identificador. Um texto repetido ganha o número da
 * ocorrência (`Corte`, `Corte\n2`): a chave não muda quando outro item entra ou sai em outra posição.
 */
export function keyed<T>(items: readonly T[], text: (item: T) => string): { key: string; item: T }[] {
  const seen = new Map<string, number>();
  return items.map((item) => {
    const value = text(item);
    const count = (seen.get(value) ?? 0) + 1;
    seen.set(value, count);
    return { key: count === 1 ? value : value + "\n" + count, item };
  });
}
