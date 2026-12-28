# 0035: subproduto passa a se chamar produto intermediário, da tela ao banco

Data: 28/12/2026. Situação: aceita.

## Contexto

O cliente escolheu em 09/12/2026 o nome "Produto intermediário" para o material que a fábrica produz e guarda para usar em outra ficha. "Subproduto", em custos, é o resíduo de um processo, o contrário do que a tela mostra. O usuário decidiu trocar em tudo, e não só no texto da tela, para o código e o cliente falarem a mesma língua.

## Decisão

- **Um nome só:** "produto intermediário" na tela e nas mensagens, `intermediateProduct` no código e no JSON, `/intermediate-products` nas rotas e `is_intermediate_product` no banco (V44).
- **`intermediate` sozinho continua sendo outra coisa:** a OS que abastece o estoque, com ficha de produto intermediário ou com a ficha antiga de produto com destino (`producesIntermediate`). A OS do próprio item é `producesIntermediateProduct`.
- **A versão publicada não é reescrita** ([ADR 0004](0004-publicacao-com-corpo-gravado.md)). O corpo gravado com `subproduct` é lido com o nome de hoje (`withCurrentNames`), na leitura do domínio, na lista de fichas publicadas e na versão entregue à tela.
- **Exceção à M5 do [ADR 0011](0011-migracoes-por-modulo.md):** a coluna é renomeada num passo só, com a fábrica parada. A API anterior não sobe sobre o esquema novo.

## Alternativas

- **Só o texto da tela.** Menor, mas deixa dois nomes para a mesma coisa em cada conversa entre tela, API e banco.
- **Reescrever o corpo das versões publicadas.** Dispensaria a tradução, mas mudaria o registro que a ADR 0004 promete manter.

## Consequências

- Uma aba aberta antes da publicação chama rotas que não existem mais e precisa ser recarregada.
- ADRs, planos e registros de QA anteriores continuam com "subproduto".
- `PublishedBodyTest.theFormerNameOfTheIntermediateProductReadsAsTheCurrentOne` protege a leitura das versões antigas.
