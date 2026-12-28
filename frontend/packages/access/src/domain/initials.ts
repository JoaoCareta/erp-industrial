/** Quantas iniciais o avatar mostra. */
const INITIALS = 2;

/** Iniciais do nome e do último sobrenome relevante, ignorando partículas como "da" e "de". */
export function initials(fullName: string): string {
  return (fullName.normalize("NFC").match(/\p{L}[\p{L}\p{M}’'-]*/gu) ?? [])
    .filter((word, index) => index === 0 || !/^(da|das|de|do|dos|e)$/i.test(word))
    .slice(0, INITIALS)
    .map((word) => (Array.from(word)[0] ?? "").toLocaleUpperCase("pt-BR"))
    .join("");
}
