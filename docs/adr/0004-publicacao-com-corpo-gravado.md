# 0004: a versão publicada é devolvida com o corpo gravado

Data: 02/12/2026. Situação: aceita; revisada pela [0020](0020-versao-publicada-pode-ser-excluida.md) (a versão pode ser excluída, nunca alterada).

## Contexto

Uma ficha publicada é imutável: a OS copia a versão no momento da criação. O JSON da publicação fica em `publication.body` e foi escrito pela release que publicou. Releases novas acrescentam campos a `PublicationSnapshot` (por exemplo, `output`). Ler o corpo para o tipo atual e serializar de novo mudaria versões já publicadas: campos novos apareceriam com valor padrão e a ordem das chaves mudaria. O ensaio de atualização pegou essa diferença durante o refactor de camadas.

## Decisão

- `engineering.application.PublicationRecord` carrega duas coisas: `snapshot` (o corpo lido para o tipo atual, usado pelas regras) e `body` (o texto gravado, intocado).
- A rota que devolve a versão publicada parte do `body`: `ObjectMapper.publishedVersion` em `EngineeringControllers.kt` faz `readTree(body)` e só acrescenta `version`, `publishedAt` e, com acesso a `engineering.data.people`, `actor`.
- Consultas que precisam de um campo do corpo usam `json_value`/`json_extract` sobre `publication.body` no `JdbcSheetRepository` e nos outros adaptadores de ficha da Engenharia, sem regravar.
- Nenhuma migração reescreve `publication.body`.

## Consequências

- Uma versão publicada sai igual antes e depois de qualquer atualização do ERP.
- O contrato dessa rota é o que foi gravado, não o tipo Kotlin atual. Um campo novo em `PublicationSnapshot` precisa de valor padrão para ler publicações antigas e não aparece nas respostas delas.
- O `RecentUpgradeTest` (ensaio do `verify.ps1`) confere esquema, contagem de registros e leituras depois de atualizar a instalação da master.
- `PublishedBodyTest` (unitário) grava um corpo de release antiga, sem `output`, com chave desconhecida e quantidades no limite do razão, e exige a resposta byte a byte. Ele pegou uma perda real: lido com `double`, `999999999999.999999` voltava como `1.0E12`; o corpo agora é lido com `USE_BIG_DECIMAL_FOR_FLOATS`.

## Justificativa na documentação

- [MariaDB: tipo JSON](https://mariadb.com/docs/server/reference/data-types/string-data-types/json): `JSON` é um `LONGTEXT` com verificação de validade, e o texto gravado é mantido como veio. O corpo lido depois é o mesmo que a publicação gravou.
- [Jackson: DeserializationFeature](https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/DeserializationFeature.html): `USE_BIG_DECIMAL_FOR_FLOATS` lê número com casas decimais como `BigDecimal` quando não há um tipo declarado, o caso do `readTree` do corpo. É o que evita a perda registrada nas consequências.
