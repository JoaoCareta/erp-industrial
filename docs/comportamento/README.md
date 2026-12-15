# Mapa de comportamento

Inventário do que o ERP faz hoje, contexto por contexto: cada tela, ação, rota, permissão, regra e fato publicado, com o teste que prova. É a linha de base da modularização ([plano](../plano-modularizacao.md), Tarefa 0.5) e passa a ser mantido a cada feature.

## Formato de cada arquivo

- `## Telas e ações`: Tela | Ação (o que a pessoa faz) | Rota | Permissão | Prova
- `## Rotas`: Rota | Autorização | O que faz e regras | Prova
- `## Regras de negócio`: Regra | Erro e mensagem | Prova
- `## Fatos publicados`: Fato | Quando | Quem consome | Prova
- `## Dados`: tabelas, visões e gatilhos do contexto (iguais ao `TableOwnershipTest`)
- `## Integrações e configuração`

Notação (lida pelo `scripts/behavior_map.py`): rota `` `GET /api/units/{plant}/stock` ``; permissão `` `stock.read` ``; prova JUnit `` `Classe#método()` ``; prova Playwright `` `arquivo.spec.ts › título` ``; prova Vitest `` `arquivo.test.tsx › título` ``. Item sem teste leva `**sem prova**` na coluna Prova: é lacuna para a Fase C (quando a correção traz o teste) ou para a Tarefa 0.6. Comportamento que parece defeito leva `**estranho:**` com a explicação; a decisão de cada um está em [estranhezas.md](../qa/modularizacao/estranhezas.md), e o que foi aprovado é corrigido na Fase C, que tira a marca.

`telas-producao.md` registra a estrutura das telas em produção e não entra na conferência do `behavior_map.py`.

## Arquivos

[plataforma](plataforma.md) · [acesso](acesso.md) · [engenharia](engenharia.md) · [estoque](estoque.md) · [produção](producao.md) · [compras](compras.md) · [planejamento](planejamento.md) · [terceiros](terceiros.md) · [custos](custos.md) · [vendas](vendas.md) · [painel](painel.md) · [produtividade](produtividade.md)
