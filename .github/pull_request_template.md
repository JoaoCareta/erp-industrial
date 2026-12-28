## O que muda

<!-- Uma ou duas frases: o comportamento novo e quem pediu. -->

## Como foi verificado

<!-- Comando, resultado e o que ficou sem rodar. -->

## Documentação consultada

<!-- Uma linha por tópico que `python scripts/documentation.py --base origin/master` listar, completada com o que a página
confirmou (ADR 0030). O CI reprova o tópico que faltar ou ficar sem anotação. -->

## Checklist

O resto do [Padrão 10/10](../AGENTS.md) é conferido por teste, cada item com a regra que o cobra ([ADR 0013](../docs/adr/0013-harness-confere-o-comportamento.md)); a [receita](../docs/como-criar-feature.md) diz qual regra cada passo aciona. Sobra para quem implementa e revisa:

- [ ] Termo novo ou renomeado está em `docs/glossario.md`, com o mesmo nome na tela e no código.
- [ ] `./scripts/verify.ps1 -Stage Portraits -Update` rodado: retratos (sistema, HTTP com a contagem `q=` e telas), inventário de testes, grafo e mapa de comportamento regenerados, e a diferença revisada linha a linha.
