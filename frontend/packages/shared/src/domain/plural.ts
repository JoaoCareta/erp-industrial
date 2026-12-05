/** Número seguido da palavra no singular ou no plural: `1 pessoa`, `0 pessoas`, `3 livres`. */
export const counted = (count: number, one: string, many: string) => count + " " + (count === 1 ? one : many);
