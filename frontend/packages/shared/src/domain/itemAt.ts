/** O item da posição, quando ela vem da própria lista ou de outra do mesmo tamanho; fora dela, para em vez de desenhar vazio. */
export function itemAt<T>(items: ArrayLike<T>, index: number): T {
  const item = items[index];
  if (item === undefined) throw new RangeError("Sem item na posição " + index);
  return item;
}
