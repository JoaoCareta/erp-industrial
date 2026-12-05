## O que muda

<!-- Uma ou duas frases: o comportamento novo e quem pediu. -->

## Como foi verificado

<!-- Comando, resultado e o que ficou sem rodar. -->

## Checklist

Marque o que se aplica; risque o que não se aplica. Receita completa em [docs/como-criar-feature.md](../docs/como-criar-feature.md).

- [ ] Termo novo ou renomeado está em `docs/glossario.md`.
- [ ] Dependência nova ou atualizada está em `docs/versoes.md`.
- [ ] Rota nova ou alterada está em `docs/openapi.json`, e `frontend/packages/shared/src/api/schema.d.ts` foi regenerado (`npm run api:types`).
- [ ] Regras não óbvias têm KDoc/TSDoc.
- [ ] Decisão de arquitetura tem ADR em `docs/adr/`.
- [ ] Migração nova: no módulo dono (`db/platform` ou `db/erp`), próximo número do módulo, compatível com a versão anterior da API (ADR 0011).
- [ ] Tabela ou visão nova: registrada no contexto dono em `erp/app/src/test/kotlin/erp/TableOwnershipTest.kt`.
- [ ] Porta nova em `*.api`: contrato em `erp/app/src/test/kotlin/erp/PortContractTest.kt`.
- [ ] Comando novo publica o seu fato depois de gravar e não publica na repetição; há teste de integração que o exercita (`FactDiscipline` confere a ordem).
- [ ] Comando novo trava o que decide antes de ler (ADR 0010) e, se pode correr em paralelo, tem teste de concorrência.
- [ ] Valor em reais é `Money` com duas casas do começo ao fim (ADR 0008).
- [ ] Lista nova é paginada ou limitada ao que está em mãos.
- [ ] Regra nova do domínio tem teste `@Tag("unit")` que falha se ela mudar (piso de mutação, ADR 0007).
- [ ] Classe de dados do domínio nova ou alterada: `erp/app/src/test/resources/contract/domain-json.txt` regenerado e a diferença revisada.
- [ ] Mapa de comportamento atualizado: tela, botão, rota ou permissão nova tem a linha em `docs/comportamento/` com o teste que a prova (`scripts/behavior_map.py`).
- [ ] Retratos regenerados e diferença revisada: sistema e HTTP (`erp/app/src/test/resources/contract/`) e telas (`frontend/e2e/portrait/ui-portrait.json`).
- [ ] Dependência entre módulos só pelo `-api` (e, no front, só pelo `index.ts` do pacote), declarada igual aos `import` (ADR 0012).
- [ ] Grafo atualizado (`graphify update .`) e `graphify-out/` no commit.
- [ ] `./scripts/verify.ps1 -Stage Fast` passou.
