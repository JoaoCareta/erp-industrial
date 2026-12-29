# 0036: segunda consolidação das migrações, com o banco antigo apagado depois da validação

Data: 28/12/2026. Situação: aceita.

## Contexto

O cliente aprovou o sistema em 28/12/2026. Desde o corte do [ADR 0011](0011-migracoes-por-modulo.md) (04/12/2026), as baselines ganharam 51 migrações (41 em `db/erp`, 10 em `db/platform`) e a demonstração, outras 4. Parte delas corrige dados de um período de testes que terminou. A M10 só permite uma nova consolidação por ADR. O usuário pediu o reset antes do ambiente de staging, para os dois ambientes nascerem do mesmo ponto, com a fábrica parada.

## Decisão

- **Mesma forma do ADR 0011.** `V1` tabelas, `V2` visões e `V3` gatilhos em cada módulo, e a demonstração num arquivo só. As tabelas saem do `SHOW CREATE TABLE` de um banco com as 57 migrações, com os nomes de restrição que a produção já tem; as visões e os gatilhos ficam com o texto da última definição.
- **Mesmo roteiro.** Réplica local, cópia para um banco novo, comparação e janela (`scripts/cutover.ps1`, [deploy.md](../deploy.md)). O passo `Level` é novo: leva a cópia da produção à última versão antes do reset, porque a carga exige as mesmas colunas nos dois bancos.
- **O banco antigo não fica guardado.** Ele é o caminho de volta só até a validação em produção. Depois dela é apagado, com a confirmação do usuário na hora.
- **O ensaio do CI reconhece um reset.** Uma `V1` diferente da de `origin/master` só acontece num reset (M4). Nesse caso o `upgrade.ps1` ensaia o corte inteiro em vez de migrar no lugar.
- As regras M1 a M10 continuam valendo. A próxima migração de cada módulo é a `V4`.

## Alternativas

- **Reescrever o histórico do Flyway no banco em uso.** Dispensaria a cópia, mas o esquema de produção passaria a ser só declarado igual às baselines, sem prova, e não haveria banco intacto para voltar durante a janela.
- **Manter as migrações.** Sem custo hoje, mas o staging e cada cliente novo repetiriam as correções do período de testes, e ler o esquema continuaria exigindo somar 57 arquivos.

## Consequências

- Uma instalação nova aplica 6 arquivos. Uma instalação local anterior ao reset é recusada (`Migration checksum mismatch`) e precisa ser recriada.
- A API nova recusa o banco antigo, e a antiga recusa o novo: sistema e endereço do banco trocam e voltam juntos.
- Os testes que rodavam o texto de uma migração antiga saem com ela. O preço vindo do inventário, que existe nos dados de produção, continua protegido por `MaterialPriceTest.theOpeningCostIsATypedPriceOlderThanEveryPurchase`.
- Os números `V4` a `V44` citados em ADRs, planos e registros de QA anteriores são os do histórico do Git até o commit deste reset.

## Justificativa na documentação

- [MariaDB: SHOW CREATE TABLE](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/show/show-create-table): devolve o comando completo que recria a tabela, com colunas e índices. A página avisa que ele diz como a tabela foi declarada, e a estrutura real pode diferir em detalhes: por isso o resultado ainda é comparado pelo `information_schema` (`database_compare.py`).
- [MariaDB: chaves estrangeiras](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys): com `foreign_key_checks` em 0 os dados entram sem conferência, e religar não confere o que já entrou. A carga usa isso e depois conta as linhas órfãs de cada chave.
- [MariaDB: CREATE TRIGGER](https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger): o gatilho de `INSERT` dispara a cada linha nova e, no `BEFORE`, pode trocar o valor dela. Por isso os gatilhos entram depois dos dados.
- [Flyway: validate](https://documentation.red-gate.com/flyway/reference/commands/validate): compara o checksum guardado na aplicação com o do arquivo e falha na diferença. É o que impede cada versão da API de subir no banco da outra.
