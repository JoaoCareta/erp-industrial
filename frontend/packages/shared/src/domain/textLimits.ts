/** Os limites do servidor para os textos digitados; `text-limits.test.ts` compara cada um com o `maxLength` do contrato. */
export const textLimits = {
  /** Observação, motivo ou origem. */
  note: 500,
  /** Item do cadastro, fornecedor, terceiro, máquina ou preventiva. */
  name: 160,
  /** Pessoa, perfil, equipe ou setor. */
  recordName: 128,
  /** Descrição do perfil. */
  description: 255,
  login: 64,
  email: 254,
  password: 128,
  /** Etapa do roteiro e parâmetro dela. */
  stepName: 80,
  /** Texto do parâmetro Informativo. */
  stepText: 80,
  /** Código do item e da unidade. */
  code: 40,
  /** Canal de venda cadastrado em Custos. */
  channelName: 70,
  /** Busca de uma lista. */
  search: 100,
} as const;
