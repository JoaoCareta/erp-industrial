# 0001: leituras saem por SQL direto; escritas passam pelo agregado

Data: 02/12/2026. Situação: aceita.

## Contexto

As telas do ERP são listas e painéis: Kanban, histórico de apontamentos, eventos do turno, saldos. Montar cada linha a partir do agregado completo custa caro e não protege nenhuma regra, porque a leitura não muda estado. O histórico de apontamentos chegou a carregar todas as OS da fábrica para enriquecer 500 linhas.

## Decisão

- **Leitura:** o adaptador de persistência consulta o banco e devolve direto o tipo de resposta, sem reconstruir o agregado. Exemplos:
  - `JdbcStageReports.recent` devolve `StageReportEntry` (tipo da aplicação da Produção) com OS, peça e etapa numa consulta;
  - `JdbcSheetRepository.publishedProducts` devolve `PublishedProductRow`;
  - `JdbcDashboard` lê as visões `shift_event` e `management_posting` e devolve `ShiftEventRow` e `ManagementEntry`.
- **Escrita:** todo comando carrega o agregado, aplica a regra no `domain` e grava. O serviço de aplicação abre a transação e mantém o bloqueio (por exemplo, `StageReporting.report` valida com `RoutingProgress.accepts` antes de inserir).
- A porta de leitura fica em `application`, como qualquer outra porta. O SQL continua só em `adapters/persistence`.
- Não há barramento de consultas nem banco de leitura separado: é CQRS informal, no mesmo banco e na mesma transação.

## Consequências

- Leituras ficam em uma consulta e não crescem com o tamanho do agregado.
- O tipo de resposta pode divergir do agregado. Uma regra de exibição que dependa de regra de negócio (saldo disponível da etapa, por exemplo) continua calculada no domínio, não no SQL.
- Consultas que cruzam tabelas só podem citar tabelas do próprio contexto: `TableOwnershipTest.onlyTheOwnerQueriesItsTables`.
- `BoundariesTest.sqlStaysInPersistenceAdapters` impede SQL fora do adaptador.

## Justificativa na documentação

- [Spring: JdbcTemplate](https://docs.spring.io/spring-framework/reference/7.0/data-access/jdbc/core.html): a página mostra uma consulta preenchendo direto uma lista de objetos com um `RowMapper`, que é como a leitura devolve o tipo de resposta sem montar o agregado.
- [Spring: RowMapper](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/core/RowMapper.html): ele converte uma linha por vez em um objeto e costuma não guardar estado, o que o torna próprio para deixar num lugar só a conversão da linha.
