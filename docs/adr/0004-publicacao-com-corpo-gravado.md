# 0004: a versão publicada é devolvida com o corpo gravado

Data: 02/12/2026. Situação: aceita.

## Contexto

Uma ficha publicada é imutável: a OS copia a versão no momento da criação. O JSON da publicação fica em `publication.body` e foi escrito pela release que publicou. Releases novas acrescentam campos a `PublicationSnapshot` (por exemplo, `output`). Ler o corpo para o tipo atual e serializar de novo mudaria versões já publicadas: campos novos apareceriam com valor padrão e a ordem das chaves mudaria. O ensaio de atualização pegou essa diferença durante o refactor de camadas.

## Decisão

- `engineering.application.PublicationRecord` carrega duas coisas: `snapshot` (o corpo lido para o tipo atual, usado pelas regras) e `body` (o texto gravado, intocado).
- A rota que devolve a versão publicada parte do `body`: `ObjectMapper.publishedVersion` em `EngineeringControllers.kt` faz `readTree(body)` e só acrescenta `version`, `publishedAt` e, com acesso a `engineering.data.people`, `actor`.
- Consultas que precisam de um campo do corpo usam `json_value`/`json_extract` sobre `publication.body` no `JdbcEngineering`, sem regravar.
- Nenhuma migração reescreve `publication.body`.

## Consequências

- Uma versão publicada sai igual antes e depois de qualquer atualização do ERP.
- O contrato dessa rota é o que foi gravado, não o tipo Kotlin atual. Um campo novo em `PublicationSnapshot` precisa de valor padrão para ler publicações antigas e não aparece nas respostas delas.
- O `RecentUpgradeTest` (ensaio do `verify.ps1`) confere esquema, contagem de registros e leituras depois de atualizar a instalação da master, mas **não compara o corpo byte a byte**. Falta um teste unitário em engineering que grave um corpo de release antiga e exija a mesma resposta; ele está previsto no harness do plano de arquitetura.
