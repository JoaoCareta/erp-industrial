/**
 * Os limites do servidor para os números digitados; `number-limits.test.ts` compara cada um com o `maximum` do contrato (o
 * `maxItems`, na lista de parâmetros), e o `TextLimitsTest` compara o contrato com o domínio. Os kits de um lançamento
 * (`KITS_MAX`) e o preço unitário (`UNIT_PRICE_CENTS`) moram com o formato deles e estão no mesmo teste.
 */
export const numberLimits = {
  /** Parâmetros de um setor, na lista inteira. */
  sectorParameters: 20,
  /** Postos da equipe. */
  stations: 999,
  /** Intervalo do turno, em minutos: ele cabe no dia. */
  breakMinutes: 1439,
  /** Peças ou produtos por unidade do kit. */
  piecesPerKit: 100_000,
  /** Ciclo do tempo e do rendimento. */
  perCycle: 100_000,
  /** Tempo trabalhado de um apontamento: 99 h 59. */
  workedMinutes: 5999,
} as const;
