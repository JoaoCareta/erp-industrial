# Reset das migrações em produção (28/12/2026)

Decisão: [ADR 0036](../adr/0036-reset-das-migracoes.md); roteiro: [deploy.md](../deploy.md). Só contagens; nenhum dado do cliente. Os relatórios completos ficam em `.erp-local/` (fora do git).

## Janela, das 22h35 às 22h39

| Passo | Resultado |
|---|---|
| `Pull` | 72 tabelas e 1.098 registros iguais aos da produção (contagem e `CHECKSUM`) |
| `Level` | a cópia chegou à última versão antes do reset, sem falha nos históricos |
| `Cut` | 0 diferença de esquema e 0 de dados |
| `Reads` | 4 testes, 0 falha, 1 pulado |
| `Ship` | impressões do banco novo iguais às do corte |
| `api.env` | só a linha `DB_URL` mudou |
| **Deploy ERP** | execução 305, revisão `46d401fa`, concluída |

## Depois

- Históricos do Flyway sem falha, 28 visões abrem, 64 gatilhos, nenhum erro no log e nenhum reinício da API.
- Telas, com login real e só leitura: 13 telas do menu, a ficha de um produto intermediário, o estoque e as ordens abertas e encerradas, sem resposta de erro da API. Não foram abertos extratos de item nem feitas gravações.
- 29/12/2026: o dono da hospedagem confirmou, e o banco antigo foi apagado. Antes: sem conexão aberta, 1.042 registros fora dos históricos do Flyway nos dois bancos e cópia local íntegra (72 tabelas). Depois: mesma contagem no banco em uso, 28 visões abrem, `/api/ready`, o emissor e a página inicial respondem 200. As contas de banco ficaram, porque são as mesmas do banco em uso.
