/** No lugar do `!` de não nulo: o valor que o roteiro precisa, ou a falha que diz o que faltou. */
export function checkNotNull<T>(value: T | null | undefined, what: string): T {
  if (value === null || value === undefined) throw new Error(what + " ausente");
  return value;
}
